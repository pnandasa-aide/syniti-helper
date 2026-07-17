# Syniti Replication Verification & AS400 Journal Sync Tool

This tool verifies the synchronization between Syniti Replicate's metadata checkpoints (XML, SQL Server Compact Edition, or standard Microsoft SQL Server) and the live journals on IBM i (AS400).

---

## 1. Architectural Design

To solve driver bitness conflicts and proprietary licensing issues on Windows Server, the tool implements a **hybrid runtime bridge**:

```mermaid
graph TD
    subgraph Java Process [Java JVM - 64-bit]
        Verify[VerifyJournalSync.class] -->|1. Reads| Config[db_config.json]
        Verify -->|3b. JDBC Query| AS400[AS400 DB2 Database]
        Verify -->|4. Compares| Results[Console Report]
    end

    subgraph Windows Environment
        Verify -->|2. Spawns| PS[64-bit PowerShell Subprocess]
        PS -->|3a. Read Metadata| SQLCE[metadata.sdf / MSSQL]
        SQLCE -->|Pipe stdout| Verify
    end
    
    style Java Process fill:#e8f5e9,stroke:#2e7d32,stroke-width:2px
    style Windows Environment fill:#e3f2fd,stroke:#1565c0,stroke-width:2px
```

### Metadata Ingestion Paths
Depending on the `"SourceType"` set in `db_config.json`:
* **`XML`**: Parsed directly in Java using standard DOM Parser.
* **`SQLCE`**: Java spawns a native 64-bit PowerShell subprocess. PowerShell loads the native `.NET` class `System.Data.SqlServerCe.SqlCeConnection` to read the `.sdf` file, piping the parsed checkpoints back to the JVM via standard output.
* **`MSSQL`**: Java connects directly to the standard SQL Server using the pure-Java Microsoft JDBC Driver (`mssql-jdbc.jar`).

---

## 2. Core AS400 Database Concepts

### Journaling & Journal Receivers
On IBM i (AS400), data auditing and transactional replication rely on **Journals (`*JRN`)** and **Journal Receivers (`*JRNRCV`)**.
* Every insert, update, or delete is recorded as a sequential entry in the currently attached journal receiver.
* Each entry receives a unique, ever-incrementing **Sequence Number (Sequence ID)**.
* When replication is cleanly stopped, Syniti Replicate stamps the highest sequence number from the global journal receiver stream as the checkpoint (`TransactionID`) for **all** tables in the group, regardless of whether they had active transactions. When replication resumes, Syniti begins scanning the journal stream from this checkpoint sequence.

### Relative Record Number (RRN) vs. Transaction Sequence
It is crucial to distinguish between the **Physical Location** of a record and its **Auditing Sequence**:

| Concept | Scope | Description | Persistence |
|---|---|---|---|
| **RRN (Relative Record Number)** | **Table-Specific** | The physical slot index of a row inside the IBM i DB2 table file. RRN 1 is the first physical row, RRN 2 is the second, etc. | Static until the table is reorganized (`RGZPFM`). |
| **Sequence Number** | **Journal-Specific** | The global offset identifier inside the Journal Receiver stream representing when a transaction occurred. | Incremental and sequential across all tables sharing the journal. |

### Physical RRN Layout & Arithmetic
In DB2 for i, it is possible and normal for the sum of `Active Rows` and `Deleted Rows` to **not** equal the `Max RRN`.
* **Deleted record tail**: If the last physical record in a table is deleted (e.g., a table has 10 records and record 10 is deleted), the maximum active RRN (`MAX(RRN)`) shifts to `9`. However, the deleted slot at position 10 remains allocated and counted in `Deleted Rows`. Thus, `Active Rows (9) + Deleted Rows (1) = 10` is greater than the `Max RRN` of `9`.
* **Deleted space reuse**: If `REUSEDLT` is set to `YES`, DB2 will reuse deleted slots before extending the file. Deleted slots beyond the current maximum active record still contribute to `Deleted Rows` while `MAX(RRN)` only checks active records.

---

## 3. Querying & Manipulating RRN

On IBM i DB2, tables may not enforce physical primary keys. The native **`RRN()`** function is the most reliable way to retrieve and target rows by their physical location in database members.

### Querying RRN
You can query RRNs by passing either the fully qualified table name or a table alias directly into the function:

* **Using Qualified Name**:
  ```sql
  SELECT RRN(VDSDTA.VATAPF) AS ID, CHDRNUM, TRANNO FROM VDSDTA.VATAPF
  ```
* **Using Table Alias** (preferred to keep complex or join queries clean):
  ```sql
  SELECT RRN(A) AS ID, A.CHDRNUM, A.TRANNO FROM VDSDTA.VATAPF A
  ```

### Duplicate Record Cleanup Pattern
To delete duplicate records while keeping exactly one copy (the oldest, which has the lowest `RRN` value):
```sql
DELETE FROM TBLIBTST.DEMOTABLETEST_4 A
WHERE RRN(A) > (
    SELECT MIN(RRN(B))
    FROM TBLIBTST.DEMOTABLETEST_4 B
    WHERE B.ID = A.ID
)
```

### Usage Inside the Verification Script
The `CheckMigrationSync` verification tool relies extensively on aliases and the `RRN(A)` pattern to perform sync checks:
1. **Max RRN Check**: `SELECT MAX(RRN(A)) FROM <lib>.<tbl> A`
2. **Reverse Sorting (Last N Rows)**: `ORDER BY RRN(A) DESC FETCH FIRST N ROWS ONLY`
3. **Random Lookups**: `WHERE RRN(A) IN (<rand1>, <rand2>, ...)`

---

## 4. Usage Guide

### Step 1: Configuration (`db_config.json`)
Configure the credentials and metadata source in the shared config file. The new generic structure supports dynamic database types:
```json
{
  "Source": {
    "Type": "AS400",
    "Host": "161.82.146.249",
    "Port": "",
    "Database": "",
    "Schema": "TBLIBTST",
    "User": "user001",
    "Password": "your_password",
    "DriverClass": "com.ibm.as400.access.AS400JDBCDriver",
    "JdbcUrl": "jdbc:as400://161.82.146.249;prompt=false"
  },
  "Target": {
    "Type": "MSSQL",
    "Host": "192.168.13.226",
    "Port": "1433",
    "Database": "synitidb",
    "Schema": "dbo",
    "User": "sa",
    "Password": "your_password",
    "DriverClass": "com.microsoft.sqlserver.jdbc.SQLServerDriver",
    "JdbcUrl": "jdbc:sqlserver://192.168.13.226:1433;databaseName=synitidb;encrypt=false;trustServerCertificate=true;"
  },
  "Metadata": {
    "SourceType": "SQLCE",
    "XmlPath": "Metadata_20260702offline.xml",
    "SqlCePath": "C:\\Program Files\\Syniti\\Data Replication V9\\SQLServerCe\\metadata.sdf",
    "MssqlConnectionString": "Server=localhost;Database=SynitiMetadata;User ID=sa;Password=your_password;"
  }
}
```


### Step 2: Compile
In PowerShell (Windows):
```powershell
.\build.ps1
```

In Bash (Linux/macOS):
```bash
./build.sh
```

### Step 3: Run
In PowerShell (Windows):
```powershell
.\run.ps1
```

In Bash (Linux/macOS):
```bash
./run.sh
```

---

## 5. Cautions & Troubleshooting

### 1. No Trailing Semicolons (`;`)
DB2 for i database engines and drivers (Ritmo/i and JT400 JDBC) treat semicolons at the end of statements as syntax errors. **Never add a trailing semicolon to SQL queries executed on AS400.**

### 2. Bitness Redirection (Win32 Exception)
When accessing the local `metadata.sdf` (SQLCE), Windows restricts driver loading based on process bitness:
* Syniti's native `System.Data.SqlServerCe.dll` is compiled for 64-bit.
* If you run or spawn PowerShell from `SysWOW64` (32-bit), Windows throws an `is not a valid Win32 application` exception.
* Always ensure Java calls the native 64-bit shell `powershell.exe` to query SQLCE.

### 3. DISPLAY_JOURNAL Query Optimization
Querying `QSYS2.DISPLAY_JOURNAL` on tables with long SQL names requires a string-matching `LIKE` filter on the internal system name (retrieved from `QSYS2.SYSTABLES`). 
To prevent database timeouts and performance degradation on production environments, the query **must** restrict its scan scope by passing the currently attached receiver parameters:
```sql
STARTING_RECEIVER_LIBRARY => ?, STARTING_RECEIVER_NAME => ?
```
Without these constraints, DB2 is forced to perform a sequential search through the entire historical receiver chain.

---

## 6. Migration Synchronization Checks (`CheckMigrationSync.java`)

To verify if your AS400 backup and restore preserved physical RRN boundaries and to inspect journal starting points without driver licensing issues, compile and run **`CheckMigrationSync.java`**:

### Compile:
```powershell
& "C:\Users\Administrator\SynitiVerify\jdk-21.0.11+10\bin\javac.exe" -cp "lib\jt400.jar;lib\mssql-jdbc-13.4.0.jre11.jar" CheckMigrationSync.java
```

### Run:
```powershell
& "C:\Users\Administrator\SynitiVerify\jdk-21.0.11+10\bin\java.exe" -cp "lib\jt400.jar;lib\mssql-jdbc-13.4.0.jre11.jar;." CheckMigrationSync
```

It outputs a structured status report:
* The active journal receiver name and the **current sequence number** on the new AS400.
* For each table, whether **`REUSEDLT`** is configured (which must be **`NO`** to prevent RRN corruption).
* **Maximum RRN comparison** side-by-side (Source AS400 vs. Target MSSQL Primary Key).
* A **RRN subset match test** evaluating sample rows.

### 6.1 Multi-Threaded Scale Execution (Large Scale >1,000 Tables)
When validating massive environments (e.g. over 1,000 tables), sequential database queries introduce heavy latency. 
* The tool implements a **dynamic thread pool executor** (10 concurrent threads) to run database inspections in parallel.
* **Large Table Protection**: If a table has more than 1,000 *rows*, the checks remain extremely fast because the tool only queries index-backed `MAX(RRN)` statistics and utilizes a `FETCH FIRST 5 ROWS ONLY` filter to sample verification data without loading the table.
* **Filter to RRN-only tables**: You can pass the **`--rrn-only`** flag to run the check exclusively for tables that map the RRN key to the target (ignoring tables that do not use RRNs). E.g.:
  ```powershell
  .\run.ps1 --rrn-only
  ```

### 6.2 Primary Key & Record Count Comparison Options
You can run the program with extended structural and size checks:
* **Default Behavior (No Options)**: If you run the program without specifying any flags, the tool automatically displays the help/usage usage screen and exits to prevent accidental resource-heavy scans.
* **`--show-count` / `--count`**: Fetches the total row counts from both AS400 and Target MSSQL in parallel, showing side-by-side sizes and the exact record difference (`Diff Count`).
* **`--show-pks`**: Displays a table comparing the mapped Primary Keys configurations side-by-side. Long composite keys are dynamically truncated (max 20 chars) to fit the fixed-width table.
* **`--show-pks-full`**: Prints full, un-truncated, detailed primary key mappings (showing source pos mapping to target columns) for all tables and exits.
* **`--meta-source`**: Performs a side-by-side schema comparison between the Syniti metadata definition and the actual physical Source database (AS400), showing columns counts, primary keys, and data type alignment status.
* **`--rrn-seq`**: Queries and compares physical record location limits and the global auditing offsets:
  * Compares **`Src Max RRN`** and **`Tgt Max RRN`**.
  * Compares the live **`Current Seq`** (attached journal receiver on AS400) against **`Meta Checkpoint`** (stored in `DBMMReplications.TransactionID` inside the Syniti metadata database).
  * Computes **`Diff Seq`** (representing replication lag/unprocessed journal records count).

### 6.3 Data Alignment Verification & Custom Sampling Options
The subset verification checks that target database rows align perfectly with source RRN slots or standard primary keys. You can customize the sampling method using the following parameters:
* **`--sample-first <N>` / `--sample-first <N%>`**: Verifies the first `N` rows (or `N%` percentage of total rows) from the beginning of the table.
* **`--sample-last <N>` / `--sample-last <N%>`**: Verifies the last `N` rows (or `N%` percentage of total rows) from the end of the table (sorted by descending RRN).
* **`--sample-random <N>` / `--sample-random <N%>`**: Verifies `N` randomly chosen rows (or `N%` percentage of total rows) throughout the table.
  * *Scale Optimization*: Rather than running slow random sort operations (`ORDER BY RAND()`) which degrade database performance, the tool dynamically generates random RRN numbers between `1` and your `Max RRN`, and performs a direct, index-backed lookup (`WHERE RRN(A) IN (...)`). This operates instantly on large tables.
* **`--sample-file <path>`**: Verifies specific rows whose primary key combinations are listed in a CSV file (one row per line, with optional column name headers to map composite PK values dynamically).
* **`--table <name>`**: Restricts the sync verification run to a single table only (e.g. `--table CUSTOMERS` or `--table TBLIBTST.CUSTOMERS`).
* **`--verbose`**: Outputs the exact row-level details during row comparisons (up to 10 rows per table), demonstrating exactly what data values (e.g. `ID`, `RRN`, and first non-key data fields) are fetched and matched.

> [!TIP]
> **Open/Close Journaling Events (Sequence Drift)**:
> In DB2 for AS400, if a physical file is journaled without omitting open/close actions, read-only SELECT queries (like sync verification sampling) will write Open (`OP`) and Close (`CL`) events to the journal, causing sequence numbers to advance even with zero data changes. 
> To prevent this, ensure tables are journaled with **`OMTJRNE(*OPNCLO)`** enabled (which is the default when starting journaling via `DbHelper --enable-journal`). You can query the journal entries using `DbHelper --query-journal` to inspect this behavior.

#### Mismatched Column Reporting
If any column values mismatch during data verification, the final status table will list the exact column names that failed, allowing you to instantly identify schema anomalies (e.g. `MISMATCH! (Col: LAST_NAME, GENDER)`).

### 6.3.1 Troubleshooting and Identifying Missing RRNs in Production
When a table exhibits a `MISMATCH (RRN)` status (e.g. if the Source Max RRN is `3092` but Target Max RRN is `3086`), you can safely identify which physical record rows are missing in the customer's production/live environment without performance impact.

#### Recommended Approach: Targeted End-of-Table Sample
Run the script using the `--table` filter, `--sample-last`, and `--verbose` options:
```powershell
.\run.ps1 --table DVSDTA.USRDPF --sample-last 10 --verbose
```
* **Why it is safe for Production**: Since the table is small and the check is targeted, it only queries the last 10 rows by descending RRN from the source database, and checks their presence in the target. This consumes negligible database resources.
* **Output Example**: The tool will print row-level details identifying the exact missing RRN values:
  ```text
  [VERBOSE] DVSDTA.USRDPF Row: PKs(tgt_pk_col=3087) -> ROW MISSING!
  [VERBOSE] DVSDTA.USRDPF Row: PKs(tgt_pk_col=3088) -> ROW MISSING!
  ...
  ```

#### Alternative Approach: Target SQL Query
If you have query access to the target database (e.g. MSSQL), you can inspect the highest RRNs directly:
```sql
SELECT TOP 10 [Target_PK_Column]
FROM [Target_Schema].[Target_Table]
ORDER BY [Target_PK_Column] DESC;
```


#### Handling Mismatched Database Data Types
Since target schemas on SQL Server often use modern database types that differ from AS400 DB2 legacy types (e.g. DB2 `DECIMAL(10,0)` vs SQL Server `INT`, or DB2 fixed-length `CHAR` vs SQL Server variable-length `VARCHAR`):
1. **Normalization**: The validation engine retrieves all column values as objects, trims trailing whitespaces, and converts them to standard strings.
2. **Decimal Floating Point Truncation**: Numbers containing `.0` decimal parts (e.g., float representations) are automatically stripped to their integer string representation.
3. **Case-Insensitive Match**: Comparison is performed case-insensitively, preventing false mismatches from structural type changes.

### 6.4 Metadata Schema vs. Database Source Validation (`--meta-source`)
When running with the `--meta-source` flag, the tool compares the Syniti metadata definition against the actual physical schema on the AS400 database:
1. **Column Counts**: Reports the total number of columns defined in metadata vs. the database.
2. **Data Type Compatibility**: Automatically checks if database column data types align with the metadata type using a flexible equivalence matcher (e.g. normalizing and matching type aliases like `int`/`integer`, `char`/`character`, `decimal`/`numeric`).
3. **PK Alignment Classifications**: Rather than a generic error, it evaluates and categorizes key setups:
   * **`MATCH`**: Both metadata and the physical DB table agree on the PK constraint.
   * **`VIRTUAL PK`**: The key is defined logically in Syniti metadata (e.g., `ID`) but does not exist as a physical primary key constraint on the database.
   * **`VIRTUAL PK (RRN)`**: The table is configured to use `RRN` / `RecordID` as a virtual key in the metadata, which is not a physical constraint in the database.
   * **`PK MISMATCH`**: Physical database keys exist but differ from the metadata configuration.
4. **Verbose Columns View**: When run with `--verbose`, the script lists every column on the table side-by-side with its metadata type, physical database type, PK designations, and individual match status.

### 6.5 Secure Password Handling & Encryption


To prevent storing passwords in plaintext inside `db_config.json`:
1. **Interactive Prompt**: You can set password fields to `""` in `db_config.json`. The program will securely prompt you at runtime without echoing characters to the screen:
   ```text
   Enter password for AS400 user [user001]: 
   ```
2. **Interactive Encryption & Overwrite Utility**: You can encrypt passwords and save them directly to `db_config.json` automatically:
   ```powershell
   & "C:\Users\Administrator\SynitiVerify\jdk-21.0.11+10\bin\java.exe" -cp "lib\jt400.jar;lib\mssql-jdbc-13.4.0.jre11.jar;." CheckMigrationSync --encrypt
   ```
   * Select whether to encrypt the AS400 password (`1`) or the Target MSSQL password (`2`).
   * Type the password at the secure prompt.
   * Confirm the update (`Y`/`N`). If confirmed, the tool will **automatically update `db_config.json`** with the new encrypted `ENC:xxxx` token.

---


## 7. Syniti Metadata Database Schema & Extraction

When Syniti Replicate is configured, all metadata (replications, tables, field mappings, schemas, and credentials) is stored in a metadata database (either a SQL Server compact database `.sdf` file, or a full MSSQL database instance). The tool queries this metadata schema to understand how to align AS400 source tables with SQL Server target tables.

### 7.1 Core Metadata Tables
The tool queries five key tables in the Syniti schema:
1. **`DBMMTables`**: Holds metadata for all registered tables across all connections. It contains the physical table name, connection links, and the 10-character `SysName` (AS400 short file name).
2. **`DBMMSchemas`**: Maps schema IDs to their database schema names (e.g. library names on AS400, or `dbo` / custom schemas on SQL Server).
3. **`DBMMReplications`**: Represents active replication groups. It links a source table (`SrcTableID`) to its target table (`TrgTableID`) under a unique `ReplicationID`.
4. **`DBMMFields`**: Lists all columns for all tables. It includes the field name, data type, and **`PrimaryKeyPos`** (which holds the primary key ordinal position if the column is a physical or virtual key).
5. **`DBMMFieldMappings`**: Links source columns to target columns under a `ReplicationID`. It contains the `SrcFieldID`, `TrgFieldID`, and **`SrcExpression`** (which contains custom SQL mappings or expressions like `[!RecordID]` for RRN; it is left `NULL` for simple direct column-to-column mappings).

---

### 7.2 The Metadata Extraction SQL Query
To load table definitions, database catalogs, and column mappings, the tool executes this query:

```sql
SELECT 
    R.ReplicationID, 
    RS.TransactionID, 
    RS.TransactionTS, 
    T_src.TableID, 
    T_src.Name AS SrcTableName, 
    T_trg.Name AS TrgTableName, 
    S_trg.Name AS TrgSchemaName, 
    C_trg.Name AS TrgCatalogName, 
    F_trg.Name AS TrgColName, 
    F_src.Name AS SrcColName, 
    F_trg.PrimaryKeyPos AS TrgPrimaryKeyPos, 
    F_src.PrimaryKeyPos AS SrcPrimaryKeyPos, 
    CAST(FM.SrcExpression AS nvarchar(255)) AS SrcExpr, 
    F_src.Type AS SrcType
FROM DBMMReplications R
INNER JOIN DBMMTables T_src ON R.SrcTableID = T_src.TableID
INNER JOIN DBMMTables T_trg ON R.TrgTableID = T_trg.TableID
INNER JOIN DBMMSchemas S_trg ON T_trg.SchemaID = S_trg.SchemaID
LEFT JOIN DBMMCatalogs C_trg ON T_trg.CatalogID = C_trg.CatalogID
INNER JOIN DBMMFieldMappings FM ON R.ReplicationID = FM.ReplicationID
LEFT JOIN DBMMFields F_trg ON FM.TrgFieldID = F_trg.FieldID
LEFT JOIN DBMMFields F_src ON FM.SrcFieldID = F_src.FieldID
LEFT JOIN DBMMReplStatuses RS ON R.ReplicationID = RS.ReplicationID
WHERE T_src.ConnectionID = 1
```

### 7.2.1 Understanding replication status (`ReplStatus`)
The `ReplStatus` column in the `DBMMReplications` table indicates the runtime execution state of the replication. The integer codes map to the following enum values:

| Value | Member Name | Interpretation / Description |
|:---:|:---|:---|
| **-1** | `Undefined` | Undefined status. |
| **0** | `Idle` | The replication profile is active, but the replication agent is currently idle/waiting. |
| **1** | `Refreshing` | The replication is currently performing an initial bulk load (Refresh). |
| **2** | `Mirroring` | Active transactional mirroring or synchronization is running. |
| **3** | `Disabled` | The replication profile is disabled, or the replication agent is stopped. |
| **4** | `Starting` | The replication is starting. |
| **5** | `Stopping` | The replication is stopping. |
| **6** | `Staging` | A refresh is running in the staging phase. |

> [!TIP]
> Replications with status `3` (`Disabled`) represent stopped or inactive agent configurations. To ensure that replication profiles can be parsed and verified even when the replication agent is stopped (e.g. during backups or downtime), the program imports all replications regardless of their active running status (`ReplStatus`).

---


### 7.3 Resolving Virtual Primary Keys
When you define a **Virtual Primary Key** in the Syniti UI (because the source DB2 table lacks a physical PK constraint):
1. **Source PK Position**: Syniti saves the key designation on the source field metadata, setting **`F_src.PrimaryKeyPos > 0`**.
2. **Symmetric Check**: The tool inspects both target and source PK indicators:
   ```java
   int pkPos = Math.max(trgPkPos, srcPkPos);
   ```
3. **Column Name Resolution**: Since direct mappings leave `SrcExpression` as `NULL` in the database, the tool falls back to the physical source column name:
   ```java
   if (srcExpr.equals("[!RecordID]")) {
       srcCol = "RRN";
   } else if (!srcExpr.isEmpty()) {
       srcCol = srcExpr.replaceAll("[\\[\\]]", "");
   } else {
       srcCol = srcColName; // Falls back to F_src.Name
   }
   ```

---

## 8. AS400 System Object Names (Short Names) & Target Schemas


### 10-Character System Object Names
On IBM i (AS400), physical files have legacy 10-character system object names (e.g. `DEMOT00001`) in addition to their long SQL names (e.g. `DEMOTABLETEST_2`).
* **Why it matters**: Native Control Language (CL) commands like **`DSPFD`** (Display File Description) only accept the 10-character short name. Passing a long SQL table name will throw an object-not-found error.
* **Mapping Source**: Syniti metadata imports and maps these system names automatically. The system name is stored in the `<SysName>` tag in the XML metadata, or in the `SysName` column of the `DBMMTables` configuration table. 
* **Fallback Resolution**: If metadata lacks the mapping, you can resolve it dynamically on DB2 using:
  ```sql
  SELECT SYSTEM_TABLE_NAME FROM QSYS2.SYSTABLES 
  WHERE TABLE_SCHEMA = 'YOUR_LIBRARY' AND TABLE_NAME = 'YOUR_LONG_SQL_NAME'
  ```

### Target Schema & Database Catalog Resolution (Cross-Database Queries)
In Syniti Replicate, target tables can span multiple database schemas and catalog databases (e.g. `Polisy400` and `Polisy400SAP`) on the same target SQL Server instance.
* **Target Catalog/Database Resolution**: 
  The script resolves the exact database catalog dynamically from the metadata (`DBMMCatalogs` or `<DBMMCatalogs>`). If a catalog is found, it qualifies the query target using a 3-part name structure:
  `[DatabaseName].[SchemaName].[TableName]` (e.g. `[Polisy400SAP].[dbo].[AGCNPF-2]`).
  This allows seamless cross-database verification checks in a single run.
* **Database-Scoped Constraints**:
  To query physical metadata (like target Primary Keys via system catalogs) on databases other than the default connection database, queries are qualified with catalog databases, and object lookups use the fully-qualified constraints path:
  `OBJECT_ID(CONSTRAINT_CATALOG + '.' + CONSTRAINT_SCHEMA + '.' + CONSTRAINT_NAME)`
* **Exact Name-Matching Fallback**:
  If a single source table is replicated multiple times to different targets (for example, to different test schemas or groups), the tool employs a name-matching heuristic. It prioritizes mapping to the target table whose name matches the source table name exactly (e.g. source `AGCNPF` mapping to target `AGCNPF` rather than `AGCNPF-2`), preventing inactive or duplicate test profiles from corrupting the lookup mappings.
* **Console Outputs**:
  The target database is displayed next to the source table in brackets to clarify which database is currently being verified:
  `[1/6] TBLIBTST.CUSTOMERS (Polisy400)`

---

## 9. Guidelines to Preserve RRNs during Backup & Restore on AS400

To ensure relative record numbers (RRNs) are preserved when migrating physical files from one AS400 to another:

1. **Use Object-Level Backup/Restore commands**:
   Always use native IBM i save/restore commands instead of row-copy programs:
   * **`SAVOBJ` / `RSTOBJ`** (Save Object / Restore Object)
   * **`SAVLIB` / `RSTLIB`** (Save Library / Restore Library)
   These commands copy raw physical database pages directly, naturally keeping active records in their original RRN slots.
   
2. **Ensure `REUSEDLT(*NO)` is configured on the files**:
   Verify that your source and target physical files have this set. If set to `*YES`, IBM i will reuse deleted slots for new inserts, scrambling RRN order.
   
3. **Avoid `RGZPFM` (Reorganize Physical File Member)**:
   Reorganizing a physical file compresses the data pages by permanently purging all deleted record "holes" and shifting remaining rows up. Doing this will **instantly change all RRNs** and corrupt replication matching on the target.
   
4. **If using copy commands, set `COMPRESS(*NO)`**:
   If copying data between tables using `CPYF` (Copy File) instead of restoring save files, specify **`COMPRESS(*NO)`** to preserve empty deleted spaces. (The default `COMPRESS(*YES)` will strip deleted slots and change RRNs).

---

## 10. AS400 User Privilege Requirements

To successfully run all checks (`--rrn`, `--seq`, etc.) and use the database management helper features (like listing or disabling `REUSEDLT`), the AS400 user profile (e.g. `USER001`) requires the following system and object authorities.

### Authority Matrix

| Target Object / Command | Type | Required Authority | Purpose |
| --- | --- | --- | --- |
| **`QSYS2.QCMDEXC`** | `*PGM` | `*USE` | Executing CL commands via SQL connection. |
| **`QSYS/DSPFD`** | `*CMD` | `*USE` | Executing the Display File Description tool. |
| **`QSYS/CHGPF`** | `*CMD` | `*USE` | Executing Change Physical File tool (to alter `REUSEDLT`). |
| **Target Library (e.g. `TBLIBTST`)** | `*LIB` | `*USE` | Traversing the library to access tables and journals. |
| **Physical Files (`*ALL`)** | `*FILE` | `*USE` (for checks)<br>`*CHANGE` (to edit `REUSEDLT`) | Reading data, max RRNs, deleted statistics; modifying file properties. |
| **Journal (e.g. `QSQJRN`)** | `*JRN` | `*USE` | Accessing transaction sequence journals. |
| **Journal Receivers (`*ALL`)** | `*JRNRCV` | `*USE` | Querying offsets from the receiver logs. |

---

### Privilege Setup CL Commands (AS400 Commands)

Run the following commands on the IBM i command line (with a security officer profile like `*SECOFR`) to grant the necessary privileges:

1. **Grant access to the libraries**:
   ```physical
   GRTOBJAUT OBJ(QSYS/TBLIBTST) OBJTYPE(*LIB) USER(USER001) AUT(*USE)
   GRTOBJAUT OBJ(QSYS/QSYS2) OBJTYPE(*LIB) USER(USER001) AUT(*USE)
   ```

2. **Grant read access to target physical files (Required for checks)**:
   ```physical
   GRTOBJAUT OBJ(TBLIBTST/*ALL) OBJTYPE(*FILE) USER(USER001) AUT(*USE)
   ```

3. **Grant write access to target files (Required ONLY for `--disable-reusedlt`)**:
   ```physical
   GRTOBJAUT OBJ(TBLIBTST/*ALL) OBJTYPE(*FILE) USER(USER001) AUT(*CHANGE)
   ```

4. **Grant access to replication journals & receivers (Required for `--seq` checks)**:
   ```physical
   GRTOBJAUT OBJ(TBLIBTST/QSQJRN) OBJTYPE(*JRN) USER(USER001) AUT(*USE)
   GRTOBJAUT OBJ(TBLIBTST/*ALL) OBJTYPE(*JRNRCV) USER(USER001) AUT(*USE)
   ```

5. **Grant authority to run system CL commands**:
   ```physical
   GRTOBJAUT OBJ(QSYS/QCMDEXC) OBJTYPE(*PGM) USER(USER001) AUT(*USE)
   GRTOBJAUT OBJ(QSYS/DSPFD) OBJTYPE(*CMD) USER(USER001) AUT(*USE)
   GRTOBJAUT OBJ(QSYS/CHGPF) OBJTYPE(*CMD) USER(USER001) AUT(*USE)
   ```

---

## 11. Timezone-Aware Checkpoint Mapping (v1.5)

To prevent replication sequence reports (`--seq`) from displaying incorrect checkpoint offsets due to server timezone differences (e.g., AS400 running on a local timezone offset like UTC+7 while checkpoints are stored as UTC ticks in the Syniti metadata), the tool implements **Dynamic Timezone Alignment**:

1. **Auto-Detect AS400 Timezone**:
   During initialization, the tool queries the AS400 system catalog `SYSIBM.SYSDUMMY1` to detect its current timezone offset:
   ```sql
   SELECT CURRENT TIMEZONE FROM SYSIBM.SYSDUMMY1
   ```
2. **Compute Net Shift**:
   It calculates the net shift between the running system's default timezone offset and the AS400 timezone offset:
   $$\text{Net Shift (Hours)} = \text{Runner's Offset} - \text{AS400 Offset}$$
3. **Adjust Ticks**:
   The tool adjusts the absolute `.NET` metadata ticks dynamically before rendering the Checkpoint Time column, ensuring accurate timestamps across mismatched lab/production time zone environments.

### 11.1 Multi-Database / Catalog Awareness (v1.5.1)

Replication checks (`--rrn`, `--count`, `--seq`) are now fully aware of target catalog/database divisions (e.g., standard `Polisy400` vs SAP `Polisy400SAP` target databases). 
* Rather than deduplicating source tables by their physical `TableID`, the tool processes checks at the **`ReplicationID`** level.
* If a single source table on AS400 is replicated to multiple target databases/tables, it is now checked as separate pipelines, and the target path is explicitly rendered in the reports (e.g. `[1/16] DVSDTA.CWSCPF (Polisy400.dbo.CWSCPF)`).

---

## 12. Record-Level Sync & Table Reconciliation (RRN-based)

When the tool reports count mismatches or RRN gaps (e.g. `MISMATCH (RRN)`), you can surgically reconcile the tables record-by-record instead of performing a costly full table reload.

### Step 1: Identify Mismatched / Missing RRNs
Since the target database uses `RRN` as its primary key (or a virtual PK column), you can run simple set-difference queries to find the exact record positions that are out-of-sync:

1. **Find records missing on the Target** (exists on AS400, but not on Target):
   ```sql
   SELECT RRN(A) AS Missing_RRN 
   FROM DVSDTA.MYTABLE A 
   WHERE RRN(A) NOT IN (SELECT RRN FROM TargetDB.dbo.MYTABLE)
   ```
2. **Find orphan records on the Target** (exists on Target, but deleted on AS400):
   ```sql
   SELECT RRN 
   FROM TargetDB.dbo.MYTABLE 
   WHERE RRN NOT IN (SELECT RRN(A) FROM DVSDTA.MYTABLE A)
   ```

### Step 2: Automated Reconciliation using `ReconcileRrn` (v1.5.1)

Since you cannot run cross-database queries directly, you can compile and execute the compiled utility **`ReconcileRrn`** directly on the customer's runner machine to identify missing, orphan, or mismatched rows and generate SQL reconciliation scripts.

1. **Compile**:
   The class is compiled automatically via `build.sh` (or `build.ps1` on Windows).
2. **Execute & Help**:
   ```bash
   # Run without arguments to see help:
   ./reconcile.sh
   
   # Run standard reconciliation:
   ./reconcile.sh <srcTable> <tgtTable> [options]
   ```
3. **Available Options**:
   * `--key <col>`: Specifies the comparison key (default: `RRN`). Can be an actual PK or virtual PK. If set to `RRN`, queries `RRN(A)` on source automatically.
   * `--ignore <col1,col2...>`: Comma-separated list of columns to ignore during value-level check (e.g. database-managed timestamps or identity fields).
   * `--out <file>`: File path to save the generated SQL script (containing `INSERT`, `UPDATE`, and `DELETE` queries). If omitted, logs directly to standard output.
   * `--config <path>`: Path to JSON configuration file (default: `db_config.json`).

4. **Example command (Value comparison, ignoring columns, and outputting to file)**:
   ```bash
   ./reconcile.sh DVSDTA.USRDPF Polisy400.dbo.USRDPF --key RRN --ignore UPDATE_TIME,ROW_VERSION --out USRDPF_sync.sql
   ```
5. **Outcome**:
   * **$O(1)$ Memory Usage**: It streams keys sequentially, requiring virtually zero memory overhead.
   * **Missing Rows**: Automatically generates `INSERT` queries containing source values.
   * **Orphan Rows**: Automatically generates `DELETE` queries.
   * **Column-Value Mismatches**: Automatically generates targeted `UPDATE` queries for mismatched column values on existing records.
   * Outputs a copy-pasteable SQL script ready to run on the target SQL Server database.

---

## 13. Reconciliation Verification & Testing Guide

This guide describes how to verify the `ReconcileRrn` utility in your environment by simulating the three discrepancy types (Missing, Orphan, Mismatched) on both standard Primary Key tables and RRN virtual key tables.

### Test Case A: Actual Primary Key Table (e.g. `CUSTOMERS` on `CUSTOMER_ID`)

1. **Simulate Mockup Changes on Target (MSSQL)**:
   Use `DbHelper` to execute the database modifications directly:
   ```bash
   ./run_dbhelper.sh --mssql-exec "
     -- 1. Create a Missing Row (Delete on Target)
     DELETE FROM CUSTOMERS WHERE CUSTOMER_ID = 406;
     
     -- 2. Create an Mismatch Row (Update on Target)
     UPDATE CUSTOMERS SET FIRST_NAME = 'Mismatched' WHERE CUSTOMER_ID = 407;
     
     -- 3. Create an Orphan Row (Insert on Target)
     INSERT INTO CUSTOMERS (CUSTOMER_ID, FIRST_NAME, LAST_NAME, DATE_OF_BIRTH, ADDRESS_LINE1, ZIP_CODE, IS_ACTIVE) 
     VALUES (999999, 'Orphan', 'User', '2000-01-01', '123 St', '12345', 1);
   "
   ```

2. **Run Reconciliation**:
   Execute the diff tool (specifying the custom key):
   ```bash
   ./reconcile.sh TBLIBTST.CUSTOMERS synitidb.dbo.CUSTOMERS --key CUSTOMER_ID
   ```
   * *Verify that the tool correctly outputs 1 Missing, 1 Mismatch, and 1 Orphan in the summary.*

---

### Test Case B: Virtual PK / RRN Table (e.g. `CHDRPF50` on `RRN`)

1. **Simulate Mockup Changes on Target (MSSQL)**:
   Run the SQL statements to introduce discrepancies:
   ```bash
   ./run_dbhelper.sh --mssql-exec "
     -- 1. Create a Missing Row (Delete on Target)
     DELETE FROM CHDRPF50 WHERE RRN = 3337;
     
     -- 2. Create a Mismatch Row (Update on Target)
     UPDATE CHDRPF50 SET CHDRNUM = 'Mismatch' WHERE RRN = 3338;
     
     -- 3. Create an Orphan Row (Insert on Target via duplication to bypass constraints)
     SELECT * INTO #temp FROM CHDRPF50 WHERE RRN = 3338;
     UPDATE #temp SET RRN = 999999, CHDRNUM = 'Orphan';
     INSERT INTO CHDRPF50 SELECT * FROM #temp;
     DROP TABLE #temp;
   "
   ```

2. **Run Reconciliation**:
   Execute the diff tool (using auto-key detection):
   ```bash
   ./reconcile.sh TBLIBTST.CHDRPF50 synitidb.dbo.CHDRPF50
   ```
   * *Verify that the tool auto-detects `RRN` as the key column, and correctly reports 1 Missing, 1 Mismatch, and 1 Orphan.*
