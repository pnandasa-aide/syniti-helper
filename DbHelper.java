import java.io.Console;
import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.Key;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

public class DbHelper {


    // Built-in mockup data constants
    private static final String[] FIRST_NAMES = {
        "John", "Jane", "Michael", "Sarah", "David", "Emily", "Robert", "Lisa",
        "William", "Mary", "James", "Patricia", "Thomas", "Linda", "Charles", "Barbara",
        "Daniel", "Elizabeth", "Matthew", "Jennifer", "Anthony", "Maria", "Mark", "Susan"
    };

    private static final String[] THAI_FIRST_NAMES = {
        "สมชาย", "สมหญิง", "ประเสริฐ", "มณี", "วิชัย", "พรทิพย์", "สุริยา", "กาญจนา",
        "นพดล", "วิภา", "ธีระ", "รัตนา", "อนุชา", "สุดา", "ประวิทย์", "จินตนา"
    };

    private static final String[] LAST_NAMES = {
        "Smith", "Johnson", "Williams", "Brown", "Jones", "Garcia", "Miller", "Davis",
        "Rodriguez", "Martinez", "Hernandez", "Lopez", "Gonzalez", "Wilson", "Anderson", "Thomas"
    };

    private static final String[] THAI_LAST_NAMES = {
        "ใจดี", "รักชาติ", "มั่งมี", "รุ่งเรือง", "ดีเลิศ", "พัฒนา", "รักสงบ", "สมบูรณ์",
        "ศรีสุข", "เกียรติขจร", "แก้วมณี", "ทองคำ", "พูนทรัพย์", "เจริญรุ่งเรือง"
    };

    private static final String[] DOMAINS = {
        "gmail.com", "yahoo.com", "outlook.com", "hotmail.com", "icloud.com", "co.th", "ac.th"
    };

    public static void main(String[] args) {
        String command = "";
        String library = "";
        String table = "";
        String ddlFilePath = "";
        String outputDdlPath = "";
        String journalName = "QSQJRN";
        String journalLib = "";
        String receiverName = "QSQJRN0001";
        boolean createReceiverJrn = false;
        String mockRowsStr = "0";
        String operation = "INSERT";
        boolean dryRun = false;
        int queryLimit = 10;
        String configPath = "db_config.json";
        String mssqlSql = "";
        boolean mssqlTarget = false;
        boolean randomMock = false;

        // Simple CLI arguments parsing
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--list-tables")) {
                command = "list-tables";
                if (i + 1 < args.length) library = args[++i];
            } else if (args[i].equals("--show-table")) {
                command = "show-table";
                if (i + 1 < args.length) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        table = val;
                    }
                }
            } else if (args[i].equals("--output-ddl") && i + 1 < args.length) {
                outputDdlPath = args[++i];
            } else if (args[i].equals("--create-table")) {
                command = "create-table";
            } else if (args[i].equals("--ddl-file") && i + 1 < args.length) {
                ddlFilePath = args[++i];
            } else if (args[i].equals("--show-journal")) {
                command = "show-journal";
                if (i + 1 < args.length) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        library = val;
                    }
                }
            } else if (args[i].equals("--enable-journal")) {
                command = "enable-journal";
                if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        table = val;
                    }
                }
            } else if (args[i].equals("--disable-journal")) {
                command = "disable-journal";
                if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        table = val;
                    }
                }
            } else if (args[i].equals("-l") && i + 1 < args.length) {
                library = args[++i];
            } else if (args[i].equals("-t") && i + 1 < args.length) {
                table = args[++i];
            } else if (args[i].equals("-j") && i + 1 < args.length) {
                journalName = args[++i];
            } else if (args[i].equals("--jrnlib") && i + 1 < args.length) {
                journalLib = args[++i];
            } else if (args[i].equals("--receiver") && i + 1 < args.length) {
                receiverName = args[++i];
            } else if (args[i].equals("--create-receiver-jrn")) {
                createReceiverJrn = true;
            } else if (args[i].equals("--mock-data")) {
                command = "mock-data";
                if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        table = val;
                    }
                }
            } else if (args[i].equals("--rows") && i + 1 < args.length) {
                mockRowsStr = args[++i];
            } else if (args[i].equals("--operation") && i + 1 < args.length) {
                operation = args[++i].toUpperCase();
            } else if (args[i].equals("--dry-run")) {
                dryRun = true;
            } else if (args[i].equals("--query-journal")) {
                command = "query-journal";
                if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        journalName = parts[1];
                    } else {
                        journalName = val;
                    }
                }
            } else if (args[i].equals("--limit") && i + 1 < args.length) {
                queryLimit = Integer.parseInt(args[++i]);
            } else if (args[i].equals("--list-reusedlt")) {
                command = "list-reusedlt";
                if (i + 1 < args.length) library = args[++i];
            } else if (args[i].equals("--disable-reusedlt")) {
                command = "disable-reusedlt";
                if (i + 1 < args.length) {
                    String val = args[++i];
                    if (val.contains(".")) {
                        String[] parts = val.split("\\.", 2);
                        library = parts[0];
                        table = parts[1];
                    } else {
                        library = val;
                    }
                }
                if (i + 1 < args.length && !args[i + 1].startsWith("-")) {
                    table = args[++i];
                }
            } else if ((args[i].equals("--mssql-exec") || args[i].equals("--exec")) && i + 1 < args.length) {
                command = "mssql-exec";
                mssqlSql = args[++i];
            } else if ((args[i].equals("--mssql-query") || args[i].equals("--query")) && i + 1 < args.length) {
                command = "mssql-query";
                mssqlSql = args[++i];
            } else if (args[i].equals("--mssql-target") || args[i].equals("--target")) {
                mssqlTarget = true;
            } else if (args[i].equals("--random") || args[i].equals("--random-mock")) {
                randomMock = true;
            } else if (args[i].equals("--config") && i + 1 < args.length) {
                configPath = args[++i];
            } else if (args[i].equals("--help") || args[i].equals("-h")) {
                printHelp();
                return;
            }
        }

        if (command.isEmpty()) {
            printHelp();
            return;
        }

        // Load configs using DbConnectionManager
        DbConnectionManager.loadConfig(configPath);
        Map<String, String> configMap = DbConnectionManager.getConfig();
        String hostIP = configMap.get("Source.Host");
        if (hostIP == null) hostIP = configMap.get("AS400.Host");
        String user = configMap.get("Source.User");
        if (user == null) user = configMap.get("AS400.User");
        String password = DbConnectionManager.decryptPassword(configMap.containsKey("Source.Password") ? configMap.get("Source.Password") : configMap.get("AS400.Password"));

        String tgHost = configMap.get("Target.Host");
        if (tgHost == null) tgHost = configMap.get("TargetMSSQL.Host");
        String tgDb = configMap.get("Target.Database");
        if (tgDb == null) tgDb = configMap.get("TargetMSSQL.Database");
        String tgUser = configMap.get("Target.User");
        if (tgUser == null) tgUser = configMap.get("TargetMSSQL.User");
        String tgPass = DbConnectionManager.decryptPassword(configMap.containsKey("Target.Password") ? configMap.get("Target.Password") : configMap.get("TargetMSSQL.Password"));

        // Prompt password if empty
        Console console = System.console();
        if (!mssqlTarget && (password == null || password.trim().isEmpty())) {
            if (console != null) {
                char[] passArray = console.readPassword("Enter password for source user [" + user + "]: ");
                password = new String(passArray);
            }
        }

        if (journalLib.isEmpty()) {
            journalLib = library;
        }

        // Validate command compatibility with the database type
        String activeDbType = mssqlTarget ? DbConnectionManager.getTargetType() : DbConnectionManager.getSourceType();
        if (activeDbType == null) activeDbType = "";
        
        boolean isAS400Only = "show-journal".equals(command) ||
                              "enable-journal".equals(command) ||
                              "disable-journal".equals(command) ||
                              "query-journal".equals(command) ||
                              "list-reusedlt".equals(command) ||
                              "disable-reusedlt".equals(command) ||
                              "list-tables".equals(command) ||
                              "show-table".equals(command);
                              
        if (isAS400Only && !"AS400".equalsIgnoreCase(activeDbType)) {
            System.err.println("Error: The command '" + command + "' is only supported on AS400 databases. Currently connected database type: " + activeDbType);
            return;
        }

        if ("mssql-exec".equals(command)) {
            executeMssqlCommand(tgHost, tgDb, tgUser, tgPass, mssqlSql);
            return;
        } else if ("mssql-query".equals(command)) {
            executeMssqlQuery(tgHost, tgDb, tgUser, tgPass, mssqlSql);
            return;
        }

        // Run commands
        Connection conn = null;
        try {
            if (mssqlTarget) {
                System.out.println("Connecting to Target (" + DbConnectionManager.getTargetType() + ")...");
                conn = DbConnectionManager.getTargetConnection();
                System.out.println("Connected successfully.\n");
            } else {
                System.out.println("Connecting to Source (" + DbConnectionManager.getSourceType() + ")...");
                conn = DbConnectionManager.getSourceConnection();
                System.out.println("Connected successfully.\n");
            }

            switch (command) {
                case "list-tables":
                    listTables(conn, library);
                    break;
                case "show-table":
                    showTable(conn, library, table, outputDdlPath);
                    break;
                case "create-table":
                    createTable(conn, ddlFilePath);
                    break;
                case "show-journal":
                    showJournal(conn, library, table);
                    break;
                case "enable-journal":
                    enableJournal(conn, library, table, journalLib, journalName, receiverName, createReceiverJrn);
                    break;
                case "disable-journal":
                    disableJournal(conn, library, table);
                    break;
                case "mock-data":
                    int finalRows = 0;
                    if (mockRowsStr.endsWith("%")) {
                        try {
                            double pct = Double.parseDouble(mockRowsStr.substring(0, mockRowsStr.length() - 1)) / 100.0;
                            Statement cntStmt = conn.createStatement();
                            String countSql = "";
                            if (mssqlTarget) {
                                String schema = library;
                                String tbl = table;
                                if (tbl.contains(".")) {
                                    String[] subParts = tbl.split("\\.", 2);
                                    schema = subParts[0];
                                    tbl = subParts[1];
                                }
                                if (schema.isEmpty()) schema = "dbo";
                                countSql = "SELECT COUNT(*) FROM " + schema + "." + tbl;
                            } else {
                                countSql = "SELECT COUNT(*) FROM " + library.toUpperCase() + "." + table.toUpperCase();
                            }
                            ResultSet cntRs = cntStmt.executeQuery(countSql);
                            long totalRows = 0;
                            if (cntRs.next()) {
                                totalRows = cntRs.getLong(1);
                            }
                            cntRs.close();
                            cntStmt.close();
                            finalRows = (int) Math.round(totalRows * pct);
                            if (finalRows <= 0 && totalRows > 0) {
                                finalRows = 1;
                            }
                            System.out.println("Percentage specified: " + mockRowsStr + " of " + totalRows + " rows -> resolved to " + finalRows + " rows.");
                        } catch (Exception ex) {
                            System.out.println("Error resolving rows percentage: " + ex.getMessage());
                        }
                    } else {
                        finalRows = Integer.parseInt(mockRowsStr);
                    }
                    generateMockData(conn, library, table, finalRows, operation, dryRun, mssqlTarget, randomMock);
                    break;
                case "query-journal":
                    queryJournal(conn, library, journalName, queryLimit);
                    break;
                case "list-reusedlt":
                    listReuseDlt(conn, library);
                    break;
                case "disable-reusedlt":
                    disableReuseDlt(conn, library, table);
                    break;
                default:
                    System.out.println("Unknown command: " + command);
            }

        } catch (Exception e) {
            System.out.println("Database operation failed: " + e.getMessage());
            e.printStackTrace();
        } finally {
            try {
                if (conn != null) conn.close();
            } catch (Exception ex) {}
        }
    }

    private static void listTables(Connection conn, String library) throws Exception {
        if (library.isEmpty()) {
            System.out.println("Error: Please specify library name using --list-tables <library>.");
            return;
        }
        System.out.println("Listing tables in library: " + library.toUpperCase());
        System.out.println("------------------------------------------------------------------------");
        String sql = "SELECT TABLE_NAME, SYSTEM_TABLE_NAME, TABLE_TYPE, TABLE_TEXT " +
                     "FROM QSYS2.SYSTABLES WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME";
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setString(1, library.toUpperCase());
        ResultSet rs = stmt.executeQuery();
        int count = 0;
        System.out.printf("%-20s | %-12s | %-10s | %s\n", "SQL Name", "System Name", "Type", "Text Description");
        System.out.println("------------------------------------------------------------------------");
        while (rs.next()) {
            count++;
            System.out.printf("%-20s | %-12s | %-10s | %s\n",
                rs.getString("TABLE_NAME").trim(),
                rs.getString("SYSTEM_TABLE_NAME").trim(),
                rs.getString("TABLE_TYPE").trim(),
                rs.getString("TABLE_TEXT") != null ? rs.getString("TABLE_TEXT").trim() : "");
        }
        rs.close();
        stmt.close();
        System.out.println("------------------------------------------------------------------------");
        System.out.println("Total tables found: " + count);
    }

    private static void showTable(Connection conn, String library, String table, String outputDdlPath) throws Exception {
        if (library.isEmpty() || table.isEmpty()) {
            System.out.println("Error: Please specify table using --show-table <library>.<table_name>.");
            return;
        }
        String libUpper = library.toUpperCase();
        String tblUpper = table.toUpperCase();

        System.out.println("Showing structure for: " + libUpper + "." + tblUpper);
        System.out.println("-------------------------------------------------------------------------------------------------");

        // 1. Query columns
        String colSql = "SELECT COLUMN_NAME, DATA_TYPE, LENGTH, NUMERIC_SCALE, IS_NULLABLE, COLUMN_DEFAULT, CCSID " +
                        "FROM QSYS2.SYSCOLUMNS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION";
        PreparedStatement stmt = conn.prepareStatement(colSql);
        stmt.setString(1, libUpper);
        stmt.setString(2, tblUpper);
        ResultSet rs = stmt.executeQuery();

        List<String> ddlCols = new ArrayList<>();
        System.out.printf("%-20s | %-15s | %-8s | %-8s | %-8s | %-8s | %s\n", "Column Name", "Data Type", "Length", "Scale", "Nullable", "CCSID", "Default");
        System.out.println("-------------------------------------------------------------------------------------------------");
        
        while (rs.next()) {
            String colName = rs.getString("COLUMN_NAME").trim();
            String dataType = rs.getString("DATA_TYPE").trim();
            int length = rs.getInt("LENGTH");
            int scale = rs.getInt("NUMERIC_SCALE");
            String nullable = rs.getString("IS_NULLABLE").trim();
            String defVal = rs.getString("COLUMN_DEFAULT");
            int ccsid = rs.getInt("CCSID");

            System.out.printf("%-20s | %-15s | %-8d | %-8d | %-8s | %-8d | %s\n",
                colName, dataType, length, scale, nullable, ccsid, defVal != null ? defVal.trim() : "");

            // Build DDL snippet for column
            StringBuilder colDdl = new StringBuilder("  [" + colName + "] " + dataType);
            if (dataType.equals("VARCHAR") || dataType.equals("CHAR")) {
                colDdl.append("(").append(length).append(")");
            } else if (dataType.equals("DECIMAL") || dataType.equals("NUMERIC")) {
                colDdl.append("(").append(length).append(", ").append(scale).append(")");
            }
            if (defVal != null) {
                colDdl.append(" DEFAULT ").append(defVal.trim());
            }
            if (nullable.equals("NO")) {
                colDdl.append(" NOT NULL");
            }
            ddlCols.add(colDdl.toString());
        }
        rs.close();
        stmt.close();

        // 2. Query PK columns
        String pkSql = "SELECT COLUMN_NAME FROM QSYS2.SYSKEYCST WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION";
        stmt = conn.prepareStatement(pkSql);
        stmt.setString(1, libUpper);
        stmt.setString(2, tblUpper);
        rs = stmt.executeQuery();
        List<String> pks = new ArrayList<>();
        while (rs.next()) {
            pks.add(rs.getString("COLUMN_NAME").trim());
        }
        rs.close();
        stmt.close();

        System.out.println("-------------------------------------------------------------------------------------------------");
        System.out.println("Primary Keys: " + (pks.isEmpty() ? "None" : String.join(", ", pks)));

        // Generate DDL
        StringBuilder ddl = new StringBuilder();
        ddl.append("CREATE TABLE [").append(libUpper).append("].[").append(tblUpper).append("] (\n");
        ddl.append(String.join(",\n", ddlCols));
        if (!pks.isEmpty()) {
            ddl.append(",\n  PRIMARY KEY (");
            List<String> pkQuoted = new ArrayList<>();
            for (String pk : pks) {
                pkQuoted.add("[" + pk + "]");
            }
            ddl.append(String.join(", ", pkQuoted));
            ddl.append(")");
        }
        ddl.append("\n);");

        System.out.println("\n--- RECONSTRUCTED DDL ---");
        System.out.println(ddl.toString());

        if (!outputDdlPath.isEmpty()) {
            FileWriter writer = new FileWriter(outputDdlPath);
            writer.write(ddl.toString());
            writer.close();
            System.out.println("\nDDL written to file: " + outputDdlPath);
        }
    }

    private static void createTable(Connection conn, String ddlFilePath) throws Exception {
        if (ddlFilePath.isEmpty()) {
            System.out.println("Error: Please specify the DDL file using --ddl-file <file_path>.");
            return;
        }

        System.out.println("Reading DDL from file: " + ddlFilePath);
        String ddl = new String(Files.readAllBytes(Paths.get(ddlFilePath)));

        // Clean brackets or quotes if needed, but AS400 supports quotes or brackets depending on settings.
        // We will remove brackets to make it native SQL-standard:
        String cleanedDdl = ddl.replaceAll("[\\[\\]]", "");

        // Split multiple queries by semicolon (excluding those within quotes)
        String[] statements = cleanedDdl.split(";");
        Statement stmt = conn.createStatement();
        for (String sql : statements) {
            String trimmedSql = sql.trim();
            if (!trimmedSql.isEmpty()) {
                System.out.println("Executing SQL:\n" + trimmedSql);
                try {
                    stmt.execute(trimmedSql);
                    System.out.println("Statement executed successfully.");
                } catch (Exception e) {
                    System.out.println("SQL Execution failed: " + e.getMessage());
                }
            }
        }
        stmt.close();
    }

    private static void showJournal(Connection conn, String library, String table) throws Exception {
        if (library.isEmpty()) {
            System.out.println("Error: Please specify library using --show-journal <library>[.<table_name>].");
            return;
        }

        String libUpper = library.toUpperCase();
        String tblUpper = table != null ? table.toUpperCase() : "";

        if (!tblUpper.isEmpty()) {
            System.out.println("Journal Info for table: " + libUpper + "." + tblUpper);
            System.out.println("------------------------------------------------------------------------");
            String systemName = getSystemTableName(conn, libUpper, tblUpper);
            String sql = "SELECT JOURNAL_LIBRARY, JOURNAL_NAME, JOURNAL_IMAGES " +
                         "FROM QSYS2.JOURNALED_OBJECTS WHERE OBJECT_LIBRARY = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = '*FILE'";
            PreparedStatement stmt = conn.prepareStatement(sql);
            stmt.setString(1, libUpper);
            stmt.setString(2, systemName);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                String jrnLib = getSafeString(rs, "JOURNAL_LIBRARY");
                String jrnName = getSafeString(rs, "JOURNAL_NAME");
                String jrnImg = getSafeString(rs, "JOURNAL_IMAGES");
                System.out.println("  Status: JOURNALED");
                System.out.println("  Journal: " + jrnLib + "/" + jrnName);
                System.out.println("  Images Option: " + jrnImg);

                // Fetch receiver info
                showReceiverDetails(conn, jrnLib, jrnName);
            } else {
                System.out.println("  Status: NOT JOURNALED");
            }
            rs.close();
            stmt.close();
        } else {
            System.out.println("Listing all journaled objects in library: " + libUpper);
            System.out.println("------------------------------------------------------------------------");
            String sql = "SELECT OBJECT_NAME, JOURNAL_LIBRARY, JOURNAL_NAME, JOURNAL_IMAGES FROM QSYS2.JOURNALED_OBJECTS " +
                         "WHERE OBJECT_LIBRARY = ? AND OBJECT_TYPE = '*FILE' ORDER BY OBJECT_NAME";
            PreparedStatement stmt = conn.prepareStatement(sql);
            stmt.setString(1, libUpper);
            ResultSet rs = stmt.executeQuery();
            int count = 0;
            System.out.printf("%-20s | %-15s | %-15s | %-10s\n", "Physical File", "Journal Library", "Journal Name", "Images");
            System.out.println("------------------------------------------------------------------------");
            while (rs.next()) {
                count++;
                System.out.printf("%-20s | %-15s | %-15s | %-10s\n",
                    rs.getString("OBJECT_NAME").trim(),
                    rs.getString("JOURNAL_LIBRARY").trim(),
                    rs.getString("JOURNAL_NAME").trim(),
                    rs.getString("JOURNAL_IMAGES").trim());
            }
            rs.close();
            stmt.close();
            System.out.println("------------------------------------------------------------------------");
            System.out.println("Total journaled tables: " + count);
        }
    }

    private static void showReceiverDetails(Connection conn, String jrnLib, String jrnName) throws Exception {
        String sql = "SELECT JOURNAL_RECEIVER_NAME, STATUS, LAST_SEQUENCE_NUMBER " +
                     "FROM QSYS2.JOURNAL_RECEIVER_INFO WHERE JOURNAL_LIBRARY = ? AND JOURNAL_NAME = ? AND STATUS = 'ATTACHED'";
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setString(1, jrnLib);
        stmt.setString(2, jrnName);
        ResultSet rs = stmt.executeQuery();
        if (rs.next()) {
            System.out.println("  Attached Receiver: " + rs.getString("JOURNAL_RECEIVER_NAME").trim());
            System.out.println("  Receiver Status: " + rs.getString("STATUS").trim());
            System.out.println("  Last Sequence Number: " + rs.getLong("LAST_SEQUENCE_NUMBER"));
        }
        rs.close();
        stmt.close();
    }

    private static void enableJournal(Connection conn, String library, String table, String jrnLib, String jrnName, String rcvName, boolean createReceiverJrn) throws Exception {
        if (library.isEmpty() || table.isEmpty()) {
            System.out.println("Error: Please specify library (-l) and table (-t).");
            return;
        }

        String libUpper = library.toUpperCase();
        String tblUpper = table.toUpperCase();
        String jLibUpper = jrnLib.isEmpty() ? libUpper : jrnLib.toUpperCase();
        String jNameUpper = jrnName.toUpperCase();
        String rcvNameUpper = rcvName.toUpperCase();

        if (createReceiverJrn) {
            // Check & Create Receiver
            System.out.println("Checking receiver: " + jLibUpper + "/" + rcvNameUpper);
            try {
                String cmdRcv = "CRTJRNRCV JRNRCV(" + jLibUpper + "/" + rcvNameUpper + ")";
                executeClCommand(conn, cmdRcv);
                System.out.println("Receiver created.");
            } catch (Exception e) {
                System.out.println("Receiver might already exist or failed: " + e.getMessage());
            }

            // Check & Create Journal
            System.out.println("Checking journal: " + jLibUpper + "/" + jNameUpper);
            try {
                String cmdJrn = "CRTJRN JRN(" + jLibUpper + "/" + jNameUpper + ") JRNRCV(" + jLibUpper + "/" + rcvNameUpper + ")";
                executeClCommand(conn, cmdJrn);
                System.out.println("Journal created.");
            } catch (Exception e) {
                System.out.println("Journal might already exist or failed: " + e.getMessage());
            }
        }

        String systemName = getSystemTableName(conn, libUpper, tblUpper);
        System.out.println("Starting journaling on: " + libUpper + "." + tblUpper + " (System Name: " + systemName + ") using Journal: " + jLibUpper + "/" + jNameUpper);
        String cmdStrjrn = "STRJRNPF FILE(" + libUpper + "/" + systemName + ") JRN(" + jLibUpper + "/" + jNameUpper + ") IMAGES(*BOTH) OMTJRNE(*OPNCLO)";
        try {
            executeClCommand(conn, cmdStrjrn);
            System.out.println("Journaling enabled successfully.");
        } catch (Exception e) {
            System.out.println("Failed to start journaling: " + e.getMessage());
        }
    }

    private static void disableJournal(Connection conn, String library, String table) throws Exception {
        if (library.isEmpty() || table.isEmpty()) {
            System.out.println("Error: Please specify library (-l) and table (-t).");
            return;
        }

        String libUpper = library.toUpperCase();
        String tblUpper = table.toUpperCase();
        String systemName = getSystemTableName(conn, libUpper, tblUpper);

        System.out.println("Ending journaling on: " + libUpper + "." + tblUpper + " (System Name: " + systemName + ")");
        String cmdEndjrn = "ENDJRNPF FILE(" + libUpper + "/" + systemName + ")";
        try {
            executeClCommand(conn, cmdEndjrn);
            System.out.println("Journaling disabled successfully.");
        } catch (Exception e) {
            System.out.println("Failed to end journaling: " + e.getMessage());
        }
    }

    private static String getSystemTableName(Connection conn, String library, String table) throws Exception {
        String sql = "SELECT SYSTEM_TABLE_NAME FROM QSYS2.SYSTABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?";
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setString(1, library.toUpperCase());
        stmt.setString(2, table.toUpperCase());
        ResultSet rs = stmt.executeQuery();
        String systemName = table.toUpperCase();
        if (rs.next()) {
            systemName = rs.getString("SYSTEM_TABLE_NAME").trim();
        }
        rs.close();
        stmt.close();
        return systemName;
    }

    private static void executeClCommand(Connection conn, String cmd) throws Exception {
        CallableStatement cs = conn.prepareCall("CALL QSYS2.QCMDEXC(?)");
        cs.setString(1, cmd);
        cs.execute();
        cs.close();
    }

    private static void generateMockData(Connection conn, String library, String table, int rowsCount, String operation, boolean dryRun, boolean mssqlTarget, boolean randomMock) throws Exception {
        if (library.isEmpty() || table.isEmpty() || rowsCount <= 0) {
            System.out.println("Error: Please specify library (-l), table (-t), and rows count (--rows).");
            return;
        }

        String libUpper = library.toUpperCase();
        String tblUpper = table.toUpperCase();

        if (mssqlTarget) {
            String schema = library;
            String tbl = table;
            if (tbl.contains(".")) {
                String[] subParts = tbl.split("\\.", 2);
                schema = subParts[0];
                tbl = subParts[1];
            }
            if (schema.isEmpty()) {
                schema = "dbo";
            }
            libUpper = schema;
            tblUpper = tbl;
        }

        System.out.println("Running mockup " + operation + " (Dry Run: " + dryRun + ") for " + rowsCount + " rows on " + libUpper + "." + tblUpper);

        String dbType = mssqlTarget ? DbConnectionManager.getTargetType() : DbConnectionManager.getSourceType();
        if (dbType == null) dbType = "";

        java.sql.DatabaseMetaData metaData = conn.getMetaData();

        // 1. Query PK columns dynamically
        List<String> pks = new ArrayList<>();
        try (ResultSet pkRs = metaData.getPrimaryKeys(null, libUpper, tblUpper)) {
            while (pkRs.next()) {
                pks.add(pkRs.getString("COLUMN_NAME").trim());
            }
        } catch (Exception ex) {}

        if (pks.isEmpty()) {
            try (ResultSet pkRs = metaData.getPrimaryKeys(null, libUpper.toUpperCase(), tblUpper.toUpperCase())) {
                while (pkRs.next()) {
                    pks.add(pkRs.getString("COLUMN_NAME").trim());
                }
            } catch (Exception ex) {}
        }

        // 2. Fetch column structure dynamically
        Map<String, String[]> columnSchema = new LinkedHashMap<>();
        boolean foundColumns = false;
        try (ResultSet rs = metaData.getColumns(null, libUpper, tblUpper, null)) {
            while (rs.next()) {
                foundColumns = true;
                String colName = rs.getString("COLUMN_NAME").trim();
                String dataType = rs.getString("TYPE_NAME").trim();
                int size = rs.getInt("COLUMN_SIZE");
                int scale = rs.getInt("DECIMAL_DIGITS");
                String isAutoIncrement = "";
                try {
                    isAutoIncrement = rs.getString("IS_AUTOINCREMENT");
                } catch (Exception ex) {}

                boolean isId = "YES".equalsIgnoreCase(isAutoIncrement);
                if (isId) {
                    continue; // Skip generated identity columns
                }
                columnSchema.put(colName, new String[]{
                    dataType,
                    String.valueOf(size),
                    String.valueOf(scale)
                });
            }
        } catch (Exception ex) {}

        if (!foundColumns) {
            try (ResultSet rs = metaData.getColumns(null, libUpper.toUpperCase(), tblUpper.toUpperCase(), null)) {
                while (rs.next()) {
                    String colName = rs.getString("COLUMN_NAME").trim();
                    String dataType = rs.getString("TYPE_NAME").trim();
                    int size = rs.getInt("COLUMN_SIZE");
                    int scale = rs.getInt("DECIMAL_DIGITS");
                    String isAutoIncrement = "";
                    try {
                        isAutoIncrement = rs.getString("IS_AUTOINCREMENT");
                    } catch (Exception ex) {}

                    boolean isId = "YES".equalsIgnoreCase(isAutoIncrement);
                    if (isId) {
                        continue;
                    }
                    columnSchema.put(colName, new String[]{
                        dataType,
                        String.valueOf(size),
                        String.valueOf(scale)
                    });
                }
            } catch (Exception ex) {}
        }

        if (columnSchema.isEmpty()) {
            System.out.println("Error: Table not found or has no columns.");
            return;
        }

        List<String> colsList = new ArrayList<>(columnSchema.keySet());
        Random rand = new Random();

        boolean useRrn = pks.isEmpty();
        if (useRrn && !"AS400".equalsIgnoreCase(dbType)) {
            System.out.println("Error: Table has no primary keys and database type is not AS400. RRN fallback is not supported on " + dbType);
            return;
        }

        if (operation.equals("INSERT")) {
            insertMockData(conn, libUpper, tblUpper, rowsCount, columnSchema, colsList, rand, dryRun);
        } else if (operation.equals("UPDATE")) {
            updateMockData(conn, libUpper, tblUpper, rowsCount, columnSchema, colsList, pks, useRrn, rand, dryRun, dbType, randomMock);
        } else if (operation.equals("DELETE")) {
            deleteMockData(conn, libUpper, tblUpper, rowsCount, pks, useRrn, dryRun, dbType, randomMock);
        } else if (operation.equals("MIXED")) {
            int ins = rowsCount / 3;
            int upd = rowsCount / 3;
            int del = rowsCount - ins - upd;
            System.out.println("Executing MIXED workload: " + ins + " inserts, " + upd + " updates, " + del + " deletes.");
            if (ins > 0) {
                insertMockData(conn, libUpper, tblUpper, ins, columnSchema, colsList, rand, dryRun);
            }
            if (upd > 0) {
                updateMockData(conn, libUpper, tblUpper, upd, columnSchema, colsList, pks, useRrn, rand, dryRun, dbType, randomMock);
            }
            if (del > 0) {
                deleteMockData(conn, libUpper, tblUpper, del, pks, useRrn, dryRun, dbType, randomMock);
            }
        }
    }

    private static void insertMockData(Connection conn, String libUpper, String tblUpper, int rowsCount, Map<String, String[]> columnSchema, List<String> colsList, Random rand, boolean dryRun) throws Exception {
        if (dryRun) {
            for (int row = 0; row < rowsCount; row++) {
                StringBuilder drySql = new StringBuilder("INSERT INTO ").append(libUpper).append(".").append(tblUpper).append(" (");
                StringBuilder valuesPart = new StringBuilder(" VALUES (");
                for (int i = 0; i < colsList.size(); i++) {
                    String col = colsList.get(i);
                    String[] details = columnSchema.get(col);
                    Object val = generateMockValue(col, details[0], Integer.parseInt(details[1]), Integer.parseInt(details[2]), rand);
                    if (i > 0) {
                        drySql.append(", ");
                        valuesPart.append(", ");
                    }
                    drySql.append(col);
                    valuesPart.append(formatSqlLiteral(val));
                }
                drySql.append(")").append(valuesPart.toString()).append(");");
                System.out.println(drySql.toString());
            }
        } else {
            StringBuilder insertSql = new StringBuilder("INSERT INTO ").append(libUpper).append(".").append(tblUpper).append(" (");
            StringBuilder valuesPart = new StringBuilder(" VALUES (");
            boolean first = true;
            for (String col : colsList) {
                if (first) first = false;
                else {
                    insertSql.append(", ");
                    valuesPart.append(", ");
                }
                insertSql.append(col);
                valuesPart.append("?");
            }
            insertSql.append(")").append(valuesPart.toString()).append(")");

            PreparedStatement insertStmt = conn.prepareStatement(insertSql.toString());
            for (int row = 0; row < rowsCount; row++) {
                int pIdx = 1;
                for (String col : colsList) {
                    String[] details = columnSchema.get(col);
                    Object val = generateMockValue(col, details[0], Integer.parseInt(details[1]), Integer.parseInt(details[2]), rand);
                    insertStmt.setObject(pIdx++, val);
                }
                insertStmt.addBatch();
            }
            int[] results = insertStmt.executeBatch();
            System.out.println("Successfully inserted " + results.length + " mockup rows.");
            insertStmt.close();
        }
    }

    private static void updateMockData(Connection conn, String libUpper, String tblUpper, int rowsCount, Map<String, String[]> columnSchema, List<String> colsList, List<String> pks, boolean useRrn, Random rand, boolean dryRun, String dbType, boolean randomMock) throws Exception {
        List<String> nonPkCols = new ArrayList<>();
        for (String col : colsList) {
            if (!pks.contains(col)) {
                nonPkCols.add(col);
            }
        }
        if (nonPkCols.isEmpty()) {
            System.out.println("Error: No non-PK columns available to update.");
            return;
        }

        List<Map<String, Object>> existingRows = fetchExistingRows(conn, libUpper, tblUpper, rowsCount, pks, useRrn, dbType, randomMock);
        if (existingRows.isEmpty()) {
            System.out.println("Warning: No existing rows found in table to update.");
            return;
        }

        if (dryRun) {
            for (Map<String, Object> rowMap : existingRows) {
                StringBuilder drySql = new StringBuilder("UPDATE ").append(libUpper).append(".").append(tblUpper);
                if (useRrn && "AS400".equalsIgnoreCase(dbType)) {
                    drySql.append(" A");
                }
                drySql.append(" SET ");
                for (int i = 0; i < nonPkCols.size(); i++) {
                    String col = nonPkCols.get(i);
                    String[] details = columnSchema.get(col);
                    Object val = generateMockValue(col, details[0], Integer.parseInt(details[1]), Integer.parseInt(details[2]), rand);
                    if (i > 0) drySql.append(", ");
                    drySql.append(col).append(" = ").append(formatSqlLiteral(val));
                }
                drySql.append(" WHERE ");
                if (useRrn) {
                    if ("AS400".equalsIgnoreCase(dbType)) {
                        drySql.append("RRN(A) = ").append(rowMap.get("RRN_VAL"));
                    } else {
                        drySql.append("RRN = ").append(rowMap.get("RRN_VAL"));
                    }
                } else {
                    for (int i = 0; i < pks.size(); i++) {
                        String pk = pks.get(i);
                        if (i > 0) drySql.append(" AND ");
                        drySql.append(pk).append(" = ").append(formatSqlLiteral(rowMap.get(pk)));
                    }
                }
                drySql.append(";");
                System.out.println(drySql.toString());
            }
        } else {
            StringBuilder updateSql = new StringBuilder("UPDATE ").append(libUpper).append(".").append(tblUpper);
            if (useRrn && "AS400".equalsIgnoreCase(dbType)) {
                updateSql.append(" A");
            }
            updateSql.append(" SET ");
            for (int i = 0; i < nonPkCols.size(); i++) {
                if (i > 0) updateSql.append(", ");
                updateSql.append(nonPkCols.get(i)).append(" = ?");
            }
            updateSql.append(" WHERE ");
            if (useRrn) {
                if ("AS400".equalsIgnoreCase(dbType)) {
                    updateSql.append("RRN(A) = ?");
                } else {
                    updateSql.append("RRN = ?");
                }
            } else {
                for (int i = 0; i < pks.size(); i++) {
                    if (i > 0) updateSql.append(" AND ");
                    updateSql.append(pks.get(i)).append(" = ?");
                }
            }

            PreparedStatement upStmt = conn.prepareStatement(updateSql.toString());
            for (Map<String, Object> rowMap : existingRows) {
                int pIdx = 1;
                for (String col : nonPkCols) {
                    String[] details = columnSchema.get(col);
                    Object val = generateMockValue(col, details[0], Integer.parseInt(details[1]), Integer.parseInt(details[2]), rand);
                    upStmt.setObject(pIdx++, val);
                }
                if (useRrn) {
                    upStmt.setObject(pIdx++, rowMap.get("RRN_VAL"));
                } else {
                    for (String pk : pks) {
                        upStmt.setObject(pIdx++, rowMap.get(pk));
                    }
                }
                upStmt.addBatch();
            }
            int[] results = upStmt.executeBatch();
            System.out.println("Successfully updated " + results.length + " mockup rows.");
            upStmt.close();
        }
    }

    private static void deleteMockData(Connection conn, String libUpper, String tblUpper, int rowsCount, List<String> pks, boolean useRrn, boolean dryRun, String dbType, boolean randomMock) throws Exception {
        List<Map<String, Object>> existingRows = fetchExistingRows(conn, libUpper, tblUpper, rowsCount, pks, useRrn, dbType, randomMock);
        if (existingRows.isEmpty()) {
            System.out.println("Warning: No existing rows found in table to delete.");
            return;
        }

        if (dryRun) {
            for (Map<String, Object> rowMap : existingRows) {
                StringBuilder drySql = new StringBuilder("DELETE FROM ").append(libUpper).append(".").append(tblUpper);
                if (useRrn) {
                    if ("AS400".equalsIgnoreCase(dbType)) {
                        drySql.append(" A WHERE RRN(A) = ").append(rowMap.get("RRN_VAL"));
                    } else {
                        drySql.append(" WHERE RRN = ").append(rowMap.get("RRN_VAL"));
                    }
                } else {
                    drySql.append(" WHERE ");
                    for (int i = 0; i < pks.size(); i++) {
                        String pk = pks.get(i);
                        if (i > 0) drySql.append(" AND ");
                        drySql.append(pk).append(" = ").append(formatSqlLiteral(rowMap.get(pk)));
                    }
                }
                drySql.append(";");
                System.out.println(drySql.toString());
            }
        } else {
            StringBuilder deleteSql = new StringBuilder("DELETE FROM ").append(libUpper).append(".").append(tblUpper);
            if (useRrn) {
                if ("AS400".equalsIgnoreCase(dbType)) {
                    deleteSql.append(" A WHERE RRN(A) = ?");
                } else {
                    deleteSql.append(" WHERE RRN = ?");
                }
            } else {
                deleteSql.append(" WHERE ");
                for (int i = 0; i < pks.size(); i++) {
                    if (i > 0) deleteSql.append(" AND ");
                    deleteSql.append(pks.get(i)).append(" = ?");
                }
            }

            PreparedStatement delStmt = conn.prepareStatement(deleteSql.toString());
            for (Map<String, Object> rowMap : existingRows) {
                int pIdx = 1;
                if (useRrn) {
                    delStmt.setObject(pIdx++, rowMap.get("RRN_VAL"));
                } else {
                    for (String pk : pks) {
                        delStmt.setObject(pIdx++, rowMap.get(pk));
                    }
                }
                delStmt.addBatch();
            }
            int[] results = delStmt.executeBatch();
            System.out.println("Successfully deleted " + results.length + " mockup rows.");
            delStmt.close();
        }
    }

    private static List<Map<String, Object>> fetchExistingRows(Connection conn, String libUpper, String tblUpper, int rowsCount, List<String> pks, boolean useRrn, String dbType, boolean randomMock) throws Exception {
        List<Map<String, Object>> existingRows = new ArrayList<>();
        StringBuilder selectSql = new StringBuilder();
        
        StringBuilder colsSb = new StringBuilder();
        if (useRrn) {
            if ("AS400".equalsIgnoreCase(dbType)) {
                colsSb.append("RRN(A) AS RRN_VAL");
            } else {
                colsSb.append("RRN AS RRN_VAL");
            }
        } else {
            for (int i = 0; i < pks.size(); i++) {
                if (i > 0) colsSb.append(", ");
                colsSb.append(pks.get(i));
            }
        }

        String orderByStr = "";
        if (randomMock) {
            if ("MSSQL".equalsIgnoreCase(dbType)) {
                orderByStr = " ORDER BY NEWID()";
            } else if ("AS400".equalsIgnoreCase(dbType)) {
                orderByStr = " ORDER BY RAND()";
            } else if ("ORACLE".equalsIgnoreCase(dbType)) {
                orderByStr = " ORDER BY dbms_random.value";
            } else if ("MYSQL".equalsIgnoreCase(dbType)) {
                orderByStr = " ORDER BY RAND()";
            } else {
                orderByStr = " ORDER BY RANDOM()";
            }
        }

        if ("MSSQL".equalsIgnoreCase(dbType)) {
            selectSql.append("SELECT TOP ").append(rowsCount).append(" ").append(colsSb)
                     .append(" FROM ").append(libUpper).append(".").append(tblUpper)
                     .append(orderByStr);
        } else if ("AS400".equalsIgnoreCase(dbType)) {
            selectSql.append("SELECT ").append(colsSb)
                     .append(" FROM ").append(libUpper).append(".").append(tblUpper);
            if (useRrn) {
                selectSql.append(" A");
            }
            selectSql.append(orderByStr).append(" FETCH FIRST ").append(rowsCount).append(" ROWS ONLY");
        } else if ("ORACLE".equalsIgnoreCase(dbType)) {
            selectSql.append("SELECT ").append(colsSb)
                     .append(" FROM ").append(libUpper).append(".").append(tblUpper)
                     .append(orderByStr).append(" FETCH FIRST ").append(rowsCount).append(" ROWS ONLY");
        } else {
            selectSql.append("SELECT ").append(colsSb)
                     .append(" FROM ").append(libUpper).append(".").append(tblUpper)
                     .append(orderByStr).append(" LIMIT ").append(rowsCount);
        }

        Statement selStmt = conn.createStatement();
        ResultSet selRs = selStmt.executeQuery(selectSql.toString());
        while (selRs.next()) {
            Map<String, Object> rowMap = new HashMap<>();
            if (useRrn) {
                rowMap.put("RRN_VAL", selRs.getLong("RRN_VAL"));
            } else {
                for (String pk : pks) {
                    rowMap.put(pk, selRs.getObject(pk));
                }
            }
            existingRows.add(rowMap);
        }
        selRs.close();
        selStmt.close();
        return existingRows;
    }

    private static String formatSqlLiteral(Object val) {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof String) {
            return "'" + ((String) val).replace("'", "''") + "'";
        }
        if (val instanceof java.sql.Date || val instanceof java.sql.Timestamp) {
            return "'" + val.toString() + "'";
        }
        return val.toString();
    }

    private static Object generateMockValue(String colName, String type, int len, int scale, Random rand) {
        String nameUpper = colName.toUpperCase();
        String typeUpper = type.toUpperCase();
        boolean isChar = typeUpper.contains("CHAR") || typeUpper.contains("TEXT");
        Object resultVal = "";

        // Intelligent Pattern Recognition based on column names - ONLY if column is a character type!
        if (isChar && (nameUpper.contains("FIRST_NAME") || nameUpper.contains("FNAME") || nameUpper.contains("FIRSTNAME") || nameUpper.contains("GIVEN_NAME"))) {
            if (nameUpper.contains("THAI") || nameUpper.contains("_TH") || nameUpper.contains("TH_")) {
                resultVal = THAI_FIRST_NAMES[rand.nextInt(THAI_FIRST_NAMES.length)];
            } else {
                resultVal = FIRST_NAMES[rand.nextInt(FIRST_NAMES.length)];
            }
        }
        else if (isChar && (nameUpper.contains("LAST_NAME") || nameUpper.contains("LNAME") || nameUpper.contains("LASTNAME") || nameUpper.contains("SURNAME"))) {
            if (nameUpper.contains("THAI") || nameUpper.contains("_TH") || nameUpper.contains("TH_")) {
                resultVal = THAI_LAST_NAMES[rand.nextInt(THAI_LAST_NAMES.length)];
            } else {
                resultVal = LAST_NAMES[rand.nextInt(LAST_NAMES.length)];
            }
        }
        else if (isChar && nameUpper.contains("NAME")) {
            if (nameUpper.contains("THAI") || nameUpper.contains("_TH") || nameUpper.contains("TH_")) {
                resultVal = THAI_FIRST_NAMES[rand.nextInt(THAI_FIRST_NAMES.length)] + " " + THAI_LAST_NAMES[rand.nextInt(THAI_LAST_NAMES.length)];
            } else {
                resultVal = FIRST_NAMES[rand.nextInt(FIRST_NAMES.length)] + " " + LAST_NAMES[rand.nextInt(LAST_NAMES.length)];
            }
        }
        else if (isChar && (nameUpper.contains("EMAIL") || nameUpper.contains("MAIL"))) {
            String cleanName = FIRST_NAMES[rand.nextInt(FIRST_NAMES.length)].toLowerCase();
            resultVal = cleanName + "." + rand.nextInt(100) + "@" + DOMAINS[rand.nextInt(DOMAINS.length)];
        }
        else if (isChar && (nameUpper.contains("PHONE") || nameUpper.contains("TEL") || nameUpper.contains("MOBILE"))) {
            resultVal = "08" + (10000000 + rand.nextInt(90000000));
        }
        else {
            // Fallback generator based on datatypes
            if (isChar) {
                StringBuilder sb = new StringBuilder();
                String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
                int count = Math.min(len > 0 ? len : 12, 12);
                for (int i = 0; i < count; i++) {
                    sb.append(alpha.charAt(rand.nextInt(alpha.length())));
                }
                return sb.toString();
            }

            if (typeUpper.equals("DECIMAL") || typeUpper.equals("NUMERIC") || typeUpper.equals("MONEY") || typeUpper.equals("SMALLMONEY")) {
                int precision = Math.min(len - scale, 9);
                long maxVal = (long) Math.pow(10, precision > 0 ? precision : 1) - 1;
                double val = rand.nextDouble() * maxVal;
                double factor = Math.pow(10, scale > 0 ? scale : 2);
                double rounded = Math.round(val * factor) / factor;
                return new java.math.BigDecimal(String.valueOf(rounded));
            }

            if (typeUpper.equals("INTEGER") || typeUpper.equals("INT")) {
                return rand.nextInt(100000);
            }

            if (typeUpper.equals("SMALLINT") || typeUpper.equals("TINYINT")) {
                return rand.nextInt(100);
            }

            if (typeUpper.equals("BIGINT")) {
                return Math.abs(rand.nextLong() % 10000000L);
            }

            if (typeUpper.equals("DATE")) {
                long offset = (long) rand.nextInt(30 * 365) * 24 * 60 * 60 * 1000;
                return new java.sql.Date(java.sql.Date.valueOf("2000-01-01").getTime() + offset);
            }

            if (typeUpper.contains("TIMESTAMP") || typeUpper.contains("TIMESTMP") || typeUpper.contains("TIME") || typeUpper.contains("DATETIME")) {
                long offset = (long) rand.nextInt(30 * 365) * 24 * 60 * 60 * 1000;
                return new java.sql.Timestamp(java.sql.Date.valueOf("2000-01-01").getTime() + offset);
            }

            resultVal = "MOCK";
        }

        // If string value exceeds column length limit, truncate it to avoid Data truncation error
        if (resultVal instanceof String && len > 0) {
            String strVal = (String) resultVal;
            if (strVal.length() > len) {
                resultVal = strVal.substring(0, len);
            }
        }
        return resultVal;
    }

    private static String getSafeString(ResultSet rs, String colName) throws Exception {
        String val = rs.getString(colName);
        return val == null ? "" : val.trim();
    }


    private static void queryJournal(Connection conn, String library, String journalName, int limit) throws Exception {
        if (library.isEmpty() || journalName.isEmpty()) {
            System.out.println("Error: Please specify journal library and name using --query-journal <library>.<journal_name>.");
            return;
        }

        String libUpper = library.toUpperCase();
        String jrnUpper = journalName.toUpperCase();
        
        System.out.println("Querying top " + limit + " entries from journal: " + libUpper + "/" + jrnUpper);
        System.out.println("----------------------------------------------------------------------------------------------------------------------------------");
        System.out.printf("%-10s | %-25s | %-25s | %-10s | %-10s | %-20s\n", "Seq", "Timestamp", "Object", "Type", "User", "Job");
        System.out.println("----------------------------------------------------------------------------------------------------------------------------------");
        
        String sql = "SELECT SEQUENCE_NUMBER, ENTRY_TIMESTAMP, OBJECT, JOURNAL_ENTRY_TYPE, USER_NAME, JOB_NAME " +
                     "FROM TABLE(QSYS2.DISPLAY_JOURNAL(?, ?)) AS X " +
                     "ORDER BY SEQUENCE_NUMBER DESC FETCH FIRST " + limit + " ROWS ONLY";
                     
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setString(1, libUpper);
        stmt.setString(2, jrnUpper);
        
        ResultSet rs = stmt.executeQuery();
        int count = 0;
        while (rs.next()) {
            count++;
            System.out.printf("%-10d | %-25s | %-25s | %-10s | %-10s | %-20s\n",
                rs.getLong("SEQUENCE_NUMBER"),
                getSafeString(rs, "ENTRY_TIMESTAMP"),
                getSafeString(rs, "OBJECT"),
                getSafeString(rs, "JOURNAL_ENTRY_TYPE"),
                getSafeString(rs, "USER_NAME"),
                getSafeString(rs, "JOB_NAME")
            );
        }
        rs.close();
        stmt.close();
        System.out.println("----------------------------------------------------------------------------------------------------------------------------------");
        System.out.println("Total entries retrieved: " + count);
    }

    private static void listReuseDlt(Connection conn, String library) throws Exception {
        if (library.isEmpty()) {
            System.out.println("Error: Please specify library name using --list-reusedlt <library>.");
            return;
        }
        System.out.println("Scanning library " + library.toUpperCase() + " for tables with REUSEDLT set to *YES...");
        System.out.println("------------------------------------------------------------------------");
        
        String dspfdCmd = "DSPFD FILE(" + library.toUpperCase() + "/*ALL) TYPE(*ATR) FILEATR(*PF) OUTPUT(*OUTFILE) OUTFILE(QTEMP/ALLPFATR) OUTMBR(*FIRST *REPLACE)";
        try {
            CallableStatement cmdCall = conn.prepareCall("CALL QSYS2.QCMDEXC(?)");
            cmdCall.setString(1, dspfdCmd);
            cmdCall.execute();
            cmdCall.close();
        } catch (Exception ex) {
            System.out.println("Error running DSPFD command: " + ex.getMessage());
            return;
        }

        String sql = "SELECT A.PHFILE, B.TABLE_NAME, A.PHRUSE " +
                     "FROM QTEMP.ALLPFATR A " +
                     "LEFT JOIN QSYS2.SYSTABLES B ON A.PHFILE = B.SYSTEM_TABLE_NAME AND B.TABLE_SCHEMA = ? " +
                     "ORDER BY A.PHFILE";
                     
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setString(1, library.toUpperCase());
        ResultSet rs = stmt.executeQuery();
        
        int total = 0;
        int yesCount = 0;
        System.out.printf("%-12s | %-30s | %-10s\n", "System Name", "SQL Table Name", "REUSEDLT");
        System.out.println("------------------------------------------------------------------------");
        while (rs.next()) {
            String sysName = rs.getString(1).trim();
            String sqlName = rs.getString(2);
            if (sqlName == null) sqlName = sysName;
            else sqlName = sqlName.trim();
            
            String reuseVal = rs.getString(3).trim();
            String reuseStr = "Y".equalsIgnoreCase(reuseVal) ? "YES" : "NO";
            
            System.out.printf("%-12s | %-30s | %-10s\n", sysName, sqlName, reuseStr);
            total++;
            if ("Y".equalsIgnoreCase(reuseVal)) {
                yesCount++;
            }
        }
        rs.close();
        stmt.close();
        System.out.println("------------------------------------------------------------------------");
        System.out.println("Total physical tables scanned: " + total);
        System.out.println("Tables with REUSEDLT(*YES): " + yesCount);
    }

    private static void disableReuseDlt(Connection conn, String library, String table) throws Exception {
        if (library.isEmpty()) {
            System.out.println("Error: Please specify library name using --disable-reusedlt <library> [table].");
            return;
        }
        
        List<String[]> tablesToDisable = new ArrayList<>();
        
        if (table != null && !table.trim().isEmpty()) {
            String sysTableName = table.toUpperCase();
            String lookSql = "SELECT SYSTEM_TABLE_NAME FROM QSYS2.SYSTABLES WHERE TABLE_SCHEMA = ? AND (TABLE_NAME = ? OR SYSTEM_TABLE_NAME = ?)";
            PreparedStatement lookStmt = conn.prepareStatement(lookSql);
            lookStmt.setString(1, library.toUpperCase());
            lookStmt.setString(2, table.toUpperCase());
            lookStmt.setString(3, table.toUpperCase());
            ResultSet lookRs = lookStmt.executeQuery();
            if (lookRs.next()) {
                sysTableName = lookRs.getString(1).trim();
            }
            lookRs.close();
            lookStmt.close();
            
            tablesToDisable.add(new String[]{sysTableName, table.toUpperCase()});
        } else {
            System.out.println("Scanning library " + library.toUpperCase() + " to find tables with REUSEDLT(*YES)...");
            
            String dspfdCmd = "DSPFD FILE(" + library.toUpperCase() + "/*ALL) TYPE(*ATR) FILEATR(*PF) OUTPUT(*OUTFILE) OUTFILE(QTEMP/ALLPFATR) OUTMBR(*FIRST *REPLACE)";
            try {
                CallableStatement cmdCall = conn.prepareCall("CALL QSYS2.QCMDEXC(?)");
                cmdCall.setString(1, dspfdCmd);
                cmdCall.execute();
                cmdCall.close();
            } catch (Exception ex) {
                System.out.println("Error running DSPFD command: " + ex.getMessage());
                return;
            }
            
            String sql = "SELECT A.PHFILE, B.TABLE_NAME " +
                         "FROM QTEMP.ALLPFATR A " +
                         "LEFT JOIN QSYS2.SYSTABLES B ON A.PHFILE = B.SYSTEM_TABLE_NAME AND B.TABLE_SCHEMA = ? " +
                         "WHERE A.PHRUSE = 'Y'";
            PreparedStatement stmt = conn.prepareStatement(sql);
            stmt.setString(1, library.toUpperCase());
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                String sysName = rs.getString(1).trim();
                String sqlName = rs.getString(2);
                if (sqlName == null) sqlName = sysName;
                else sqlName = sqlName.trim();
                tablesToDisable.add(new String[]{sysName, sqlName});
            }
            rs.close();
            stmt.close();
        }
        
        if (tablesToDisable.isEmpty()) {
            System.out.println("No tables found with REUSEDLT(*YES) in library: " + library.toUpperCase());
            return;
        }
        
        System.out.println("Disabling REUSEDLT (setting to *NO) for " + tablesToDisable.size() + " tables...");
        System.out.println("------------------------------------------------------------------------");
        
        int successCount = 0;
        int failCount = 0;
        
        for (String[] tbl : tablesToDisable) {
            String sysName = tbl[0];
            String sqlName = tbl[1];
            String cmd = "CHGPF FILE(" + library.toUpperCase() + "/" + sysName + ") REUSEDLT(*NO)";
            System.out.println("Executing: " + cmd);
            
            try {
                CallableStatement cmdCall = conn.prepareCall("CALL QSYS2.QCMDEXC(?)");
                cmdCall.setString(1, cmd);
                cmdCall.execute();
                cmdCall.close();
                System.out.println("  -> SUCCESS: " + sqlName + " (" + sysName + ") is now REUSEDLT(*NO)");
                successCount++;
            } catch (Exception ex) {
                System.out.println("  -> FAILED for " + sqlName + ": " + ex.getMessage());
                failCount++;
            }
        }
        System.out.println("------------------------------------------------------------------------");
        System.out.println("Execution Summary:");
        System.out.println("  - Success: " + successCount);
        System.out.println("  - Failures: " + failCount);
    }

    private static void executeMssqlCommand(String host, String db, String user, String pass, String sql) {
        try {
            try (Connection conn = DbConnectionManager.getTargetConnection();
                 Statement stmt = conn.createStatement()) {
                System.out.println("Executing SQL on target database...");
                int rows = stmt.executeUpdate(sql);
                System.out.println("Success! Rows affected: " + rows);
            }
        } catch (Exception e) {
            System.out.println("Error executing command on target: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void executeMssqlQuery(String host, String db, String user, String pass, String sql) {
        try {
            try (Connection conn = DbConnectionManager.getTargetConnection();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {
                System.out.println("Querying target database...");
                ResultSetMetaData meta = rs.getMetaData();
                int cols = meta.getColumnCount();
                
                // Print header
                for (int i = 1; i <= cols; i++) {
                    System.out.print(meta.getColumnName(i) + "\t");
                }
                System.out.println();
                System.out.println("-".repeat(80));

                int rowCount = 0;
                while (rs.next()) {
                    rowCount++;
                    for (int i = 1; i <= cols; i++) {
                        Object val = rs.getObject(i);
                        System.out.print((val == null ? "NULL" : val.toString()) + "\t");
                    }
                    System.out.println();
                }
                System.out.println("\nTotal rows returned: " + rowCount);
            }
        } catch (Exception e) {
            System.out.println("Error executing MSSQL query: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void printHelp() {
        System.out.println("DbHelper - Dynamic Database Utilities Helper Tool");
        System.out.println("Usage:");
        System.out.println("  java DbHelper [command] [options]");
        System.out.println();
        System.out.println("Commands & Options:");
        System.out.println("  --list-tables <library>                      List all physical tables in library (AS400 only).");
        System.out.println("  --show-table <library>.<table_name>          Show detailed schema structured DDL (AS400 only).");
        System.out.println("    [--output-ddl <file_path>]                 (Optional) Write table DDL output to a file.");
        System.out.println("  --create-table --ddl-file <file_path>        Create a table from a DDL SQL file.");
        System.out.println("  --show-journal <library>[.<table_name>]      Show journal/receiver info (AS400 only).");
        System.out.println("  --enable-journal <library>.<table_name>      Enable journal (STRJRNPF) on a table (AS400 only).");
        System.out.println("    [--create-receiver-jrn]                    Auto-create receiver/journal if missing.");
        System.out.println("    [-j <jrn_name>] [--jrnlib <jrn_lib>]       Custom journal name/lib (default: QSQJRN).");
        System.out.println("    [--receiver <rcv_name>]                    Custom receiver name (default: QSQJRN0001).");
        System.out.println("  --disable-journal <library>.<table_name>     Disable journal (ENDJRNPF) on a table (AS400 only).");
        System.out.println("  --query-journal <library>.<journal_name>     Query top journal entries (ordered by descending sequence, AS400 only).");
        System.out.println("    [--limit <N>]                              (Optional) Max entries to return (default: 10).");
        System.out.println("  --mock-data <library>.<table_name> --rows <N> Insert N rows of mockup data into a table.");
        System.out.println("    [--operation <INSERT|UPDATE|DELETE|MIXED>] Type of mockup operation (default: INSERT; MIXED runs all 3).");
        System.out.println("    [--dry-run]                                Print generated SQL statements without inserting.");
        System.out.println("    [--target], [--mssql-target]               Run mock-data operation against Target database instead of Source.");
        System.out.println("  --list-reusedlt <library>                    List all physical tables and their REUSEDLT status (AS400 only).");
        System.out.println("  --disable-reusedlt <library> [table]         Disable REUSEDLT (set to *NO) for a specific table or all tables (AS400 only).");
        System.out.println("  --exec \"<sql_command>\", --mssql-exec         Execute an UPDATE, INSERT, or DELETE command on the Target database.");
        System.out.println("  --query \"<sql_query>\", --mssql-query        Query columns and records from the Target database.");
        System.out.println();
        System.out.println("General Options:");
        System.out.println("  --config <path>                              Path to config JSON file (default: db_config.json).");
        System.out.println("  --help, -h                                   Show this help description.");
    }
}
