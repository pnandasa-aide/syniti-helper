# DbHelper - AS400 Database Administration Tool

`DbHelper` is a command-line interface tool designed to simplify table management, DDL generation, schema creation, replication journaling, and test data generation on the IBM AS400 system. It integrates directly with the existing `db_config.json` configuration file, utilizing encrypted or plaintext credentials automatically.

---

## Compilation

Ensure you compile the helper alongside the main class. You can run the compile helper script directly:
```bash
./build.sh
```
Or run `javac` manually:
```bash
javac -cp "lib/jt400.jar:lib/mssql-jdbc-13.4.0.jre11.jar" CheckMigrationSync.java DbHelper.java
```

---

## Running with the Shell Wrapper

We provide a lightweight executable shell wrapper `./run_dbhelper.sh` to run the tool without manually specifying classpaths:
```bash
./run_dbhelper.sh [command] [options]
```

---

## Configuration (`db_config.json`)

`DbHelper` automatically reads connection details from the `Source` block (falling back to the legacy `AS400` block) inside `db_config.json` in the current working directory:
```json
{
  "Source": {
    "Host": "161.82.146.249",
    "User": "user001",
    "Password": "ENC:decryptedPasswordGoesHere"
  }
}
```
If the password field is missing or empty, `DbHelper` will securely prompt you for the password via the terminal.

---

## Commands & Usage Reference

### 1. List Tables in Library
Lists all physical tables and system names residing in a specific schema/library.
```bash
./run_dbhelper.sh --list-tables <library>
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --list-tables TBLIBTST
  ```

### 2. Show Table Structure & Reconstruct DDL
Inspects a table's columns (datatypes, nullability, default values, and column-level CCSID details) and physical primary keys to output a ready-to-run `CREATE TABLE` DDL statement.
```bash
./run_dbhelper.sh --show-table <library>.<table_name> [--output-ddl <file_path>]
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --show-table TBLIBTST.CHDRPF50 --output-ddl chdrpf50.ddl
  ```

### 3. Create Table from DDL File
Reads standard DDL commands from a local text file and executes them sequentially. Brackets (e.g. `[ ]`) are cleaned automatically.
```bash
./run_dbhelper.sh --create-table --ddl-file <file_path>
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --create-table --ddl-file chdrpf50.ddl
  ```

### 4. Show Journaling Information
Queries AS400 catalog views (`QSYS2.JOURNALED_OBJECTS` and `QSYS2.JOURNAL_RECEIVER_INFO`) to view active journals, receivers, and sequence checkpoint lags.
* **For a library** (lists all journaled tables in library):
  ```bash
  ./run_dbhelper.sh --show-journal <library>
  ```
* **For a specific table**:
  ```bash
  ./run_dbhelper.sh --show-journal <library>.<table_name>
  ```
* **Example**:
  ```bash
  ./run_dbhelper.sh --show-journal TBLIBTST.CHDRPF50_MULTI
  ```

### 5. Enable Journaling (STRJRNPF)
Starts journaling on a physical table. Resolves long SQL table names automatically to short 10-char system files.
> [!NOTE]
> This command starts journaling with the option `OMTJRNE(*OPNCLO)` enabled by default. This omits Open (`OP`) and Close (`CL`) member entries from being recorded in the journal, preventing read-only query actions (like sync checks) from artificially advancing the sequence numbers.

```bash
./run_dbhelper.sh --enable-journal <library>.<table_name> [options]
```
* **Additional Options**:
  * `--create-receiver-jrn`: Checks if the receiver and journal exist. If they do not, it executes `CRTJRNRCV` and `CRTJRN` to initialize them.
  * `-j <journal>`: Specify custom journal name (default: `QSQJRN`).
  * `--jrnlib <journal_library>`: Custom journal library.
  * `--receiver <receiver>`: Custom receiver name (default: `QSQJRN0001`).
* **Example**:
  ```bash
  ./run_dbhelper.sh --enable-journal TBLIBTST.CHDRPF50_MULTI --create-receiver-jrn
  ```

### 6. Disable Journaling (ENDJRNPF)
Stops active journaling on the physical file.
```bash
./run_dbhelper.sh --disable-journal <library>.<table_name>
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --disable-journal TBLIBTST.CHDRPF50_MULTI
  ```

### 7. Populate Mock Data
Generates and batch-inserts realistic mock rows matching the column structure.
```bash
./run_dbhelper.sh --mock-data <library>.<table_name> --rows <N> [--operation <INSERT|UPDATE|DELETE|MIXED>] [--dry-run] [--target] [--random]
```
* **Options**:
  * `--operation <INSERT|UPDATE|DELETE|MIXED>`: Select mock operation (default: `INSERT`). For `UPDATE` and `DELETE`, it queries existing row PKs or RRNs and updates/deletes those matching rows. For `MIXED`, it automatically divides the total rows into thirds and runs all 3 operations (inserts, updates, and deletes) sequentially in a single run.
  * `--dry-run`: Prints the SQL statements to stdout with actual mock values/literals formatted instead of running them on the database.
  * `--target`, `--mssql-target`: Redirects the mockup engine to run against the Target database instead of the default Source database. It queries metadata catalogs dynamically and generates compliant queries.
  * `--random`, `--random-mock`: For `UPDATE`, `DELETE`, and `MIXED` workloads, queries and selects records **randomly** across the database instead of selecting the first $N$ rows sequentially. Uses database-specific functions (`NEWID()`, `RAND()`, `RANDOM()`, or `dbms_random.value`) for performance.
* **Mock Generator Rules**:
  * Automatically matches field patterns based on naming (e.g. `NAME`, `FIRST_NAME`, `LAST_NAME`, `EMAIL`, `PHONE`) on text fields.
  * Replaces default inputs with type-compatible mock values (`BigDecimal` for decimals, `Timestamp`/`Date` for temporal columns, random strings for char buffers).
  * Auto-truncates strings to fit short columns to avoid `Data truncation` exceptions.
* **Examples**:
  * **Insert Dry Run**:
    ```bash
    ./run_dbhelper.sh --mock-data TBLIBTST.CHDRPF50_MULTI --rows 5 --dry-run
    ```
  * **Random Delete Dry Run**:
    ```bash
    ./run_dbhelper.sh --mock-data TBLIBTST.CHDRPF50_MULTI --rows 5 --operation DELETE --random --dry-run
    ```
  * **Random Update Live Run**:
    ```bash
    ./run_dbhelper.sh --mock-data TBLIBTST.CHDRPF50_MULTI --rows 10 --operation UPDATE --random
    ```

### 8. Query Journal Entries
Queries and displays the top `N` entries recorded in a specific transaction journal. Extremely useful for identifying caller jobs, program sources, and sequence timings when auditing.
```bash
./run_dbhelper.sh --query-journal <library>.<journal_name> [--limit <N>]
```
* **Options**:
  * `--limit <N>`: Maximum number of entries to return (default: `10`).
* **Example**:
  ```bash
  ./run_dbhelper.sh --query-journal TBLIBJRN.CUSTJRN --limit 5
  ```

### 9. Execute SQL on Target MSSQL Database
Executes an arbitrary SQL data manipulation or definition statement (`INSERT`, `UPDATE`, `DELETE`, etc.) on the Target MSSQL database using configuration from `db_config.json`.
```bash
./run_dbhelper.sh --mssql-exec "<sql_command>"
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --mssql-exec "UPDATE CUSTOMERS SET FIRST_NAME = 'Test' WHERE CUSTOMER_ID = 407;"
  ```

> [!IMPORTANT]
> **Batch Update Count Note:** If you execute multiple semicolon-separated statements in a single `--mssql-exec` call (e.g. `DELETE ...; INSERT ...; UPDATE ...;`), SQL Server's JDBC driver only returns the update count of the **first statement** in the batch. 
> If the first statement affects `0` rows (e.g., deleting a record that was already deleted), it will print `Success! Rows affected: 0`, even though all subsequent statements in the batch completed successfully. You can verify the status using `--mssql-query`.

### 10. Query Target MSSQL Database
Queries and prints rows directly from the Target MSSQL database in a tab-separated format.
```bash
./run_dbhelper.sh --mssql-query "<sql_query>"
```
* **Example**:
  ```bash
  ./run_dbhelper.sh --mssql-query "SELECT CUSTOMER_ID, FIRST_NAME FROM CUSTOMERS WHERE CUSTOMER_ID IN (406, 407)"
  ```

---

## 5. Reference: Common AS400 Journal Entry Types

When querying transaction journals, the **`Type`** column returns standard IBM i (OS400) journal entry identifiers. Here is a reference table of common codes:

| Entry Type | Category | Description |
| :--- | :--- | :--- |
| **`PT`** | Data Change | Physical file member write/insert/update/delete operation (generic) |
| **`UP`** | Data Change | Update record transaction (after-image of row) |
| **`UB`** | Data Change | Update record transaction (before-image of row) |
| **`DL`** | Data Change | Delete record transaction |
| **`PX`** | Data Change | Write record transaction |
| **`OP`** | File State | Open file member event |
| **`CL`** | File State | Close file member event |
| **`JF`** | Control | Member journaling started (`STRJRNPF`) |
| **`EF`** | Control | Member journaling ended (`ENDJRNPF`) |
| **`EJ`** | Control | Journaling ended on table |
| **`JM`** | Control | Journal member structure modified |
| **`IT`** | Control | Internal system transaction / Journal initialization |
