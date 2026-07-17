import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.security.Key;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class ReconcileRrn {

    private static final byte[] KEY_VAL = new byte[] {
        'S', 'y', 'n', 'i', 't', 'i', 'V', 'e', 'r', 'i', 'f', 'y', 'K', 'e', 'y', '1'
    };

    static class DualPrintStream extends java.io.PrintStream {
        private final java.io.PrintStream fileOut;

        public DualPrintStream(java.io.OutputStream out, java.io.PrintStream fileOut) {
            super(out, true);
            this.fileOut = fileOut;
        }

        @Override
        public void write(int b) {
            super.write(b);
            fileOut.write(b);
        }

        @Override
        public void write(byte[] buf, int off, int len) {
            super.write(buf, off, len);
            fileOut.write(buf, off, len);
        }

        @Override
        public void flush() {
            super.flush();
            fileOut.flush();
        }
    }

    private static String decryptPassword(String input) {
        if (input == null || !input.startsWith("ENC:")) {
            return input;
        }
        try {
            String encryptedStr = input.substring(4);
            Cipher cipher = Cipher.getInstance("AES");
            Key key = new SecretKeySpec(KEY_VAL, "AES");
            cipher.init(Cipher.DECRYPT_MODE, key);
            byte[] decryptedBytes = cipher.doFinal(Base64.getDecoder().decode(encryptedStr));
            return new String(decryptedBytes, "UTF-8");
        } catch (Exception e) {
            return input;
        }
    }

    public static void main(String[] args) {
        for (String arg : args) {
            if (arg.equalsIgnoreCase("--help") || arg.equalsIgnoreCase("-h")) {
                printHelp();
                System.exit(0);
            }
        }
        if (args.length < 2) {
            printHelp();
            System.exit(1);
        }

        String srcTable = args[0];
        String tgtTable = args[1];

        // Parse options
        String keyCol = null; // Detect from metadata if not supplied
        String ignoreColsStr = "";
        String outFile = "";
        String configPath = "db_config.json";
        boolean runFixed = false;
        boolean listOnly = false;
        String outPksFile = "";
        String verifyPksFile = "";

        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("--key") && i + 1 < args.length) {
                keyCol = args[++i].trim();
            } else if (args[i].equals("--ignore") && i + 1 < args.length) {
                ignoreColsStr = args[++i].trim();
            } else if (args[i].equals("--out") && i + 1 < args.length) {
                outFile = args[++i].trim();
            } else if (args[i].equals("--config") && i + 1 < args.length) {
                configPath = args[++i].trim();
            } else if (args[i].equals("--run-fixed")) {
                runFixed = true;
            } else if (args[i].equals("--list-only")) {
                listOnly = true;
            } else if (args[i].equals("--out-pks") && i + 1 < args.length) {
                outPksFile = args[++i].trim();
            } else if (args[i].equals("--verify-pks") && i + 1 < args.length) {
                verifyPksFile = args[++i].trim();
            }
        }

        PrintStream fileOutStream = null;
        if (!outFile.isEmpty()) {
            try {
                fileOutStream = new PrintStream(new FileOutputStream(outFile, false));
                System.setOut(new DualPrintStream(System.out, fileOutStream));
                System.setErr(new DualPrintStream(System.err, fileOutStream));
                System.out.println("Logging and reconciliation script redirected to: " + outFile);
            } catch (Exception e) {
                System.out.println("Warning: Failed to setup output log file: " + e.getMessage());
            }
        }

        List<List<String>> csvRecords = null;
        if (!verifyPksFile.isEmpty()) {
            try {
                csvRecords = parseCsv(verifyPksFile);
                if (csvRecords.isEmpty()) {
                    System.out.println("Error: CSV file " + verifyPksFile + " is empty!");
                    System.exit(1);
                }
                if (keyCol == null) {
                    List<String> header = csvRecords.get(0);
                    keyCol = String.join(",", header);
                    System.out.println("Auto-detected Key Column from CSV header: " + keyCol);
                }
            } catch (Exception e) {
                System.out.println("Error reading CSV file " + verifyPksFile + ": " + e.getMessage());
                System.exit(1);
            }
        }

        Set<String> ignoreCols = new HashSet<>();
        if (!ignoreColsStr.isEmpty()) {
            for (String col : ignoreColsStr.split(",")) {
                ignoreCols.add(col.trim().toUpperCase());
            }
        }

        String hostIP = "";
        String user = "";
        String password = "";
        String tgHost = "";
        String tgDb = "";
        String tgUser = "";
        String tgPass = "";
        
        String sourceType = "";
        String xmlPath = "";
        String mssqlConnStr = "";

        // Load configs
        try {
            File configFile = new File(configPath);
            if (configFile.exists()) {
                List<String> lines = Files.readAllLines(Paths.get(configPath));
                Map<String, String> configMap = new HashMap<>();
                String currentSection = "";
                
                for (String line : lines) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("\"AS400\"")) {
                        currentSection = "AS400";
                    } else if (trimmed.startsWith("\"Metadata\"")) {
                        currentSection = "Metadata";
                    } else if (trimmed.startsWith("\"TargetMSSQL\"")) {
                        currentSection = "TargetMSSQL";
                    }
                    
                    Pattern p = Pattern.compile("\"(\\w+)\"\\s*:\\s*\"([^\"]*)\"");
                    Matcher m = p.matcher(trimmed);
                    if (m.find()) {
                        String key = m.group(1);
                        String value = m.group(2);
                        configMap.put(currentSection + "." + key, value);
                    }
                }
                
                if (configMap.containsKey("AS400.Host")) hostIP = configMap.get("AS400.Host");
                if (configMap.containsKey("AS400.User")) user = configMap.get("AS400.User");
                if (configMap.containsKey("AS400.Password")) password = decryptPassword(configMap.get("AS400.Password"));
                
                if (configMap.containsKey("TargetMSSQL.Host")) tgHost = configMap.get("TargetMSSQL.Host");
                if (configMap.containsKey("TargetMSSQL.Database")) tgDb = configMap.get("TargetMSSQL.Database");
                if (configMap.containsKey("TargetMSSQL.User")) tgUser = configMap.get("TargetMSSQL.User");
                if (configMap.containsKey("TargetMSSQL.Password")) tgPass = decryptPassword(configMap.get("TargetMSSQL.Password"));
                
                if (configMap.containsKey("Metadata.SourceType")) sourceType = configMap.get("Metadata.SourceType").toUpperCase();
                if (configMap.containsKey("Metadata.XmlPath")) xmlPath = configMap.get("Metadata.XmlPath");
                if (configMap.containsKey("Metadata.MssqlConnectionString")) {
                    mssqlConnStr = configMap.get("Metadata.MssqlConnectionString");
                    Pattern passPat = Pattern.compile("(?i)password=(ENC:[^;]+)");
                    Matcher passMat = passPat.matcher(mssqlConnStr);
                    if (passMat.find()) {
                        String encToken = passMat.group(1);
                        String dbgPass = decryptPassword(encToken);
                        mssqlConnStr = mssqlConnStr.replace(encToken, dbgPass);
                    }
                }
            } else {
                System.out.println("Error: " + configPath + " not found!");
                System.exit(1);
            }
        } catch (Exception e) {
            System.out.println("Error loading config: " + e.getMessage());
            System.exit(1);
        }

        // Auto-detect key if not specified
        if (keyCol == null) {
            System.out.println("No --key specified. Auto-detecting key from metadata (" + sourceType + ")...");
            keyCol = detectKeyFromMetadata(srcTable, sourceType, xmlPath, mssqlConnStr);
            System.out.println("Auto-detected Key Column: " + keyCol);
        }

        Connection as400Conn = null;
        Connection mssqlConn = null;
        Statement as400Stmt = null;
        Statement mssqlStmt = null;
        Statement mssqlExecStmt = null;
        ResultSet as400Rs = null;
        ResultSet mssqlRs = null;

        try {
            System.out.println("Connecting to Source AS400 (" + hostIP + ")...");
            Class.forName("com.ibm.as400.access.AS400JDBCDriver");
            as400Conn = DriverManager.getConnection("jdbc:as400://" + hostIP + ";prompt=false", user, password);
            as400Stmt = as400Conn.createStatement();

            System.out.println("Connecting to Target MSSQL (" + tgHost + ")...");
            Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
            String mssqlUrl = "jdbc:sqlserver://" + tgHost + ";databaseName=" + tgDb + ";user=" + tgUser + ";password=" + tgPass + ";encrypt=false;trustServerCertificate=true;";
            mssqlConn = DriverManager.getConnection(mssqlUrl);
            mssqlStmt = mssqlConn.createStatement();
            
            if (runFixed) {
                mssqlExecStmt = mssqlConn.createStatement();
                System.out.println("👉 Mode: --run-fixed enabled. SQL fixes will be executed live on the target database!");
            } else if (listOnly) {
                System.out.println("👉 Mode: --list-only enabled. Discrepancies will be listed without generating/running SQL scripts.");
            } else {
                System.out.println("👉 Mode: Dry-Run (Default). SQL statements will be generated but NOT executed.");
            }

            // 1. Resolve columns list using metadata query
            System.out.println("Detecting columns to compare...");
            Set<String> srcCols = getColumns(as400Conn, srcTable);
            Set<String> tgtCols = getColumns(mssqlConn, tgtTable);
            
            // Common columns intersection
            Set<String> commonCols = new LinkedHashSet<>();
            for (String col : srcCols) {
                if (tgtCols.contains(col)) {
                    commonCols.add(col);
                }
            }

            // Remove keys and ignored columns from comparison list
            String[] keyCols = keyCol.split(",");
            for (int i = 0; i < keyCols.length; i++) {
                keyCols[i] = keyCols[i].trim();
                commonCols.remove(keyCols[i].toUpperCase());
            }
            
            for (String ignored : ignoreCols) {
                commonCols.remove(ignored);
            }

            System.out.println("Comparing key column(s): " + keyCol);
            System.out.println("Comparing data columns: " + commonCols);
            if (!ignoreCols.isEmpty()) {
                System.out.println("Ignored columns: " + ignoreCols);
            }

            // Build select query lists
            StringBuilder srcFields = new StringBuilder();
            StringBuilder tgtFields = new StringBuilder();
            
            for (int i = 0; i < keyCols.length; i++) {
                String kCol = keyCols[i];
                if (i > 0) {
                    srcFields.append(", ");
                    tgtFields.append(", ");
                }
                if (kCol.equalsIgnoreCase("RRN")) {
                    srcFields.append("RRN(A) AS RRN");
                    tgtFields.append("RRN");
                } else {
                    srcFields.append(kCol);
                    tgtFields.append(kCol);
                }
            }

            for (String col : commonCols) {
                srcFields.append(", A.").append(col);
                tgtFields.append(", ").append(col);
            }

            System.out.println("\n/* RECONCILIATION SCRIPT FOR " + srcTable + " -> " + tgtTable + " */\n");

            ReconcileStats stats = new ReconcileStats();

            if (!verifyPksFile.isEmpty() && csvRecords != null) {
                // Get key column types from source
                int[] keyTypes = new int[keyCols.length];
                try (Statement stmt = as400Conn.createStatement();
                     ResultSet rs = stmt.executeQuery("SELECT " + keyCol + " FROM " + srcTable + " WHERE 1=0")) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 0; i < keyCols.length; i++) {
                        keyTypes[i] = meta.getColumnType(i + 1);
                    }
                }
                
                int batchSize = 500;
                System.out.println("Reconciling specific PKs list from " + verifyPksFile + " (" + (csvRecords.size() - 1) + " keys)...");
                for (int start = 1; start < csvRecords.size(); start += batchSize) {
                    int end = Math.min(start + batchSize, csvRecords.size());
                    List<List<String>> batch = csvRecords.subList(start, end);
                    
                    StringBuilder where = new StringBuilder(" WHERE ");
                    for (int p = 0; p < batch.size(); p++) {
                        if (p > 0) where.append(" OR ");
                        where.append("(");
                        List<String> pkVals = batch.get(p);
                        for (int k = 0; k < keyCols.length; k++) {
                            if (k > 0) where.append(" AND ");
                            String colName = keyCols[k].trim();
                            String val = k < pkVals.size() ? pkVals.get(k) : "null";
                            where.append(colName).append(" = ").append(formatCsvValue(val, keyTypes[k]));
                        }
                        where.append(")");
                    }
                    
                    String batchSrcSql = "SELECT " + srcFields + " FROM " + srcTable + " A " + where + " ORDER BY " + (keyCol.equalsIgnoreCase("RRN") ? "RRN(A)" : keyCol);
                    String batchTgtSql = "SELECT " + tgtFields + " FROM " + tgtTable + " " + where + " ORDER BY " + keyCol;
                    
                    try (ResultSet batchSrcRs = as400Stmt.executeQuery(batchSrcSql);
                         ResultSet batchTgtRs = mssqlStmt.executeQuery(batchTgtSql)) {
                        reconcileResultSets(batchSrcRs, batchTgtRs, keyCols, commonCols, runFixed, listOnly, mssqlExecStmt, tgtTable, stats);
                    }
                }
            } else {
                String srcSql = "SELECT " + srcFields + " FROM " + srcTable + " A ORDER BY " + (keyCol.equalsIgnoreCase("RRN") ? "RRN(A)" : keyCol);
                String tgtSql = "SELECT " + tgtFields + " FROM " + tgtTable + " ORDER BY " + keyCol;

                System.out.println("Querying source RRNs sequentially...");
                as400Rs = as400Stmt.executeQuery(srcSql);
                System.out.println("Querying target RRNs sequentially...");
                mssqlRs = mssqlStmt.executeQuery(tgtSql);

                reconcileResultSets(as400Rs, mssqlRs, keyCols, commonCols, runFixed, listOnly, mssqlExecStmt, tgtTable, stats);
            }

            System.out.println("\n==================================================");
            System.out.println("RECONCILIATION SUMMARY FOR " + srcTable + " -> " + tgtTable);
            System.out.println("==================================================");
            System.out.println("Source Table Path: " + srcTable);
            System.out.println("Target Table Path: " + tgtTable);
            System.out.println("Missing Records on Target (exist on Source): " + stats.missingCount);
            System.out.println("Orphan Records on Target (deleted on Source): " + stats.orphanCount);
            System.out.println("Mismatched Columns Records (exist on both but different): " + stats.mismatchCount);
            System.out.println("Total Rows Processed: " + stats.totalProcessed);
            System.out.println("--------------------------------------------------");

            if (!outPksFile.isEmpty()) {
                System.out.println("Writing discrepancies to PK CSV: " + outPksFile);
                writeCsv(outPksFile, keyCols, stats.discrepancyPks);
            }

        } catch (Exception e) {
            System.out.println("\nError executing reconciliation: " + e.getMessage());
            e.printStackTrace();
        } finally {
            try { if (as400Rs != null) as400Rs.close(); } catch (Exception e) {}
            try { if (mssqlRs != null) mssqlRs.close(); } catch (Exception e) {}
            try { if (as400Stmt != null) as400Stmt.close(); } catch (Exception e) {}
            try { if (mssqlStmt != null) mssqlStmt.close(); } catch (Exception e) {}
            try { if (mssqlExecStmt != null) mssqlExecStmt.close(); } catch (Exception e) {}
            try { if (as400Conn != null) as400Conn.close(); } catch (Exception e) {}
            try { if (mssqlConn != null) mssqlConn.close(); } catch (Exception e) {}
            if (fileOutStream != null) {
                try {
                    fileOutStream.flush();
                    fileOutStream.close();
                } catch (Exception e) {}
            }
        }
    }

    private static class ReconcileStats {
        long totalProcessed = 0;
        long missingCount = 0;
        long orphanCount = 0;
        long mismatchCount = 0;
        List<List<Object>> discrepancyPks = new ArrayList<>();
    }

    private static List<Object> getKeyValue(ResultSet rs, int keyColsCount) throws Exception {
        List<Object> key = new ArrayList<>();
        for (int i = 1; i <= keyColsCount; i++) {
            key.add(rs.getObject(i));
        }
        return key;
    }

    private static int compareKeys(List<Object> k1, List<Object> k2) {
        int size = Math.min(k1.size(), k2.size());
        for (int i = 0; i < size; i++) {
            int cmp = compareObjects(k1.get(i), k2.get(i));
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(k1.size(), k2.size());
    }

    private static String formatKeyColsAndValues(String[] keyCols, List<Object> keyValues) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keyCols.length; i++) {
            if (i > 0) sb.append(", ");
            String valStr = "null";
            if (i < keyValues.size() && keyValues.get(i) != null) {
                valStr = keyValues.get(i).toString().trim();
            }
            sb.append(keyCols[i].trim()).append("=").append(valStr);
        }
        return sb.toString();
    }

    private static void reconcileResultSets(
            ResultSet as400Rs, ResultSet mssqlRs,
            String[] keyCols, Set<String> commonCols,
            boolean runFixed, boolean listOnly,
            Statement mssqlExecStmt, String tgtTable,
            ReconcileStats stats) throws Exception {
        
        ResultSetMetaData srcMeta = as400Rs.getMetaData();
        ResultSetMetaData tgtMeta = mssqlRs.getMetaData();
        int K = keyCols.length;

        boolean hasSrc = as400Rs.next();
        boolean hasTgt = mssqlRs.next();

        while (hasSrc || hasTgt) {
            stats.totalProcessed++;
            if (stats.totalProcessed % 500000 == 0) {
                System.out.println("   Processed " + stats.totalProcessed + " rows...");
            }

            if (hasSrc && hasTgt) {
                List<Object> srcKey = getKeyValue(as400Rs, K);
                List<Object> tgtKey = getKeyValue(mssqlRs, K);

                int cmp = compareKeys(srcKey, tgtKey);

                if (cmp == 0) {
                    // Keys match, compare column values
                    List<String> diffCols = new ArrayList<>();
                    List<Object> diffVals = new ArrayList<>();
                    List<Integer> diffTypes = new ArrayList<>();

                    for (int i = 0; i < commonCols.size(); i++) {
                        Object srcVal = as400Rs.getObject(i + K + 1);
                        Object tgtVal = mssqlRs.getObject(i + K + 1);

                        if (!valuesEqual(srcVal, tgtVal)) {
                            String colName = srcMeta.getColumnName(i + K + 1);
                            diffCols.add(colName);
                            diffVals.add(srcVal);
                            diffTypes.add(srcMeta.getColumnType(i + K + 1));
                        }
                    }

                    if (!diffCols.isEmpty()) {
                        stats.mismatchCount++;
                        stats.discrepancyPks.add(srcKey);
                        
                        if (listOnly) {
                            System.out.println("PK: [" + formatKeyColsAndValues(keyCols, srcKey) + "], Column: " + String.join(", ", diffCols));
                        } else {
                            // Generate UPDATE statement
                            StringBuilder update = new StringBuilder("UPDATE " + tgtTable + " SET ");
                            for (int i = 0; i < diffCols.size(); i++) {
                                update.append(diffCols.get(i)).append(" = ").append(formatValue(diffVals.get(i), diffTypes.get(i)));
                                if (i < diffCols.size() - 1) {
                                    update.append(", ");
                                }
                            }
                            update.append(" WHERE ");
                            for (int i = 0; i < K; i++) {
                                if (i > 0) update.append(" AND ");
                                update.append(keyCols[i].trim()).append(" = ").append(formatValue(srcKey.get(i), srcMeta.getColumnType(i + 1)));
                            }
                            update.append(";");
                            System.out.println("/* Data Mismatch on key " + srcKey + " (Cols: " + diffCols + ") */");
                            System.out.println(update.toString());
                            
                            if (runFixed && mssqlExecStmt != null) {
                                try {
                                    mssqlExecStmt.executeUpdate(update.toString());
                                    System.out.println("  -> [LIVE EXEC] Mismatch fixed successfully.");
                                } catch (Exception ex) {
                                    System.out.println("  -> [LIVE EXEC ERROR] Failed to fix mismatch: " + ex.getMessage());
                                }
                            }
                        }
                    }

                    hasSrc = as400Rs.next();
                    hasTgt = mssqlRs.next();
                } else if (cmp < 0) {
                    // Source key is smaller, meaning it is missing on target
                    stats.missingCount++;
                    stats.discrepancyPks.add(srcKey);

                    if (listOnly) {
                        System.out.println("PK: [" + formatKeyColsAndValues(keyCols, srcKey) + "], Missing on Target");
                    } else {
                        // Generate INSERT statement
                        StringBuilder insert = new StringBuilder("INSERT INTO " + tgtTable + " (");
                        for (int i = 0; i < K; i++) {
                            if (i > 0) insert.append(", ");
                            insert.append(keyCols[i].trim());
                        }
                        StringBuilder values = new StringBuilder(" VALUES (");
                        for (int i = 0; i < K; i++) {
                            if (i > 0) values.append(", ");
                            values.append(formatValue(srcKey.get(i), srcMeta.getColumnType(i + 1)));
                        }

                        int idx = K + 1;
                        for (String col : commonCols) {
                            insert.append(", ").append(col);
                            values.append(", ").append(formatValue(as400Rs.getObject(idx), srcMeta.getColumnType(idx)));
                            idx++;
                        }
                        insert.append(")").append(values).append(");");
                        System.out.println("/* Missing on Target: Key " + srcKey + " */");
                        System.out.println(insert.toString());
                        
                        if (runFixed && mssqlExecStmt != null) {
                            try {
                                mssqlExecStmt.executeUpdate(insert.toString());
                                System.out.println("  -> [LIVE EXEC] Inserted missing row successfully.");
                            } catch (Exception ex) {
                                System.out.println("  -> [LIVE EXEC ERROR] Failed to insert row: " + ex.getMessage());
                            }
                        }
                    }
                    
                    hasSrc = as400Rs.next();
                } else {
                    // Target key is smaller, meaning it is an orphan on target
                    stats.orphanCount++;
                    stats.discrepancyPks.add(tgtKey);

                    if (listOnly) {
                        System.out.println("PK: [" + formatKeyColsAndValues(keyCols, tgtKey) + "], Orphan on Target");
                    } else {
                        // Generate DELETE statement
                        StringBuilder delete = new StringBuilder("DELETE FROM " + tgtTable + " WHERE ");
                        for (int i = 0; i < K; i++) {
                            if (i > 0) delete.append(" AND ");
                            delete.append(keyCols[i].trim()).append(" = ").append(formatValue(tgtKey.get(i), tgtMeta.getColumnType(i + 1)));
                        }
                        delete.append(";");
                        System.out.println("/* Orphan on Target: Key " + tgtKey + " */");
                        System.out.println(delete.toString());
                        
                        if (runFixed && mssqlExecStmt != null) {
                            try {
                                mssqlExecStmt.executeUpdate(delete.toString());
                                System.out.println("  -> [LIVE EXEC] Deleted orphan row successfully.");
                            } catch (Exception ex) {
                                System.out.println("  -> [LIVE EXEC ERROR] Failed to delete row: " + ex.getMessage());
                            }
                        }
                    }
                    
                    hasTgt = mssqlRs.next();
                }
            } else if (hasSrc) {
                // Only source has rows left
                stats.missingCount++;
                List<Object> srcKey = getKeyValue(as400Rs, K);
                stats.discrepancyPks.add(srcKey);

                if (listOnly) {
                    System.out.println("PK: [" + formatKeyColsAndValues(keyCols, srcKey) + "], Missing on Target");
                } else {
                    StringBuilder insert = new StringBuilder("INSERT INTO " + tgtTable + " (");
                    for (int i = 0; i < K; i++) {
                        if (i > 0) insert.append(", ");
                        insert.append(keyCols[i].trim());
                    }
                    StringBuilder values = new StringBuilder(" VALUES (");
                    for (int i = 0; i < K; i++) {
                        if (i > 0) values.append(", ");
                        values.append(formatValue(srcKey.get(i), srcMeta.getColumnType(i + 1)));
                    }

                    int idx = K + 1;
                    for (String col : commonCols) {
                        insert.append(", ").append(col);
                        values.append(", ").append(formatValue(as400Rs.getObject(idx), srcMeta.getColumnType(idx)));
                        idx++;
                    }
                    insert.append(")").append(values).append(");");
                    System.out.println("/* Missing on Target: Key " + srcKey + " */");
                    System.out.println(insert.toString());
                    
                    if (runFixed && mssqlExecStmt != null) {
                        try {
                            mssqlExecStmt.executeUpdate(insert.toString());
                            System.out.println("  -> [LIVE EXEC] Inserted missing row successfully.");
                        } catch (Exception ex) {
                            System.out.println("  -> [LIVE EXEC ERROR] Failed to insert row: " + ex.getMessage());
                        }
                    }
                }
                
                hasSrc = as400Rs.next();
            } else {
                // Only target has rows left
                stats.orphanCount++;
                List<Object> tgtKey = getKeyValue(mssqlRs, K);
                stats.discrepancyPks.add(tgtKey);

                if (listOnly) {
                    System.out.println("PK: [" + formatKeyColsAndValues(keyCols, tgtKey) + "], Orphan on Target");
                } else {
                    StringBuilder delete = new StringBuilder("DELETE FROM " + tgtTable + " WHERE ");
                    for (int i = 0; i < K; i++) {
                        if (i > 0) delete.append(" AND ");
                        delete.append(keyCols[i].trim()).append(" = ").append(formatValue(tgtKey.get(i), tgtMeta.getColumnType(i + 1)));
                    }
                    delete.append(";");
                    System.out.println("/* Orphan on Target: Key " + tgtKey + " */");
                    System.out.println(delete.toString());
                    
                    if (runFixed && mssqlExecStmt != null) {
                        try {
                            mssqlExecStmt.executeUpdate(delete.toString());
                            System.out.println("  -> [LIVE EXEC] Deleted orphan row successfully.");
                        } catch (Exception ex) {
                            System.out.println("  -> [LIVE EXEC ERROR] Failed to delete row: " + ex.getMessage());
                        }
                    }
                }
                
                hasTgt = mssqlRs.next();
            }
        }
    }

    private static List<List<String>> parseCsv(String filePath) throws Exception {
        List<List<String>> records = new ArrayList<>();
        List<String> lines = Files.readAllLines(Paths.get(filePath));
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            List<String> row = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean inQuotes = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '"') {
                    inQuotes = !inQuotes;
                } else if (c == ',' && !inQuotes) {
                    row.add(cur.toString().trim());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
            row.add(cur.toString().trim());
            records.add(row);
        }
        return records;
    }

    private static void writeCsv(String filePath, String[] keyCols, List<List<Object>> records) {
        try (PrintWriter writer = new PrintWriter(new FileOutputStream(filePath, false))) {
            // Write header
            writer.println(String.join(",", keyCols));
            // Write rows
            for (List<Object> row : records) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < row.size(); i++) {
                    if (i > 0) sb.append(",");
                    Object val = row.get(i);
                    if (val == null) {
                        sb.append("");
                    } else {
                        String s = val.toString().trim();
                        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
                            s = "\"" + s.replace("\"", "\"\"") + "\"";
                        }
                        sb.append(s);
                    }
                }
                writer.println(sb.toString());
            }
        } catch (Exception e) {
            System.out.println("Error writing CSV file " + filePath + ": " + e.getMessage());
        }
    }

    private static String formatCsvValue(String val, int type) {
        if (val == null || val.equalsIgnoreCase("null")) {
            return "NULL";
        }
        if (type == java.sql.Types.INTEGER || type == java.sql.Types.BIGINT || 
            type == java.sql.Types.SMALLINT || type == java.sql.Types.TINYINT ||
            type == java.sql.Types.NUMERIC || type == java.sql.Types.DECIMAL ||
            type == java.sql.Types.DOUBLE || type == java.sql.Types.FLOAT ||
            type == java.sql.Types.REAL) {
            return val;
        }
        return "'" + val.replace("'", "''") + "'";
    }

    private static void printHelp() {
        System.out.println("ReconcileRrn - Record-level Sync Verification & Reconciliation Tool");
        System.out.println("Usage:");
        System.out.println("  ./reconcile.sh <source_table> <target_table> [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --key <col>        Key column name (default: auto-detected from metadata). Supports composite comma-separated values.");
        System.out.println("  --ignore <cols>    Comma-separated list of columns to ignore during value comparison.");
        System.out.println("  --out <file>       File path to save the execution logs and SQL statements.");
        System.out.println("  --run-fixed        Execute the generated insert/update/delete SQL statements live on the target database.");
        System.out.println("  --config <path>    Path to config JSON file (default: db_config.json).");
        System.out.println("  --list-only        List discrepancy rows only (reports table paths, mismatch columns and PKs, no SQL generation).");
        System.out.println("  --out-pks <file>   Generate a CSV file with the PKs of all discrepancy rows.");
        System.out.println("  --verify-pks <file> Reconcile only on the specific PK list provided in the CSV file.");
        System.out.println();
        System.out.println("Example:");
        System.out.println("  ./reconcile.sh DVSDTA.USRDPF Polisy400.dbo.USRDPF --ignore LAST_UPDATED --out USRDPF_sync.log --run-fixed");
    }

    private static String detectKeyFromMetadata(String tableFullName, String sourceType, String xmlPath, String mssqlConnStr) {
        String tableName = tableFullName;
        if (tableFullName.contains(".")) {
            tableName = tableFullName.substring(tableFullName.lastIndexOf('.') + 1);
        }
        
        if ("XML".equalsIgnoreCase(sourceType) && xmlPath != null && !xmlPath.isEmpty()) {
            try {
                File file = new File(xmlPath);
                if (file.exists()) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    DocumentBuilder builder = factory.newDocumentBuilder();
                    Document doc = builder.parse(file);
                    
                    // 1. Find Table ID
                    String tableId = "";
                    NodeList tbls = doc.getElementsByTagName("DBMMTables");
                    for (int i = 0; i < tbls.getLength(); i++) {
                        Element el = (Element) tbls.item(i);
                        String name = el.getElementsByTagName("Name").item(0).getTextContent().trim();
                        if (name.equalsIgnoreCase(tableName)) {
                            tableId = el.getElementsByTagName("TableID").item(0).getTextContent().trim();
                            break;
                        }
                    }
                    
                    if (!tableId.isEmpty()) {
                        // 2. Find Replication ID
                        String replId = "";
                        NodeList reps = doc.getElementsByTagName("DBMMReplications");
                        for (int i = 0; i < reps.getLength(); i++) {
                            Element el = (Element) reps.item(i);
                            String srcTid = el.getElementsByTagName("SrcTableID").item(0).getTextContent().trim();
                            if (srcTid.equals(tableId)) {
                                replId = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                                break;
                            }
                        }
                        
                        if (!replId.isEmpty()) {
                            // 3. Find primary key Pos mapping
                            NodeList fms = doc.getElementsByTagName("DBMMFieldMappings");
                            for (int i = 0; i < fms.getLength(); i++) {
                                Element el = (Element) fms.item(i);
                                String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                                if (rid.equals(replId)) {
                                    NodeList srcExprList = el.getElementsByTagName("SrcExpression");
                                    if (srcExprList.getLength() > 0) {
                                        String expr = srcExprList.item(0).getTextContent().trim();
                                        if ("[!RecordID]".equals(expr)) {
                                            return "RRN";
                                        }
                                    }
                                }
                            }
                            
                            // Check if standard primary key is defined in the fields
                            NodeList fields = doc.getElementsByTagName("DBMMFields");
                            for (int i = 0; i < fields.getLength(); i++) {
                                Element el = (Element) fields.item(i);
                                String tid = el.getElementsByTagName("TableID").item(0).getTextContent().trim();
                                if (tid.equals(tableId)) {
                                    NodeList pkPosList = el.getElementsByTagName("PrimaryKeyPos");
                                    if (pkPosList.getLength() > 0) {
                                        int pkPos = Integer.parseInt(pkPosList.item(0).getTextContent().trim());
                                        if (pkPos > 0) {
                                            return el.getElementsByTagName("Name").item(0).getTextContent().trim();
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                System.out.println("Warning: Auto-detection from XML failed: " + e.getMessage());
            }
        } else if ("MSSQL".equalsIgnoreCase(sourceType) && mssqlConnStr != null && !mssqlConnStr.isEmpty()) {
            String jdbcUrl = mssqlConnStr;
            if (!jdbcUrl.startsWith("jdbc:sqlserver:")) {
                String host = "localhost", db = "", u = "", p = "";
                for (String part : mssqlConnStr.split(";")) {
                    String[] kv = part.split("=", 2);
                    if (kv.length == 2) {
                        String k = kv[0].trim().toLowerCase();
                        String v = kv[1].trim();
                        if (k.equals("server")) host = v;
                        else if (k.equals("database")) db = v;
                        else if (k.equals("user id") || k.equals("user")) u = v;
                        else if (k.equals("password") || k.equals("pwd")) p = v;
                    }
                }
                jdbcUrl = "jdbc:sqlserver://" + host + ";databaseName=" + db + ";user=" + u + ";password=" + p + ";encrypt=false;trustServerCertificate=true;";
            }
            String query = "SELECT TOP 1 CAST(FM.SrcExpression AS nvarchar(255)) AS SrcExpr, F_src.Name AS SrcColName, F_src.PrimaryKeyPos, F_trg.PrimaryKeyPos " +
                           "FROM DBMMReplications R " +
                           "INNER JOIN DBMMTables T ON R.SrcTableID = T.TableID " +
                           "INNER JOIN DBMMFieldMappings FM ON R.ReplicationID = FM.ReplicationID " +
                           "LEFT JOIN DBMMFields F_src ON FM.SrcFieldID = F_src.FieldID " +
                           "LEFT JOIN DBMMFields F_trg ON FM.TrgFieldID = F_trg.FieldID " +
                           "WHERE T.Name = ? AND (F_src.PrimaryKeyPos > 0 OR F_trg.PrimaryKeyPos > 0 OR CAST(FM.SrcExpression AS nvarchar(255)) = '[!RecordID]') " +
                           "ORDER BY F_src.PrimaryKeyPos DESC";
            try {
                Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
                try (Connection conn = DriverManager.getConnection(jdbcUrl);
                     java.sql.PreparedStatement pstmt = conn.prepareStatement(query)) {
                    pstmt.setString(1, tableName);
                    try (ResultSet rs = pstmt.executeQuery()) {
                        if (rs.next()) {
                            String srcExpr = rs.getString("SrcExpr");
                            if ("[!RecordID]".equals(srcExpr)) {
                                return "RRN";
                            }
                            return rs.getString("SrcColName");
                        }
                    }
                }
            } catch (Exception e) {
                System.out.println("Warning: Auto-detection from MSSQL failed: " + e.getMessage());
            }
        }
        
        System.out.println("Warning: Could not auto-detect key from metadata. Falling back to default: RRN");
        return "RRN";
    }

    private static Set<String> getColumns(Connection conn, String tableName) throws Exception {
        Set<String> columns = new LinkedHashSet<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM " + tableName + " WHERE 1=0")) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                columns.add(meta.getColumnName(i).toUpperCase());
            }
        }
        return columns;
    }

    private static int compareObjects(Object o1, Object o2) {
        if (o1 instanceof Number && o2 instanceof Number) {
            double d1 = ((Number)o1).doubleValue();
            double d2 = ((Number)o2).doubleValue();
            return Double.compare(d1, d2);
        }
        return o1.toString().compareTo(o2.toString());
    }

    private static boolean valuesEqual(Object o1, Object o2) {
        if (o1 == null && o2 == null) return true;
        if (o1 == null || o2 == null) return false;
        
        if (o1 instanceof Number && o2 instanceof Number) {
            return Double.compare(((Number)o1).doubleValue(), ((Number)o2).doubleValue()) == 0;
        }
        
        // Strip string paddings
        if (o1 instanceof String && o2 instanceof String) {
            return ((String)o1).trim().equals(((String)o2).trim());
        }
        
        return o1.toString().trim().equals(o2.toString().trim());
    }

    private static String formatValue(Object val, int type) {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof String) {
            return "'" + ((String)val).replace("'", "''").trim() + "'";
        }
        if (val instanceof java.sql.Date || val instanceof java.sql.Timestamp || val instanceof java.sql.Time) {
            return "'" + val.toString().trim() + "'";
        }
        return val.toString().trim();
    }
}
