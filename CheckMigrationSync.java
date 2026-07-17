import java.io.BufferedReader;
import java.io.Console;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.Key;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class CheckMigrationSync {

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

        @Override
        public void close() {
            super.close();
            fileOut.close();
        }
    }

    private static long currentJournalSeq = -1;
    private static String journalLib = "TBLIBTST";
    private static String journalName = "QSQJRN";
    private static String attachedReceiver = "UNKNOWN";
    private static final String VERSION = "v1.5-Timezone-Sync-Fix";
    private static int netTimezoneShiftHours = 0;
    private static final java.io.PrintStream consoleOut = System.out;

    private static void printProgress(String msg) {
        String formatStr = "\r%-80s";
        if (msg.length() > 80) {
            consoleOut.print("\r" + msg);
        } else {
            consoleOut.printf(formatStr, msg);
        }
        consoleOut.flush();
    }

    private static void clearProgress() {
        consoleOut.print("\r                                                                                \r");
        consoleOut.flush();
    }

    static class PkMapping {
        String srcCol = "";
        String trgCol = "";
        int pkPos;
    }

    static class ColMapping {
        String srcCol = "";
        String trgCol = "";
        String srcType = "";
    }

    static class TableInfo {
        String schemaName;
        String tableName;
        String tableId;
        String systemName; 
        boolean usesRrnPk;
        String targetSchemaName; 
        String targetTableName;  
        String targetCatalogName = "";
        List<PkMapping> pkMappings = new ArrayList<>();
        List<ColMapping> colMappings = new ArrayList<>();
        
        long metaTxId = 0;
        long metaTxTS = 0;
        long lastRecordSeq = 0;
        String srcDbPks = "";
        String tgtDbPks = "";
        
        String reuseDltStr = "UNKNOWN";
        long srcMaxRrn = -1;
        long tgtMaxRrn = -1;
        long srcRowCount = -1;
        long tgtRowCount = -1;
        long srcActiveRows = -1;
        long srcDeletedRows = -1;
        int mappedColsCount = 0;
        int checkedRowsCount = 0;
        int mismatchedRowsCount = 0;
        String sampleStatus = "N/A";

        // Table-specific journal details
        String tableJournalLib = "TBLIBTST";
        String tableJournalName = "QSQJRN";
        String tableJournalReceiver = "N/A";
        long tableJournalSeq = -1;
    }

    public static void main(String[] args) {
        boolean encryptMode = false;
        boolean rrnOnly = false;
        boolean helpMode = false;
        boolean showCount = false;
        boolean showPks = false;
        boolean showPksFull = false;
        boolean rrnMode = false;
        boolean seqMode = false;
        boolean verbose = false;
        boolean debug = false;
        boolean testConnectionMode = false;
        boolean metaSourceMode = false;
        String fromFilePath = null;
        String logFilePath = null;
        String filterTable = null;
        
        String sampleFirst = null;
        String sampleLast = null;
        String sampleRandom = null;
        String sampleFilePath = null;
        boolean sampleOptionProvided = false;
        String configPath = "db_config.json";
        int splitThreads = 10;

        boolean hasActiveOption = false;

        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--encrypt")) {
                encryptMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--rrn-only")) {
                rrnOnly = true;
            } else if (args[i].equals("--help") || args[i].equals("-h")) {
                helpMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--show-count") || args[i].equals("--count")) {
                showCount = true;
                hasActiveOption = true;
            } else if (args[i].equals("--show-pks")) {
                showPks = true;
                hasActiveOption = true;
            } else if (args[i].equals("--show-pks-full")) {
                showPks = true;
                showPksFull = true;
                hasActiveOption = true;
            } else if (args[i].equals("--rrn")) {
                rrnMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--seq")) {
                seqMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--verbose")) {
                verbose = true;
            } else if (args[i].equals("--debug")) {
                debug = true;
            } else if (args[i].equals("--test-connection")) {
                testConnectionMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--log-file") && i + 1 < args.length) {
                logFilePath = args[++i];
            } else if (args[i].equals("--from-file") && i + 1 < args.length) {
                fromFilePath = args[++i];
            } else if (args[i].equals("--table") && i + 1 < args.length) {
                filterTable = args[++i];
            } else if (args[i].equals("--meta-source")) {
                metaSourceMode = true;
                hasActiveOption = true;
            } else if (args[i].equals("--sample-first") && i + 1 < args.length) {
                sampleFirst = args[++i];
                sampleOptionProvided = true;
                hasActiveOption = true;
            } else if (args[i].equals("--sample-last") && i + 1 < args.length) {
                sampleLast = args[++i];
                sampleOptionProvided = true;
                hasActiveOption = true;
            } else if (args[i].equals("--sample-random") && i + 1 < args.length) {
                sampleRandom = args[++i];
                sampleOptionProvided = true;
                hasActiveOption = true;
            } else if (args[i].equals("--sample-file") && i + 1 < args.length) {
                sampleFilePath = args[++i];
                sampleOptionProvided = true;
                hasActiveOption = true;
            } else if (args[i].equals("--split-threads") && i + 1 < args.length) {
                try {
                    splitThreads = Integer.parseInt(args[++i]);
                } catch (NumberFormatException nfe) {
                    System.err.println("Warning: Invalid number for --split-threads, using default 10.");
                }
            } else if (!args[i].startsWith("-")) {
                configPath = args[i];
            }
        }

        // Validate options combination
        int activeModesCount = 0;
        if (metaSourceMode) activeModesCount++;
        if (showCount) activeModesCount++;
        if (showPks) activeModesCount++;
        if (rrnMode) activeModesCount++;
        if (seqMode) activeModesCount++;
        if (encryptMode) activeModesCount++;
        if (sampleOptionProvided) activeModesCount++;
        if (testConnectionMode) activeModesCount++;

        if (activeModesCount > 1) {
            System.err.println("Error: Multiple incompatible main execution modes specified.");
            printHelp();
            return;
        }

        if (rrnOnly && !rrnMode) {
            System.err.println("Error: Option --rrn-only can only be used in conjunction with --rrn.");
            printHelp();
            return;
        }

        if (verbose && (showCount || showPks || rrnMode || seqMode || encryptMode)) {
            System.err.println("Error: Option --verbose is only supported in --meta-source mode or sample data verification mode.");
            printHelp();
            return;
        }

        if (logFilePath != null) {
            try {
                java.io.PrintStream fileOut = new java.io.PrintStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(logFilePath, true)), true);
                System.setOut(new DualPrintStream(System.out, fileOut));
                System.setErr(new DualPrintStream(System.err, fileOut));
            } catch (Exception e) {
                System.out.println("Warning: Failed to initialize log file: " + e.getMessage());
            }
        }

        // Default behavior: show help if no action options are provided
        if (!hasActiveOption || helpMode) {
            printHelp();
            return;
        }

        if (encryptMode) {
            encryptUtility();
            return;
        }

        // Set default sampling count if a sample operation was chosen but size unspecified
        if (sampleOptionProvided && sampleFirst == null && sampleLast == null && sampleRandom == null && sampleFilePath == null) {
            sampleFirst = "5";
        }

        String sourceType = "XML";
        String xmlPath = "Metadata_20260702offline.xml";
        String sqlCePath = "C:\\Program Files\\Syniti\\Data Replication V9\\SQLServerCe\\metadata.sdf";
        
        // AS400 Source defaults
        String hostIP = "161.82.146.249";
        String user = "user001";
        String password = "";
        
        // Target MSSQL defaults
        String tgHost = "192.168.13.226";
        String tgDb = "synitidb";
        String tgUser = "sa";
        String tgPass = "";
        
        String mssqlConnStr = "";

        // 1. Load Configurations from db_config.json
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
                if (configMap.containsKey("Metadata.SourceType")) sourceType = configMap.get("Metadata.SourceType").toUpperCase();
                if (configMap.containsKey("Metadata.XmlPath")) xmlPath = configMap.get("Metadata.XmlPath");
                if (configMap.containsKey("Metadata.SqlCePath")) sqlCePath = configMap.get("Metadata.SqlCePath");
                if (configMap.containsKey("Metadata.MssqlConnectionString")) {
                    mssqlConnStr = configMap.get("Metadata.MssqlConnectionString");
                    Pattern passPat = Pattern.compile("(?i)password=(ENC:[^;]+)");
                    Matcher passMat = passPat.matcher(mssqlConnStr);
                    if (passMat.find()) {
                        String encToken = passMat.group(1);
                        String decPass = decryptPassword(encToken);
                        mssqlConnStr = mssqlConnStr.replace(encToken, decPass);
                    }
                }
                
                if (configMap.containsKey("TargetMSSQL.Host")) tgHost = configMap.get("TargetMSSQL.Host");
                if (configMap.containsKey("TargetMSSQL.Database")) tgDb = configMap.get("TargetMSSQL.Database");
                if (configMap.containsKey("TargetMSSQL.User")) tgUser = configMap.get("TargetMSSQL.User");
                if (configMap.containsKey("TargetMSSQL.Password")) tgPass = decryptPassword(configMap.get("TargetMSSQL.Password"));
                
                System.out.println("Loaded configurations from: " + configPath);
            }
        } catch (Exception e) {
            System.out.println("Error reading config file: " + e.getMessage());
            if (debug) {
                e.printStackTrace(System.out);
            }
        }

        if (fromFilePath != null) {
            sourceType = "XML";
            xmlPath = fromFilePath;
        }

        // Show the state of source reading when program starts
        System.out.println("========================================================================");
        System.out.println("METADATA SOURCE INITIALIZATION (Version: " + VERSION + ")");
        System.out.println("------------------------------------------------------------------------");
        System.out.println("Source Type: " + sourceType);
        if (sourceType.equals("XML")) {
            System.out.println("XML File Path: " + xmlPath + (fromFilePath != null ? " (Forced via --from-file)" : ""));
        } else if (sourceType.equals("SQLCE")) {
            System.out.println("SQLCE Path: " + sqlCePath);
        } else if (sourceType.equals("MSSQL")) {
            String maskedConnStr = mssqlConnStr.replaceAll("(?i)password=[^;]+", "Password=******");
            System.out.println("MSSQL Connection: " + (maskedConnStr.isEmpty() ? "Default Connection String" : maskedConnStr));
        }
        if (debug) {
            System.out.println("Debug Logging: Enabled");
        }
        if (logFilePath != null) {
            System.out.println("Log File Path: " + logFilePath);
        }
        System.out.println("========================================================================\n");

        // 2. Secure Console Password Prompts for empty values
        Console console = System.console();
        if (password == null || password.trim().isEmpty()) {
            if (console != null) {
                char[] passArray = console.readPassword("Enter password for AS400 user [" + user + "]: ");
                password = new String(passArray);
            } else {
                System.out.println("Warning: Console not available for secure password entry.");
            }
        }
        
        if (testConnectionMode) {
            testConnections(hostIP, user, password, sourceType, xmlPath, sqlCePath, mssqlConnStr, tgHost, tgDb, tgUser, tgPass, debug);
            return;
        }
        
        boolean needsMssql = false;
        List<TableInfo> targetTables = new ArrayList<>();

        String srcConnId = "1";
        // Load tables and mappings from Metadata source
        try {
            if (sourceType.equals("XML")) {
                File xmlFile = new File(xmlPath);
                DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
                DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
                Document doc = dBuilder.parse(xmlFile);
                doc.getDocumentElement().normalize();

                // Auto-detect source connection ID
                NodeList connNodes = doc.getElementsByTagName("DBMMConnections");
                for (int j = 0; j < connNodes.getLength(); j++) {
                    Element connEl = (Element) connNodes.item(j);
                    NodeList isSourceList = connEl.getElementsByTagName("IsSource");
                    if (isSourceList.getLength() > 0 && isSourceList.item(0).getTextContent().trim().equalsIgnoreCase("Y")) {
                        srcConnId = connEl.getElementsByTagName("ConnectionID").item(0).getTextContent().trim();
                        break;
                    }
                }
                if (verbose || debug) {
                    System.out.println("Auto-detected source ConnectionID: " + srcConnId);
                }

                Map<String, String> schemas = new HashMap<>();
                NodeList schemaNodes = doc.getElementsByTagName("DBMMSchemas");
                for (int i = 0; i < schemaNodes.getLength(); i++) {
                    Element el = (Element) schemaNodes.item(i);
                    String sid = el.getElementsByTagName("SchemaID").item(0).getTextContent();
                    String name = el.getElementsByTagName("Name").item(0).getTextContent();
                    schemas.put(sid, name.trim());
                }

                Map<String, String> catalogs = new HashMap<>();
                NodeList catalogNodes = doc.getElementsByTagName("DBMMCatalogs");
                for (int i = 0; i < catalogNodes.getLength(); i++) {
                    Element el = (Element) catalogNodes.item(i);
                    String cid = el.getElementsByTagName("CatalogID").item(0).getTextContent();
                    String name = el.getElementsByTagName("Name").item(0).getTextContent();
                    catalogs.put(cid.trim(), name.trim());
                }

                Map<String, String> fieldNames = new HashMap<>();
                Map<String, String> fieldPkPos = new HashMap<>();
                Map<String, String> fieldTableId = new HashMap<>();
                Map<String, String> fieldTypes = new HashMap<>();
                NodeList fieldNodes = doc.getElementsByTagName("DBMMFields");
                for (int i = 0; i < fieldNodes.getLength(); i++) {
                    if (i % 500 == 0) {
                        printProgress("[Parsing XML] Loading fields: " + i + " / " + fieldNodes.getLength());
                    }
                    Element el = (Element) fieldNodes.item(i);
                    String fid = el.getElementsByTagName("FieldID").item(0).getTextContent().trim();
                    String name = el.getElementsByTagName("Name").item(0).getTextContent().trim();
                    String pkPos = el.getElementsByTagName("PrimaryKeyPos").item(0).getTextContent().trim();
                    String tid = el.getElementsByTagName("TableID").item(0).getTextContent().trim();
                    String typeVal = "";
                    NodeList typeNodes = el.getElementsByTagName("Type");
                    if (typeNodes.getLength() > 0) {
                        typeVal = typeNodes.item(0).getTextContent().trim();
                    }
                    fieldNames.put(fid, name);
                    fieldPkPos.put(fid, pkPos);
                    fieldTableId.put(fid, tid);
                    fieldTypes.put(fid, typeVal);
                }

                Map<String, String> repSrcTables = new HashMap<>();
                Map<String, String> repTrgTables = new HashMap<>();
                NodeList repNodes = doc.getElementsByTagName("DBMMReplications");
                for (int i = 0; i < repNodes.getLength(); i++) {
                    Element el = (Element) repNodes.item(i);
                    String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                    String srcTid = el.getElementsByTagName("SrcTableID").item(0).getTextContent().trim();
                    String trgTid = el.getElementsByTagName("TrgTableID").item(0).getTextContent().trim();
                    repSrcTables.put(rid, srcTid);
                    repTrgTables.put(rid, trgTid);
                }

                Map<String, Long> repTxId = new HashMap<>();
                Map<String, Long> repTxTS = new HashMap<>();
                NodeList statusNodes = doc.getElementsByTagName("DBMMReplStatuses");
                for (int i = 0; i < statusNodes.getLength(); i++) {
                    Element el = (Element) statusNodes.item(i);
                    String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                    long txIdVal = 0;
                    long txTSVal = 0;
                    NodeList txNodes = el.getElementsByTagName("TransactionID");
                    if (txNodes.getLength() > 0) {
                        try {
                            txIdVal = Long.parseLong(txNodes.item(0).getTextContent().trim());
                        } catch (Exception ex) {}
                    }
                    NodeList tsNodes = el.getElementsByTagName("TransactionTS");
                    if (tsNodes.getLength() > 0) {
                        try {
                            txTSVal = Long.parseLong(tsNodes.item(0).getTextContent().trim());
                        } catch (Exception ex) {}
                    }
                    repTxId.put(rid, txIdVal);
                    repTxTS.put(rid, txTSVal);
                }

                Map<String, List<PkMapping>> repToPkMappings = new HashMap<>();
                Map<String, List<ColMapping>> repToColMappings = new HashMap<>();
                NodeList mappingNodes = doc.getElementsByTagName("DBMMFieldMappings");
                for (int i = 0; i < mappingNodes.getLength(); i++) {
                    if (i % 500 == 0) {
                        printProgress("[Parsing XML] Mapping fields: " + i + " / " + mappingNodes.getLength());
                    }
                    Element el = (Element) mappingNodes.item(i);
                    String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                    String trgFid = el.getElementsByTagName("TrgFieldID").item(0).getTextContent().trim();
                    String srcFid = "";
                    NodeList srcFidNodes = el.getElementsByTagName("SrcFieldID");
                    if (srcFidNodes.getLength() > 0) {
                        srcFid = srcFidNodes.item(0).getTextContent().trim();
                    }
                    
                    String trgPkPosStr = fieldPkPos.get(trgFid);
                    int trgPkPosVal = trgPkPosStr != null ? Integer.parseInt(trgPkPosStr) : 0;
                    
                    String srcPkPosStr = srcFid.isEmpty() ? null : fieldPkPos.get(srcFid);
                    int srcPkPosVal = srcPkPosStr != null ? Integer.parseInt(srcPkPosStr) : 0;
                    
                    int pkPosVal = Math.max(trgPkPosVal, srcPkPosVal);
                    
                    NodeList exprNodes = el.getElementsByTagName("SrcExpression");
                    String srcExpr = "";
                    if (exprNodes.getLength() > 0) {
                        srcExpr = exprNodes.item(0).getTextContent().trim();
                    }
                    String srcColName = fieldNames.getOrDefault(srcFid, "");
                    
                    String srcCol = "";
                    if (srcExpr.equals("[!RecordID]")) {
                        srcCol = "RRN";
                    } else if (!srcExpr.isEmpty()) {
                        srcCol = srcExpr.replaceAll("[\\[\\]]", "");
                    } else {
                        srcCol = srcColName;
                    }
                    
                    String trgCol = fieldNames.get(trgFid);
                    
                    // Populate Column Mapping
                    ColMapping colMap = new ColMapping();
                    colMap.trgCol = trgCol;
                    colMap.srcCol = srcCol;
                    colMap.srcType = srcFid.isEmpty() ? "" : fieldTypes.getOrDefault(srcFid, "");
                    repToColMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(colMap);
                    
                    // Populate PK Mapping if it is a PK
                    if (pkPosVal > 0) {
                        PkMapping pkMap = new PkMapping();
                        pkMap.pkPos = pkPosVal;
                        pkMap.trgCol = trgCol;
                        pkMap.srcCol = srcCol;
                        repToPkMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(pkMap);
                    }
                }

                for (int i = 0; i < repNodes.getLength(); i++) {
                    Element el = (Element) repNodes.item(i);
                    String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent().trim();
                    String srcTid = el.getElementsByTagName("SrcTableID").item(0).getTextContent().trim();
                    String trgTid = el.getElementsByTagName("TrgTableID").item(0).getTextContent().trim();
                    
                    NodeList tableNodes = doc.getElementsByTagName("DBMMTables");
                    String trgTableName = "";
                    String trgSchemaName = "";
                    String trgCatalogName = "";
                    for (int j = 0; j < tableNodes.getLength(); j++) {
                        Element tblEl = (Element) tableNodes.item(j);
                        String tid = tblEl.getElementsByTagName("TableID").item(0).getTextContent().trim();
                        if (tid.equals(trgTid)) {
                            trgTableName = tblEl.getElementsByTagName("Name").item(0).getTextContent().trim();
                            String sid = tblEl.getElementsByTagName("SchemaID").item(0).getTextContent().trim();
                            trgSchemaName = schemas.getOrDefault(sid, "dbo");
                            String catId = "";
                            NodeList catIdNodes = tblEl.getElementsByTagName("CatalogID");
                            if (catIdNodes.getLength() > 0) {
                                catId = catIdNodes.item(0).getTextContent().trim();
                            }
                            trgCatalogName = catalogs.getOrDefault(catId, "");
                            break;
                        }
                    }
                    
                    for (int j = 0; j < tableNodes.getLength(); j++) {
                        Element tblEl = (Element) tableNodes.item(j);
                        String tid = tblEl.getElementsByTagName("TableID").item(0).getTextContent().trim();
                        if (tid.equals(srcTid)) {
                            String name = tblEl.getElementsByTagName("Name").item(0).getTextContent().trim();
                            String sid = tblEl.getElementsByTagName("SchemaID").item(0).getTextContent().trim();
                            String cid = tblEl.getElementsByTagName("ConnectionID").item(0).getTextContent().trim();
                            
                            String sysName = name;
                            NodeList sysNameNodes = tblEl.getElementsByTagName("SysName");
                            if (sysNameNodes.getLength() > 0) {
                                sysName = sysNameNodes.item(0).getTextContent().trim();
                            }
                            
                            if (cid.equals(srcConnId)) { 
                                List<PkMapping> pks = repToPkMappings.getOrDefault(rid, new ArrayList<>());
                                boolean isRrn = false;
                                for (PkMapping pm : pks) {
                                    if (pm.srcCol.equals("RRN")) {
                                        isRrn = true;
                                        break;
                                    }
                                }
                                
                                if (rrnOnly && !isRrn) continue; 
                                
                                TableInfo ti = new TableInfo();
                                ti.tableId = tid;
                                ti.tableName = name;
                                ti.schemaName = schemas.getOrDefault(sid, "UNKNOWN");
                                ti.systemName = sysName;
                                ti.usesRrnPk = isRrn;
                                ti.targetTableName = trgTableName;
                                ti.targetSchemaName = trgSchemaName;
                                ti.targetCatalogName = trgCatalogName;
                                ti.pkMappings = pks;
                                ti.colMappings = repToColMappings.getOrDefault(rid, new ArrayList<>());
                                ti.metaTxId = repTxId.getOrDefault(rid, 0L);
                                ti.metaTxTS = repTxTS.getOrDefault(rid, 0L);
                                
                                targetTables.add(ti);
                            }
                        }
                    }
                }
                clearProgress();
            } else if (sourceType.equals("SQLCE") || sourceType.equals("MSSQL")) {
                Map<String, List<PkMapping>> repToPkMappings = new HashMap<>();
                Map<String, List<ColMapping>> repToColMappings = new HashMap<>();
                Map<String, String[]> targetTableDetails = new HashMap<>(); 
                Map<String, Long> replicationTxIds = new HashMap<>();
                Map<String, Long> replicationTxTS = new HashMap<>();
                List<TableInfo> allTablesList = new ArrayList<>();

                if (sourceType.equals("SQLCE")) {
                    System.out.println("Spawning PowerShell to read mappings from SQL Server CE: " + sqlCePath);
                    String escapedSqlCePath = sqlCePath.replace("'", "''");
                    File folder = new File(sqlCePath).getParentFile();
                    File dllFile = new File(folder, "System.Data.SqlServerCe.dll");
                    if (!dllFile.exists()) {
                        dllFile = new File(folder.getParentFile(), "SQLServerCe\\System.Data.SqlServerCe.dll");
                    }
                    String escapedDllPath = dllFile.getAbsolutePath().replace("'", "''");

                    String psCommand = 
                        "[System.Reflection.Assembly]::LoadFrom('" + escapedDllPath + "') | Out-Null; " +
                        "$conn = New-Object System.Data.SqlServerCe.SqlCeConnection('Data Source=" + escapedSqlCePath + "'); " +
                        "$conn.Open(); " +
                        
                        "$cmd_conn = $conn.CreateCommand(); " +
                        "$cmd_conn.CommandText = 'SELECT ConnectionID FROM DBMMConnections WHERE IsSource = ''Y'''; " +
                        "$r_conn = $cmd_conn.ExecuteReader(); " +
                        "$srcConnIdVal = 1; " +
                        "if ($r_conn.Read()) { $srcConnIdVal = $r_conn['ConnectionID']; }; " +
                        "$r_conn.Close(); " +
                        
                        "$cmd = $conn.CreateCommand(); " +
                        "$cmd.CommandText = 'SELECT R.ReplicationID, RS.TransactionID, RS.TransactionTS, T_src.TableID, T_trg.Name AS TrgTableName, S_trg.Name AS TrgSchemaName, F_trg.Name AS TrgColName, F_src.Name AS SrcColName, F_trg.PrimaryKeyPos AS TrgPrimaryKeyPos, F_src.PrimaryKeyPos AS SrcPrimaryKeyPos, CAST(FM.SrcExpression AS nvarchar(255)) AS SrcExpr, F_src.Type AS SrcType FROM DBMMReplications R INNER JOIN DBMMTables T_src ON R.SrcTableID = T_src.TableID INNER JOIN DBMMTables T_trg ON R.TrgTableID = T_trg.TableID INNER JOIN DBMMSchemas S_trg ON T_trg.SchemaID = S_trg.SchemaID INNER JOIN DBMMFieldMappings FM ON R.ReplicationID = FM.ReplicationID LEFT JOIN DBMMFields F_trg ON FM.TrgFieldID = F_trg.FieldID LEFT JOIN DBMMFields F_src ON FM.SrcFieldID = F_src.FieldID LEFT JOIN DBMMReplStatuses RS ON R.ReplicationID = RS.ReplicationID WHERE T_src.ConnectionID = ' + $srcConnIdVal; " +
                        "$reader = $cmd.ExecuteReader(); " +
                        "while ($reader.Read()) { " +
                        "  Write-Host ('COL_MAPPED||' + $reader['ReplicationID'].ToString().Trim() + '||\\' + $reader['TableID'].ToString().Trim() + '||\\' + $reader['TrgTableName'].ToString().Trim() + '||\\' + $reader['TrgSchemaName'].ToString().Trim() + '||\\' + $reader['TrgColName'].ToString().Trim() + '||\\' + $reader['SrcColName'].ToString().Trim() + '||\\' + $reader['TrgPrimaryKeyPos'].ToString().Trim() + '||\\' + $reader['SrcPrimaryKeyPos'].ToString().Trim() + '||\\' + $reader['SrcExpr'].ToString().Trim() + '||\\' + $reader['TransactionID'].ToString().Trim() + '||\\' + $reader['TransactionTS'].ToString().Trim() + '||\\' + $reader['SrcType'].ToString().Trim()) " +
                        "}; " +
                        "$reader.Close(); " +
                        
                        "$cmd2 = $conn.CreateCommand(); " +
                        "$cmd2.CommandText = 'SELECT T.TableID, T.Name AS TableName, T.SysName, S.Name AS SchemaName FROM DBMMTables T INNER JOIN DBMMSchemas S ON T.SchemaID = S.SchemaID WHERE T.ConnectionID = ' + $srcConnIdVal; " +
                        "$reader2 = $cmd2.ExecuteReader(); " +
                        "while ($reader2.Read()) { " +
                        "  Write-Host ('ALL_TABLES||' + $reader2['TableID'].ToString().Trim() + '||' + $reader2['TableName'].ToString().Trim() + '||' + $reader2['SchemaName'].ToString().Trim() + '||' + $reader2['SysName'].ToString().Trim()) " +
                        "}; " +
                        "$reader2.Close(); " +
                        "$conn.Close();";

                    ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-ExecutionPolicy", "Bypass", "-Command", psCommand);
                    pb.redirectErrorStream(true);
                    Process process = pb.start();

                    BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                    String line;
                    
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("||")) {
                            String[] parts = line.split("\\|\\|");
                            if (parts[0].equals("ALL_TABLES") && parts.length >= 5) {
                                TableInfo ti = new TableInfo();
                                ti.tableId = parts[1];
                                ti.tableName = parts[2];
                                ti.schemaName = parts[3];
                                ti.systemName = parts[4];
                                if (ti.systemName == null || ti.systemName.trim().isEmpty()) {
                                    ti.systemName = ti.tableName;
                                }
                                allTablesList.add(ti);
                            } else if (parts[0].equals("COL_MAPPED") && parts.length >= 13) {
                                String rid = parts[1];
                                String tid = parts[2];
                                String trgTable = parts[3];
                                String trgSchema = parts[4];
                                String trgCol = parts[5];
                                String srcColName = parts[6];
                                int trgPkPos = Integer.parseInt(parts[7]);
                                int srcPkPos = Integer.parseInt(parts[8]);
                                int pkPos = Math.max(trgPkPos, srcPkPos);
                                String srcExpr = parts[9];
                                long txId = 0L;
                                try { txId = Long.parseLong(parts[10]); } catch(Exception ex) {}
                                long txTS = 0L;
                                try { txTS = Long.parseLong(parts[11]); } catch(Exception ex) {}
                                String srcType = parts[12];
                                
                                String srcCol = "";
                                if (srcExpr.equals("[!RecordID]")) {
                                    srcCol = "RRN";
                                } else if (!srcExpr.isEmpty()) {
                                    srcCol = srcExpr.replaceAll("[\\[\\]]", "");
                                } else {
                                    srcCol = srcColName;
                                }

                                ColMapping cm = new ColMapping();
                                cm.trgCol = trgCol;
                                cm.srcCol = srcCol;
                                cm.srcType = srcType;
                                repToColMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(cm);

                                if (pkPos > 0) {
                                    PkMapping pm = new PkMapping();
                                    pm.pkPos = pkPos;
                                    pm.trgCol = trgCol;
                                    pm.srcCol = srcCol;
                                    repToPkMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(pm);
                                }
                                
                                targetTableDetails.put(tid, new String[]{trgSchema, trgTable, rid});
                                replicationTxIds.put(rid, txId);
                                replicationTxTS.put(rid, txTS);
                            }
                        }
                    }
                    process.waitFor();
                } else if (sourceType.equals("MSSQL")) {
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
                    Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
                    Connection mssqlConn = DriverManager.getConnection(jdbcUrl);
                    Statement mssqlStmt = mssqlConn.createStatement();

                    // Auto-detect source connection ID
                    try {
                        ResultSet connRs = mssqlStmt.executeQuery("SELECT ConnectionID FROM DBMMConnections WHERE IsSource = 'Y'");
                        if (connRs.next()) {
                            srcConnId = connRs.getString("ConnectionID");
                        }
                        connRs.close();
                    } catch (Exception ex) {
                        if (debug) {
                            System.out.println("[DEBUG] Failed to auto-detect source ConnectionID: " + ex.getMessage());
                        }
                    }
                    if (verbose || debug) {
                        System.out.println("Auto-detected source ConnectionID: " + srcConnId);
                    }
                    
                    Map<String, TableInfo> repTableInfos = new HashMap<>();
                    
                    String mappingQuery = "SELECT R.ReplicationID, RS.TransactionID, RS.TransactionTS, T_src.TableID, T_src.Name AS SrcTableName, T_src.SysName AS SrcSysName, S_src.Name AS SrcSchemaName, T_trg.Name AS TrgTableName, S_trg.Name AS TrgSchemaName, C_trg.Name AS TrgCatalogName, F_trg.Name AS TrgColName, F_src.Name AS SrcColName, F_trg.PrimaryKeyPos AS TrgPrimaryKeyPos, F_src.PrimaryKeyPos AS SrcPrimaryKeyPos, CAST(FM.SrcExpression AS nvarchar(255)) AS SrcExpr, F_src.Type AS SrcType " +
                                          "FROM DBMMReplications R " +
                                          "INNER JOIN DBMMTables T_src ON R.SrcTableID = T_src.TableID " +
                                          "INNER JOIN DBMMSchemas S_src ON T_src.SchemaID = S_src.SchemaID " +
                                          "INNER JOIN DBMMTables T_trg ON R.TrgTableID = T_trg.TableID " +
                                          "INNER JOIN DBMMSchemas S_trg ON T_trg.SchemaID = S_trg.SchemaID " +
                                          "LEFT JOIN DBMMCatalogs C_trg ON T_trg.CatalogID = C_trg.CatalogID " +
                                          "INNER JOIN DBMMFieldMappings FM ON R.ReplicationID = FM.ReplicationID " +
                                          "LEFT JOIN DBMMFields F_trg ON FM.TrgFieldID = F_trg.FieldID " +
                                          "LEFT JOIN DBMMFields F_src ON FM.SrcFieldID = F_src.FieldID " +
                                          "LEFT JOIN DBMMReplStatuses RS ON R.ReplicationID = RS.ReplicationID " +
                                          "WHERE T_src.ConnectionID = " + srcConnId;
                    
                    ResultSet mssqlRs = mssqlStmt.executeQuery(mappingQuery);
                    while (mssqlRs.next()) {
                        String rid = getSafeString(mssqlRs, "ReplicationID");
                        String tid = getSafeString(mssqlRs, "TableID");
                        String srcTableName = getSafeString(mssqlRs, "SrcTableName");
                        String srcSysName = getSafeString(mssqlRs, "SrcSysName");
                        String srcSchemaName = getSafeString(mssqlRs, "SrcSchemaName");
                        String trgTable = getSafeString(mssqlRs, "TrgTableName");
                        String trgSchema = getSafeString(mssqlRs, "TrgSchemaName");
                        String trgCatalog = getSafeString(mssqlRs, "TrgCatalogName");
                        String trgCol = getSafeString(mssqlRs, "TrgColName");
                        String srcColName = getSafeString(mssqlRs, "SrcColName");
                        int trgPkPos = mssqlRs.getInt("TrgPrimaryKeyPos");
                        int srcPkPos = mssqlRs.getInt("SrcPrimaryKeyPos");
                        int pkPos = Math.max(trgPkPos, srcPkPos);
                        String srcExpr = getSafeString(mssqlRs, "SrcExpr");
                        long txId = mssqlRs.getLong("TransactionID");
                        long txTS = mssqlRs.getLong("TransactionTS");
                        String srcType = getSafeString(mssqlRs, "SrcType");
                        
                        String srcCol = "";
                        if (srcExpr.equals("[!RecordID]")) {
                            srcCol = "RRN";
                        } else if (!srcExpr.isEmpty()) {
                            srcCol = srcExpr.replaceAll("[\\[\\]]", "");
                        } else {
                            srcCol = srcColName;
                        }
                        
                        ColMapping cm = new ColMapping();
                        cm.trgCol = trgCol;
                        cm.srcCol = srcCol;
                        cm.srcType = srcType;
                        repToColMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(cm);

                        if (pkPos > 0) {
                            PkMapping pm = new PkMapping();
                            pm.pkPos = pkPos;
                            pm.trgCol = trgCol;
                            pm.srcCol = srcCol;
                            repToPkMappings.computeIfAbsent(rid, k -> new ArrayList<>()).add(pm);
                        }
                        
                        if (!repTableInfos.containsKey(rid)) {
                            TableInfo ti = new TableInfo();
                            ti.tableId = tid;
                            ti.tableName = srcTableName;
                            ti.schemaName = srcSchemaName;
                            ti.systemName = srcSysName.isEmpty() ? srcTableName : srcSysName;
                            ti.targetSchemaName = trgSchema;
                            ti.targetTableName = trgTable;
                            ti.targetCatalogName = trgCatalog;
                            ti.metaTxId = txId;
                            ti.metaTxTS = txTS;
                            repTableInfos.put(rid, ti);
                        }
                    }
                    mssqlRs.close();
                    mssqlStmt.close();
                    mssqlConn.close();

                    for (Map.Entry<String, TableInfo> entry : repTableInfos.entrySet()) {
                        String rid = entry.getKey();
                        TableInfo ti = entry.getValue();
                        
                        List<PkMapping> pks = repToPkMappings.getOrDefault(rid, new ArrayList<>());
                        boolean isRrn = false;
                        for (PkMapping pm : pks) {
                            if (pm.srcCol.equals("RRN")) {
                                isRrn = true;
                                break;
                            }
                        }
                        
                        if (rrnOnly && !isRrn) continue;
                        
                        ti.usesRrnPk = isRrn;
                        ti.pkMappings = pks;
                        ti.colMappings = repToColMappings.getOrDefault(rid, new ArrayList<>());
                        
                        targetTables.add(ti);
                    }
                }
            }
        } catch (Exception e) {
            System.out.println("Failed to read metadata schema: " + e.getMessage());
            if (debug) {
                e.printStackTrace(System.out);
            }
            return;
        }

        // Apply table filter if specified
        if (filterTable != null && !filterTable.isEmpty()) {
            List<TableInfo> filtered = new ArrayList<>();
            for (TableInfo ti : targetTables) {
                if (ti.tableName.equalsIgnoreCase(filterTable) || (ti.schemaName + "." + ti.tableName).equalsIgnoreCase(filterTable)) {
                    filtered.add(ti);
                }
            }
            targetTables = filtered;
            if (targetTables.isEmpty()) {
                System.out.println("Error: Specified table '" + filterTable + "' not found in metadata configuration.");
                return;
            }
        }

        if (targetTables.isEmpty()) {
            System.out.println("No source tables found in metadata connection.");
            return;
        }

        if (!metaSourceMode) {
            for (TableInfo ti : targetTables) {
                if (!ti.pkMappings.isEmpty()) {
                    needsMssql = true;
                    break;
                }
            }
        }

        // 3. Prompt for Target SQL Server Password if needed and empty
        if (needsMssql && (tgPass == null || tgPass.trim().isEmpty())) {
            if (console != null) {
                char[] passArray = console.readPassword("Enter password for Target MSSQL user [" + tgUser + "]: ");
                tgPass = new String(passArray);
            }
        }

        final String finalHost = hostIP;
        final String finalUser = user;
        final String finalPass = password;
        
        final String finalMssqlConnStr = "jdbc:sqlserver://" + tgHost + ";databaseName=" + tgDb + ";user=" + tgUser + ";password=" + tgPass + ";encrypt=false;trustServerCertificate=true;";
        final boolean finalMssqlNeeded = needsMssql;
        
        final String finalSampleFirstStr = sampleFirst;
        final String finalSampleLastStr = sampleLast;
        final String finalSampleRandomStr = sampleRandom;
        final String finalSampleFilePath = sampleFilePath;
        final int finalSplitThreads = splitThreads;
        
        final boolean finalShowCount = showCount;
        final boolean finalShowPks = showPks;
        final boolean finalShowPksFull = showPksFull;
        final boolean finalRrnMode = rrnMode;
        final boolean finalSeqMode = seqMode;
        final boolean finalVerbose = verbose;
        final boolean finalMetaSourceMode = metaSourceMode;
        final boolean finalDebug = debug;

        // 4. Query Attached Journal Sequence
        if (!finalMetaSourceMode && !finalShowPks && !finalShowCount && !finalRrnMode) {
            Connection as400Conn = null;
            try {
                System.out.println("Connecting to AS400 (" + hostIP + ") via JDBC...");
                Class.forName("com.ibm.as400.access.AS400JDBCDriver");
                as400Conn = DriverManager.getConnection("jdbc:as400://" + hostIP + ";prompt=false", user, password);

                // Query AS400 timezone offset and calculate net shift
                try (Statement tzStmt = as400Conn.createStatement();
                     ResultSet tzRs = tzStmt.executeQuery("SELECT CURRENT TIMEZONE FROM SYSIBM.SYSDUMMY1")) {
                    if (tzRs.next()) {
                        int as400TzValue = tzRs.getInt(1); // e.g. 70000
                        int as400OffsetHours = as400TzValue / 10000;
                        int runnerOffsetHours = java.time.OffsetDateTime.now().getOffset().getTotalSeconds() / 3600;
                        netTimezoneShiftHours = runnerOffsetHours - as400OffsetHours;
                        if (finalDebug) {
                            System.out.println("[DEBUG] AS400 TZ: " + as400TzValue + " (" + as400OffsetHours + "h), Runner Offset: " + runnerOffsetHours + "h -> Net Shift: " + netTimezoneShiftHours + "h");
                        }
                    }
                } catch (Exception ex) {
                    if (finalDebug) {
                        System.out.println("[DEBUG] Failed to query AS400 timezone: " + ex.getMessage());
                    }
                }

                System.out.println("\n1. QUERYING ATTACHED JOURNAL RECEIVER & SEQUENCE ON AS400... (For Sequence Check)");
                String jrnQuery = "SELECT JOURNAL_LIBRARY, JOURNAL_NAME, JOURNAL_RECEIVER_NAME, LAST_SEQUENCE_NUMBER FROM QSYS2.JOURNAL_RECEIVER_INFO WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = 'TBLIBTST' AND JOURNAL_NAME = 'QSQJRN'";
                if (finalDebug) {
                    System.out.println("[DEBUG] Executing Journal Query: " + jrnQuery);
                }
                Statement jrnStmt = as400Conn.createStatement();
                ResultSet jrnRs = jrnStmt.executeQuery(jrnQuery);
                if (jrnRs.next()) {
                    journalLib = getSafeString(jrnRs, "JOURNAL_LIBRARY");
                    journalName = getSafeString(jrnRs, "JOURNAL_NAME");
                    attachedReceiver = getSafeString(jrnRs, "JOURNAL_RECEIVER_NAME");
                    currentJournalSeq = jrnRs.getLong("LAST_SEQUENCE_NUMBER");
                    
                    System.out.println("   Journal: " + journalLib + "/" + journalName);
                    System.out.println("   Attached Receiver: " + attachedReceiver);
                    System.out.println("   Current Sequence Number: " + currentJournalSeq);
                }
                jrnRs.close();
                jrnStmt.close();
            } catch (Exception e) {
                System.out.println("Failed to connect to AS400 or query journal: " + e.getMessage());
                if (finalDebug) {
                    e.printStackTrace(System.out);
                }
                return;
            } finally {
                try { if (as400Conn != null) as400Conn.close(); } catch(Exception e) {}
            }
        } else {
            System.out.println("Skip querying attached journal receiver.");
        }

        // If --show-pks-full is enabled, print detailed output and skip checking
        if (finalShowPks && finalShowPksFull) {
            System.out.println("\n==================================================================================================================");
            System.out.println("FULL PRIMARY KEY MAPPING DETAILS");
            System.out.println("==================================================================================================================");
            for (TableInfo ti : targetTables) {
                System.out.println("Table: " + ti.schemaName + "." + ti.tableName + " -> Target: " + ti.targetSchemaName + "." + ti.targetTableName);
                if (ti.pkMappings.isEmpty()) {
                    System.out.println("  - No mapped Primary Keys found.");
                } else {
                    for (PkMapping pm : ti.pkMappings) {
                        System.out.printf("  - Pos %d: Source [%s] mapped to Target [%s]\n", pm.pkPos, pm.srcCol, pm.trgCol);
                    }
                }
                System.out.println();
            }
            System.out.println("------------------------------------------------------------------------------------------------------------------");
            return;
        }

        final List<TableInfo> finalTables = targetTables;
        // 5. Calculate estimated row comparisons for sampling modes
        int totalEstimatedRows = 0;
        for (TableInfo ti : finalTables) {
            int resolved = 5; // default
            if (finalSampleFirstStr != null) {
                resolved = resolveSampleSize(finalSampleFirstStr, ti.srcRowCount, (int) ti.srcMaxRrn);
            } else if (finalSampleLastStr != null) {
                resolved = resolveSampleSize(finalSampleLastStr, ti.srcRowCount, (int) ti.srcMaxRrn);
            } else if (finalSampleRandomStr != null) {
                resolved = resolveSampleSize(finalSampleRandomStr, ti.srcRowCount, (int) ti.srcMaxRrn);
            }
            totalEstimatedRows += resolved;
        }

        // Show prompt if total rows to compare exceeds 1000 in sampling modes
        if (totalEstimatedRows > 1000 && !finalMetaSourceMode && !finalShowPks && !finalRrnMode && !finalSeqMode && !finalShowCount) {
            System.out.printf("\n[WARNING] This run will verify an estimated %d row comparisons across %d tables.\n", totalEstimatedRows, finalTables.size());
            System.out.print("This operation might take a significant amount of time. Confirm to proceed? (y/N): ");
            try {
                java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
                String line = reader.readLine();
                if (line == null || (!line.trim().equalsIgnoreCase("y") && !line.trim().equalsIgnoreCase("yes"))) {
                    System.out.println("Execution cancelled by user.");
                    return;
                }
            } catch (Exception e) {
                System.out.println("\nNon-interactive environment detected. Proceeding automatically...");
            }
        }

        System.out.println("\n2. EXAMINING TABLES...");
        
        long startTime = System.currentTimeMillis();
        java.util.concurrent.atomic.AtomicInteger completedCount = new java.util.concurrent.atomic.AtomicInteger(0);

        String tableDivider;
        // Print redesigned column headers
        if (finalMetaSourceMode) {
            tableDivider = "--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-12s | %-10s | %-28s | %-28s | %-15s\n", "Source Table (Tgt Path)", "Meta Col Cnt", "DB Col Cnt", "Meta PKs", "DB PKs", "Schema Status");
            System.out.println(tableDivider);
        } else if (finalShowPks) {
            tableDivider = "-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-20s | %-20s | %-20s | %-20s | %-20s\n", "Source Table (Tgt Path)", "Source DB PK", "Meta Src PK", "Meta Tgt PK", "Target DB PK", "PK Match Status");
            System.out.println(tableDivider);
        } else if (finalShowCount) {
            tableDivider = "------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-12s | %-12s | %-15s | %-15s | %-12s | %-15s\n", "Source Table (Tgt Path)", "Src Max RRN", "Tgt Max RRN", "Src Row Count", "Tgt Row Count", "Diff Count", "Sync Status");
            System.out.println(tableDivider);
        } else if (finalRrnMode) {
            tableDivider = "--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-12s | %-12s | %-12s | %-12s | %-10s | %-15s | %-15s\n", "Source Table (Tgt Path)", "Src Max RRN", "Tgt Max RRN", "Active Rows", "Deleted Rows", "REUSEDLT", "Tgt PK Col", "Sync Status");
            System.out.println(tableDivider);
        } else if (finalSeqMode) {
            tableDivider = "------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-15s | %-15s | %-19s | %-15s | %-20s | %-15s\n", "Source Table (Tgt Path)", "Current Seq", "Meta Checkpoint", "Checkpoint Time", "Last Record Seq", "Journal (Receiver)", "Sync Status");
            System.out.println(tableDivider);
        } else {
            tableDivider = "------------------------------------------------------------------------------------------------------------------------------------------------";
            System.out.println(tableDivider);
            System.out.printf("%-60s | %-15s | %-12s | %-12s | %-15s | %-12s\n", "Source Table (Tgt Path)", "Sample Type", "Mapped Cols", "Checked Rows", "Mismatched Rows", "Sync Status");
            System.out.println(tableDivider);
        }

        ExecutorService executor = Executors.newFixedThreadPool(10); 

        for (TableInfo ti : finalTables) {
            executor.submit(() -> {
                Connection myAs400 = null;
                Connection myMssql = null;
                String queryTablePath = "";
                if (ti.targetCatalogName != null && !ti.targetCatalogName.isEmpty()) {
                    queryTablePath = "[" + ti.targetCatalogName + "].[" + ti.targetSchemaName + "].[" + ti.targetTableName + "]";
                } else {
                    queryTablePath = "[" + ti.targetSchemaName + "].[" + ti.targetTableName + "]";
                }
                try {
                    myAs400 = DriverManager.getConnection("jdbc:as400://" + finalHost + ";prompt=false", finalUser, finalPass);
                    
                    if (finalMetaSourceMode) {
                        // 1. Query physical columns from AS400 QSYS2.SYSCOLUMNS
                        Map<String, String> dbCols = new HashMap<>();
                        try {
                            PreparedStatement colStmt = myAs400.prepareStatement(
                                "SELECT COLUMN_NAME, DATA_TYPE FROM QSYS2.SYSCOLUMNS " +
                                "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?"
                            );
                            colStmt.setString(1, ti.schemaName);
                            colStmt.setString(2, ti.tableName);
                            ResultSet colRs = colStmt.executeQuery();
                            while (colRs.next()) {
                                String cName = getSafeString(colRs, 1).toUpperCase();
                                String dType = getSafeString(colRs, 2).toUpperCase();
                                dbCols.put(cName, dType);
                            }
                            colRs.close();
                            colStmt.close();
                        } catch (Exception ex) {
                            ti.sampleStatus = "ERROR DB";
                            return;
                        }

                        // 2. Query actual physical PKs from AS400 QSYS2.SYSKEYCST
                        Set<String> actualSrcPks = new LinkedHashSet<>();
                        try {
                            PreparedStatement srcPkStmt = myAs400.prepareStatement(
                                "SELECT COLUMN_NAME FROM QSYS2.SYSKEYCST " +
                                "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
                                "ORDER BY ORDINAL_POSITION"
                            );
                            srcPkStmt.setString(1, ti.schemaName);
                            srcPkStmt.setString(2, ti.tableName);
                            ResultSet srcPkRs = srcPkStmt.executeQuery();
                            while (srcPkRs.next()) {
                                String colName = getSafeString(srcPkRs, 1);
                                if (!colName.isEmpty()) {
                                    actualSrcPks.add(colName.toUpperCase());
                                }
                            }
                            srcPkRs.close();
                            srcPkStmt.close();
                        } catch (Exception pkEx) {}

                        // 3. Resolve metadata lists
                        List<String> metaSrcPks = new ArrayList<>();
                        for (PkMapping pm : ti.pkMappings) {
                            if (!pm.srcCol.isEmpty()) metaSrcPks.add(pm.srcCol.toUpperCase());
                        }

                        // 4. Perform comparison
                        int mismatchedTypes = 0;
                        int missingInDb = 0;
                        
                        StringBuilder verboseDetails = new StringBuilder();
                        if (finalVerbose) {
                            verboseDetails.append("\n  Detailed Column Metadata for ").append(ti.schemaName).append(".").append(ti.tableName).append(":\n");
                            verboseDetails.append(String.format("  %-25s | %-18s | %-18s | %-8s | %-8s | %-15s\n", 
                                "Column Name", "Meta Type", "DB Type", "PK(Meta)", "PK(DB)", "Match Status"));
                            verboseDetails.append("  ------------------------------------------------------------------------------------------------------\n");
                        }

                        Set<String> checkedDbCols = new LinkedHashSet<>();

                        for (ColMapping cm : ti.colMappings) {
                            if (cm.srcCol.equals("RRN") || cm.srcCol.isEmpty()) continue;
                            String colName = cm.srcCol.toUpperCase();
                            String metaType = cm.srcType;
                            String dbType = dbCols.get(colName);

                            boolean isPkMeta = metaSrcPks.contains(colName);
                            boolean isPkDb = actualSrcPks.contains(colName);

                            String status = "MATCH";
                            if (dbType == null) {
                                status = "MISSING IN DB";
                                missingInDb++;
                            } else {
                                checkedDbCols.add(colName);
                                if (!isTypeCompatible(metaType, dbType)) {
                                    status = "TYPE MISMATCH";
                                    mismatchedTypes++;
                                } else if (isPkMeta != isPkDb) {
                                    status = "PK MISMATCH";
                                }
                            }

                            if (finalVerbose) {
                                verboseDetails.append(String.format("  %-25s | %-18s | %-18s | %-8s | %-8s | %-15s\n",
                                    colName, metaType.isEmpty() ? "N/A" : metaType, dbType == null ? "N/A" : dbType, 
                                    isPkMeta ? "YES" : "NO", isPkDb ? "YES" : "NO", status));
                            }
                        }

                        // Add remaining DB columns that are not in metadata
                        for (Map.Entry<String, String> entry : dbCols.entrySet()) {
                            String colName = entry.getKey();
                            if (!checkedDbCols.contains(colName)) {
                                boolean isPkDb = actualSrcPks.contains(colName);
                                if (finalVerbose) {
                                    verboseDetails.append(String.format("  %-25s | %-18s | %-18s | %-8s | %-8s | %-15s\n",
                                        colName, "N/A", entry.getValue(), "NO", isPkDb ? "YES" : "NO", "NOT IN METADATA"));
                                }
                            }
                        }

                        if (finalVerbose) {
                            verboseDetails.append("  ------------------------------------------------------------------------------------------------------\n");
                            synchronized (System.out) {
                                System.out.print(verboseDetails.toString());
                            }
                        }

                        // Check PK list matches
                        boolean pkListsMatch = true;
                        if (metaSrcPks.size() != actualSrcPks.size()) {
                            pkListsMatch = false;
                        } else {
                            for (String pk : metaSrcPks) {
                                if (!actualSrcPks.contains(pk)) pkListsMatch = false;
                            }
                        }

                        String pkStatus = "MATCH";
                        if (!pkListsMatch) {
                            if (ti.usesRrnPk || metaSrcPks.contains("RRN")) {
                                pkStatus = "VIRTUAL PK (RRN)";
                            } else if (actualSrcPks.isEmpty() && !metaSrcPks.isEmpty()) {
                                pkStatus = "VIRTUAL PK";
                            } else {
                                pkStatus = "PK MISMATCH";
                            }
                        }

                        ti.mappedColsCount = ti.colMappings.size();
                        ti.checkedRowsCount = dbCols.size();
                        ti.mismatchedRowsCount = mismatchedTypes;

                        if (missingInDb > 0) {
                            ti.sampleStatus = "MISSING COLS (" + missingInDb + ")";
                        } else if (mismatchedTypes > 0) {
                            ti.sampleStatus = "TYPE MISMATCH (" + mismatchedTypes + ")";
                        } else if (!pkStatus.equals("MATCH")) {
                            ti.sampleStatus = pkStatus;
                        } else if (ti.mappedColsCount != ti.checkedRowsCount) {
                            ti.sampleStatus = "COL COUNT DIFF";
                        } else {
                            ti.sampleStatus = "MATCH";
                        }
                        
                        ti.srcDbPks = String.join(",", actualSrcPks);
                        ti.tgtDbPks = String.join(",", metaSrcPks);
                    } else {
                        // A. Check REUSEDLT using standard system catalog QSYS2.SYSFILES
                        try {
                            PreparedStatement reuseStmt = myAs400.prepareStatement(
                                "SELECT REUSE_DELETED_RECORDS FROM QSYS2.SYSFILES " +
                                "WHERE SYSTEM_TABLE_SCHEMA = ? AND SYSTEM_TABLE_NAME = ?"
                            );
                            reuseStmt.setString(1, ti.schemaName);
                            reuseStmt.setString(2, ti.systemName);
                            if (finalDebug) {
                                System.out.println("[DEBUG] Querying REUSEDLT from QSYS2.SYSFILES for " + ti.schemaName + "." + ti.systemName);
                            }
                            ResultSet reuseRs = reuseStmt.executeQuery();
                            if (reuseRs.next()) {
                                String rVal = getSafeString(reuseRs, 1).trim().toUpperCase();
                                ti.reuseDltStr = ("YES".equals(rVal) || "Y".equals(rVal)) ? "YES" : "NO";
                            } else {
                                ti.reuseDltStr = "NO";
                            }
                            reuseRs.close();
                            reuseStmt.close();
                        } catch (Exception ex) {
                            ti.reuseDltStr = "ERROR";
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception checking REUSEDLT for " + ti.schemaName + "." + ti.tableName);
                                ex.printStackTrace(System.out);
                            }
                        }

                    // B. Query Max RRN & Row Count
                    try {
                        Statement srcStmt = myAs400.createStatement();
                        String rrnSql = "SELECT MAX(RRN(A)) FROM " + ti.schemaName + "." + ti.tableName + " A";
                        if (finalDebug) {
                            System.out.println("[DEBUG] Querying Max RRN for " + ti.schemaName + "." + ti.tableName + ": " + rrnSql);
                        }
                        ResultSet srcRs = srcStmt.executeQuery(rrnSql);
                        if (srcRs.next()) {
                            ti.srcMaxRrn = srcRs.getLong(1);
                        }
                        srcRs.close();
                        
                        if (finalShowCount || !finalShowPks) {
                            String countSql = "SELECT COUNT(*) FROM " + ti.schemaName + "." + ti.tableName;
                            if (finalDebug) {
                                System.out.println("[DEBUG] Querying Row Count for " + ti.schemaName + "." + ti.tableName + ": " + countSql);
                            }
                            ResultSet cntRs = srcStmt.executeQuery(countSql);
                            if (cntRs.next()) {
                                ti.srcRowCount = cntRs.getLong(1);
                            }
                            cntRs.close();
                        }
                        srcStmt.close();
                    } catch (Exception ex) {
                        if (finalDebug) {
                            System.out.println("[DEBUG] Exception querying Max RRN / count for " + ti.schemaName + "." + ti.tableName);
                            ex.printStackTrace(System.out);
                        }
                    }

                    // C. Query RRN Details from SYSPARTITIONSTAT
                    if (finalRrnMode) {
                        try {
                            PreparedStatement statStmt = myAs400.prepareStatement(
                                "SELECT NUMBER_ROWS, NUMBER_DELETED_ROWS FROM QSYS2.SYSPARTITIONSTAT " +
                                "WHERE TABLE_SCHEMA = ? AND (TABLE_NAME = ? OR SYSTEM_TABLE_NAME = ?)"
                            );
                            statStmt.setString(1, ti.schemaName.toUpperCase());
                            statStmt.setString(2, ti.tableName.toUpperCase());
                            statStmt.setString(3, ti.systemName.toUpperCase());
                            ResultSet statRs = statStmt.executeQuery();
                            if (statRs.next()) {
                                ti.srcActiveRows = statRs.getLong("NUMBER_ROWS");
                                ti.srcDeletedRows = statRs.getLong("NUMBER_DELETED_ROWS");
                            }
                            statRs.close();
                            statStmt.close();
                        } catch (Exception ex) {
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception querying SYSPARTITIONSTAT for " + ti.schemaName + "." + ti.tableName + ": " + ex.getMessage());
                            }
                        }
                    }

                    // E. Query Last Record Sequence from Journal
                    if (finalSeqMode) {
                        try {
                            // Query specific table journal info
                            String jrnFindSql = "SELECT JOURNAL_LIBRARY, JOURNAL_NAME FROM QSYS2.JOURNALED_OBJECTS " +
                                                 "WHERE OBJECT_LIBRARY = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = '*FILE'";
                            PreparedStatement jrnFindStmt = myAs400.prepareStatement(jrnFindSql);
                            jrnFindStmt.setString(1, ti.schemaName.toUpperCase());
                            jrnFindStmt.setString(2, ti.systemName.toUpperCase());
                            ResultSet jrnFindRs = jrnFindStmt.executeQuery();
                            if (jrnFindRs.next()) {
                                ti.tableJournalLib = getSafeString(jrnFindRs, "JOURNAL_LIBRARY");
                                ti.tableJournalName = getSafeString(jrnFindRs, "JOURNAL_NAME");
                            }
                            jrnFindRs.close();
                            jrnFindStmt.close();

                            // Query table's attached receiver and current sequence number
                            String jrnRecSql = "SELECT JOURNAL_RECEIVER_NAME, LAST_SEQUENCE_NUMBER FROM QSYS2.JOURNAL_RECEIVER_INFO " +
                                               "WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = ? AND JOURNAL_NAME = ?";
                            PreparedStatement jrnRecStmt = myAs400.prepareStatement(jrnRecSql);
                            jrnRecStmt.setString(1, ti.tableJournalLib);
                            jrnRecStmt.setString(2, ti.tableJournalName);
                            ResultSet jrnRecRs = jrnRecStmt.executeQuery();
                            if (jrnRecRs.next()) {
                                ti.tableJournalReceiver = getSafeString(jrnRecRs, "JOURNAL_RECEIVER_NAME");
                                ti.tableJournalSeq = jrnRecRs.getLong("LAST_SEQUENCE_NUMBER");
                            }
                            jrnRecRs.close();
                            jrnRecStmt.close();
                        } catch (Exception ex) {
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception querying table-specific journal details for " + ti.schemaName + "." + ti.tableName + ": " + ex.getMessage());
                            }
                        }

                        try {
                            String jrnLookup = "SELECT MAX(SEQUENCE_NUMBER) FROM TABLE(QSYS2.DISPLAY_JOURNAL(" +
                                               "JOURNAL_LIBRARY => '" + ti.tableJournalLib + "', " +
                                               "JOURNAL_NAME => '" + ti.tableJournalName + "', " +
                                               "OBJECT_LIBRARY => '" + ti.schemaName + "', " +
                                               "OBJECT_NAME => '" + ti.systemName + "', " +
                                               "OBJECT_OBJTYPE => '*FILE', " +
                                               "OBJECT_MEMBER => '*FIRST'" +
                                               ")) AS X";
                            if (finalDebug) {
                                System.out.println("[DEBUG] Querying last record sequence from journal for " + ti.schemaName + "." + ti.systemName + ": " + jrnLookup);
                            }
                            Statement jrnStmt = myAs400.createStatement();
                            ResultSet jrnRs = jrnStmt.executeQuery(jrnLookup);
                            if (jrnRs.next()) {
                                ti.lastRecordSeq = jrnRs.getLong(1);
                            }
                            jrnRs.close();
                            jrnStmt.close();
                        } catch (Exception ex) {
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception querying last sequence number for " + ti.schemaName + "." + ti.tableName);
                                ex.printStackTrace(System.out);
                            }
                        }
                    }

                    // D. MSSQL Target Verification
                    if (finalMssqlNeeded && !finalSeqMode) {
                        try {
                            myMssql = DriverManager.getConnection(finalMssqlConnStr);
                            String dbCatalog = "UNKNOWN";
                            try { dbCatalog = myMssql.getCatalog(); } catch (Exception e) {}
                            if (ti.targetCatalogName != null && !ti.targetCatalogName.isEmpty()) {
                                queryTablePath = "[" + ti.targetCatalogName + "].[" + ti.targetSchemaName + "].[" + ti.targetTableName + "]";
                            } else {
                                queryTablePath = "[" + ti.targetSchemaName + "].[" + ti.targetTableName + "]";
                            }
                            List<String> actualTargetCols = new ArrayList<>();
                            
                            try {
                                String schemaTablePrefix = "";
                                if (ti.targetCatalogName != null && !ti.targetCatalogName.isEmpty()) {
                                    schemaTablePrefix = "[" + ti.targetCatalogName + "].";
                                }
                                String colInspectSql = "SELECT COLUMN_NAME FROM " + schemaTablePrefix + "INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = '" + ti.targetTableName + "' AND TABLE_SCHEMA = '" + ti.targetSchemaName + "'";
                                if (finalDebug) {
                                    System.out.println("[DEBUG] Database: " + dbCatalog + " | Inspecting MSSQL Columns for " + queryTablePath + ": " + colInspectSql);
                                }
                                Statement inspectStmt = myMssql.createStatement();
                                ResultSet inspectRs = inspectStmt.executeQuery(colInspectSql);
                                while (inspectRs.next()) {
                                    actualTargetCols.add(inspectRs.getString(1));
                                }
                                inspectRs.close();
                                inspectStmt.close();
                            } catch (Exception inspectEx) {
                                System.out.println("[ERROR] Exception inspecting target columns for " + ti.schemaName + "." + ti.tableName + " in database " + dbCatalog + ": " + inspectEx.getMessage());
                                if (finalDebug) {
                                    inspectEx.printStackTrace(System.out);
                                }
                            }

                            // Query Target Count
                            if ((finalShowCount || !finalShowPks) && !actualTargetCols.isEmpty()) {
                                try {
                                    String countSql = "SELECT COUNT(*) FROM " + queryTablePath;
                                    if (finalDebug) {
                                        System.out.println("[DEBUG] Querying Target MSSQL Count for " + queryTablePath + ": " + countSql);
                                    }
                                    Statement cntStmt = myMssql.createStatement();
                                    ResultSet cntRs = cntStmt.executeQuery(countSql);
                                    if (cntRs.next()) {
                                        ti.tgtRowCount = cntRs.getLong(1);
                                    }
                                    cntRs.close();
                                    cntStmt.close();
                                } catch (Exception ex) {
                                    if (finalDebug) {
                                        System.out.println("[DEBUG] Exception querying target row count for " + ti.schemaName + "." + ti.tableName);
                                        ex.printStackTrace(System.out);
                                    }
                                }
                            }

                            // Try to get Max RRN on target using resolved column name
                            if (!actualTargetCols.isEmpty()) {
                                String resolvedTargetRrnCol = "";
                                if (ti.usesRrnPk) {
                                    for (PkMapping pm : ti.pkMappings) {
                                        if (pm.srcCol.equals("RRN")) {
                                            resolvedTargetRrnCol = pm.trgCol;
                                            break;
                                        }
                                    }
                                }
                                
                                if (resolvedTargetRrnCol.isEmpty()) {
                                    for (String c : actualTargetCols) {
                                        if (c.equalsIgnoreCase("RRN") || c.equalsIgnoreCase("_RRN")) {
                                            resolvedTargetRrnCol = c;
                                            break;
                                        }
                                    }
                                }
                                
                                if (!resolvedTargetRrnCol.isEmpty()) {
                                    try {
                                        String rrnSql = "SELECT MAX(" + resolvedTargetRrnCol + ") FROM " + queryTablePath;
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Querying Target MSSQL Max RRN for " + queryTablePath + ": " + rrnSql);
                                        }
                                        Statement tgtStmt = myMssql.createStatement();
                                        ResultSet tgtRs = tgtStmt.executeQuery(rrnSql);
                                        if (tgtRs.next()) {
                                            ti.tgtMaxRrn = tgtRs.getLong(1);
                                        }
                                        tgtRs.close();
                                        tgtStmt.close();
                                    } catch (Exception ex) {
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Exception querying target max RRN for " + ti.schemaName + "." + ti.tableName);
                                            ex.printStackTrace(System.out);
                                        }
                                    }
                                }
                            }
                        } catch (Exception ex) {
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception in MSSQL target setup: " + ex.getMessage());
                            }
                        }
                    }

                    try {
                        // Audit PK matching instead of executing row data match
                            if (finalShowPks) {
                                ti.sampleStatus = "MATCH";
                                List<String> actualSrcPks = new ArrayList<>();
                                List<String> actualTgtPks = new ArrayList<>();
                                
                                try {
                                    // 1. Get actual physical PKs from AS400
                                    try {
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Querying AS400 physical PKs for " + ti.schemaName + "." + ti.tableName + " using: SELECT COLUMN_NAME FROM QSYS2.SYSKEYCST WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION");
                                        }
                                        PreparedStatement srcPkStmt = myAs400.prepareStatement(
                                            "SELECT COLUMN_NAME FROM QSYS2.SYSKEYCST " +
                                            "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
                                            "ORDER BY ORDINAL_POSITION"
                                        );
                                        srcPkStmt.setString(1, ti.schemaName);
                                        srcPkStmt.setString(2, ti.tableName);
                                        ResultSet srcPkRs = srcPkStmt.executeQuery();
                                        while (srcPkRs.next()) {
                                            String colName = getSafeString(srcPkRs, 1);
                                            if (!colName.isEmpty()) {
                                                actualSrcPks.add(colName.toUpperCase());
                                            }
                                        }
                                        srcPkRs.close();
                                        srcPkStmt.close();
                                    } catch (Exception pkEx) {
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Exception querying AS400 PKs for " + ti.schemaName + "." + ti.tableName);
                                            pkEx.printStackTrace(System.out);
                                        }
                                    }

                                    // 2. Get actual physical PKs from Target MSSQL
                                    try {
                                        String schemaTablePrefix = "";
                                        if (ti.targetCatalogName != null && !ti.targetCatalogName.isEmpty()) {
                                            schemaTablePrefix = "[" + ti.targetCatalogName + "].";
                                        }
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Querying MSSQL physical PKs for " + (ti.targetCatalogName.isEmpty() ? "" : ti.targetCatalogName + ".") + ti.targetSchemaName + "." + ti.targetTableName + " using: SELECT COLUMN_NAME FROM " + schemaTablePrefix + "INFORMATION_SCHEMA.KEY_COLUMN_USAGE WHERE OBJECTPROPERTY(OBJECT_ID(CONSTRAINT_CATALOG + '.' + CONSTRAINT_SCHEMA + '.' + CONSTRAINT_NAME), 'IsPrimaryKey') = 1 AND TABLE_NAME = ? AND TABLE_SCHEMA = ? ORDER BY ORDINAL_POSITION");
                                        }
                                        PreparedStatement tgtPkStmt = myMssql.prepareStatement(
                                            "SELECT COLUMN_NAME FROM " + schemaTablePrefix + "INFORMATION_SCHEMA.KEY_COLUMN_USAGE " +
                                            "WHERE OBJECTPROPERTY(OBJECT_ID(CONSTRAINT_CATALOG + '.' + CONSTRAINT_SCHEMA + '.' + CONSTRAINT_NAME), 'IsPrimaryKey') = 1 " +
                                            "AND TABLE_NAME = ? AND TABLE_SCHEMA = ? " +
                                            "ORDER BY ORDINAL_POSITION"
                                        );
                                        tgtPkStmt.setString(1, ti.targetTableName);
                                        tgtPkStmt.setString(2, ti.targetSchemaName);
                                        ResultSet tgtPkRs = tgtPkStmt.executeQuery();
                                        while (tgtPkRs.next()) {
                                            String colName = getSafeString(tgtPkRs, 1);
                                            if (!colName.isEmpty()) {
                                                actualTgtPks.add(colName.toUpperCase());
                                            }
                                        }
                                        tgtPkRs.close();
                                        tgtPkStmt.close();
                                    } catch (Exception pkEx) {
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Exception querying MSSQL PKs for " + ti.targetSchemaName + "." + ti.targetTableName);
                                            pkEx.printStackTrace(System.out);
                                        }
                                    }

                                    // 3. Resolve metadata lists
                                    List<String> metaSrcPks = new ArrayList<>();
                                    List<String> metaTgtPks = new ArrayList<>();
                                    for (PkMapping pm : ti.pkMappings) {
                                        if (!pm.srcCol.isEmpty()) metaSrcPks.add(pm.srcCol.toUpperCase());
                                        if (!pm.trgCol.isEmpty()) metaTgtPks.add(pm.trgCol.toUpperCase());
                                    }

                                    // 4. Compare mappings
                                    if (ti.usesRrnPk) {
                                        boolean hasRrnMapping = false;
                                        for (PkMapping pm : ti.pkMappings) {
                                            if ("RRN".equalsIgnoreCase(pm.srcCol)) {
                                                hasRrnMapping = true;
                                                break;
                                            }
                                        }
                                        if (hasRrnMapping) {
                                            ti.sampleStatus = "MATCH";
                                        } else {
                                            ti.sampleStatus = "METADATA MISMATCH";
                                        }
                                    } else {
                                        if (actualSrcPks.isEmpty() && actualTgtPks.isEmpty() && metaSrcPks.isEmpty()) {
                                            ti.sampleStatus = "NO PK";
                                        } else if (metaSrcPks.isEmpty() || metaTgtPks.isEmpty()) {
                                            ti.sampleStatus = "MISSING METADATA PK";
                                        } else {
                                            boolean srcHasPhysical = !actualSrcPks.isEmpty();
                                            boolean tgtHasPhysical = !actualTgtPks.isEmpty();
                                            
                                            // Validate metadata matches whatever physical PK exists
                                            boolean srcMetaMatch = true;
                                            if (srcHasPhysical) {
                                                for (String col : actualSrcPks) {
                                                    if (!metaSrcPks.contains(col)) srcMetaMatch = false;
                                                }
                                                for (String col : metaSrcPks) {
                                                    if (!actualSrcPks.contains(col)) srcMetaMatch = false;
                                                }
                                            }
                                            
                                            boolean tgtMetaMatch = true;
                                            if (tgtHasPhysical) {
                                                for (String col : actualTgtPks) {
                                                    if (!metaTgtPks.contains(col)) tgtMetaMatch = false;
                                                }
                                                for (String col : metaTgtPks) {
                                                    if (!actualTgtPks.contains(col)) tgtMetaMatch = false;
                                                }
                                            }
                                            
                                            if (!srcMetaMatch || !tgtMetaMatch) {
                                                ti.sampleStatus = "DB MISMATCH";
                                                if (finalDebug) {
                                                    System.out.println("[DEBUG] PK DB Mismatch for " + ti.schemaName + "." + ti.tableName + 
                                                                       ": Src Actual PKs=" + actualSrcPks + " vs Meta Src PKs=" + metaSrcPks +
                                                                       ", Tgt Actual PKs=" + actualTgtPks + " vs Meta Tgt PKs=" + metaTgtPks);
                                                }
                                            } else {
                                                if (!srcHasPhysical && !tgtHasPhysical) {
                                                    ti.sampleStatus = "VIRTUAL PK (BOTH)";
                                                } else if (!srcHasPhysical) {
                                                    ti.sampleStatus = "VIRTUAL PK (SRC)";
                                                } else if (!tgtHasPhysical) {
                                                    ti.sampleStatus = "VIRTUAL PK (TGT)";
                                                } else {
                                                    ti.sampleStatus = "MATCH";
                                                }
                                            }
                                        }
                                    }
                                    
                                    // Stash DB lists on TableInfo for report printing
                                    ti.srcDbPks = String.join(",", actualSrcPks);
                                    ti.tgtDbPks = String.join(",", actualTgtPks);
                                } catch (Exception ex) {
                                    ti.sampleStatus = "ERROR";
                                    if (finalDebug) {
                                        System.out.println("[DEBUG] Exception auditing PK matching for " + ti.schemaName + "." + ti.tableName);
                                        ex.printStackTrace(System.out);
                                    }
                                }
                            } else if (finalShowCount) {
                                // Calculate status based on counts
                                if (ti.srcRowCount == -1 || ti.tgtRowCount == -1) {
                                    ti.sampleStatus = "ERROR";
                                } else if (ti.srcRowCount != ti.tgtRowCount) {
                                    ti.sampleStatus = "MISMATCH (COUNT)";
                                    if (finalDebug) {
                                        System.out.println("[DEBUG] Count Mismatch for " + ti.schemaName + "." + ti.tableName + 
                                                           ": Src Count = " + ti.srcRowCount + " vs Tgt Count = " + ti.tgtRowCount);
                                    }
                                } else {
                                    if (ti.usesRrnPk && ti.srcMaxRrn != ti.tgtMaxRrn) {
                                        ti.sampleStatus = "MISMATCH (RRN)";
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Max RRN Mismatch for " + ti.schemaName + "." + ti.tableName + 
                                                               ": Src Max RRN = " + ti.srcMaxRrn + " vs Tgt Max RRN = " + ti.tgtMaxRrn);
                                        }
                                    } else {
                                        ti.sampleStatus = "MATCH";
                                    }
                                }
                            } else if (finalRrnMode) {
                                if (ti.usesRrnPk) {
                                    if (ti.srcMaxRrn == -1 || ti.tgtMaxRrn == -1) {
                                        ti.sampleStatus = "ERROR";
                                    } else if (ti.srcMaxRrn != ti.tgtMaxRrn) {
                                        ti.sampleStatus = "MISMATCH (RRN)";
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Max RRN Mismatch for " + ti.schemaName + "." + ti.tableName + 
                                                               ": Src Max RRN = " + ti.srcMaxRrn + " vs Tgt Max RRN = " + ti.tgtMaxRrn);
                                        }
                                    } else {
                                        ti.sampleStatus = "MATCH";
                                    }
                                } else {
                                    ti.sampleStatus = "None-RRN";
                                }
                            } else if (finalSeqMode) {
                                if (ti.metaTxId <= 0 || ti.tableJournalSeq == -1) {
                                    ti.sampleStatus = "ERROR";
                                } else {
                                    if (ti.metaTxId < ti.lastRecordSeq) {
                                        ti.sampleStatus = "LAGGING (Sequence)";
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Sequence Lag for " + ti.schemaName + "." + ti.tableName + 
                                                               ": Meta Checkpoint = " + ti.metaTxId + " vs Last Record Seq = " + ti.lastRecordSeq);
                                        }
                                    } else {
                                        ti.sampleStatus = "MATCH";
                                    }
                                }
                            } else {
                                // E. Standard data alignment verification (verify ALL mapped columns)
                                boolean hasValidPk = true;
                                for (PkMapping pm : ti.pkMappings) {
                                    if (pm.srcCol.isEmpty()) {
                                        hasValidPk = false;
                                        break;
                                    }
                                }

                                if (hasValidPk && !ti.colMappings.isEmpty()) {
                                    ti.sampleStatus = "MATCH";
                                    ti.mappedColsCount = ti.colMappings.size();
                                    Set<String> failedColNames = new LinkedHashSet<>();
                                    
                                    try {
                                        // Build Source query columns list (all mapped source columns + RRN)
                                        StringBuilder srcSqlBuilder = new StringBuilder("SELECT ");
                                        boolean firstSelectField = true;
                                        for (ColMapping cm : ti.colMappings) {
                                            if (cm.srcCol.equals("RRN")) continue;
                                            if (!firstSelectField) srcSqlBuilder.append(", ");
                                            srcSqlBuilder.append(cm.srcCol);
                                            firstSelectField = false;
                                        }
                                        if (!firstSelectField) srcSqlBuilder.append(", ");
                                        srcSqlBuilder.append("RRN(A) AS AS400_PHYSICAL_RRN");
                                        srcSqlBuilder.append(" FROM ").append(ti.schemaName).append(".").append(ti.tableName).append(" A");

                                         long baseCountForPercent = ti.srcRowCount > 0 ? ti.srcRowCount : (ti.srcMaxRrn > 0 ? ti.srcMaxRrn : 100L);
                                         int resolvedFirst = resolveSampleSize(finalSampleFirstStr, baseCountForPercent, 0);
                                         int resolvedLast = resolveSampleSize(finalSampleLastStr, baseCountForPercent, 0);
                                         int resolvedRandom = resolveSampleSize(finalSampleRandomStr, baseCountForPercent, 0);

                                         if (finalTables.size() == 1 && finalSplitThreads > 1) {
                                             List<Map<String, Object>> resolvedKeys = new ArrayList<>();
                                             if (finalSampleFilePath != null) {
                                                 List<String[]> pkRows = readCsvFile(finalSampleFilePath);
                                                 if (!pkRows.isEmpty()) {
                                                     List<String> srcPksList = new ArrayList<>();
                                                     for (PkMapping pm : ti.pkMappings) {
                                                         srcPksList.add(pm.srcCol);
                                                     }
                                                     if (srcPksList.isEmpty()) {
                                                         srcPksList.add("RRN");
                                                     }
                                                     int startIdx = 0;
                                                     String[] header = pkRows.get(0);
                                                     boolean hasHeader = false;
                                                     for (String h : header) {
                                                         for (String pk : srcPksList) {
                                                             if (h.equalsIgnoreCase(pk)) {
                                                                 hasHeader = true;
                                                                 break;
                                                             }
                                                         }
                                                     }
                                                     List<String> filePkOrder = new ArrayList<>(srcPksList);
                                                     if (hasHeader) {
                                                         filePkOrder.clear();
                                                         for (String h : header) {
                                                             filePkOrder.add(h.toUpperCase());
                                                         }
                                                         startIdx = 1;
                                                     }
                                                     for (int r = startIdx; r < pkRows.size(); r++) {
                                                         String[] vals = pkRows.get(r);
                                                         Map<String, Object> keyMap = new HashMap<>();
                                                         for (int p = 0; p < srcPksList.size(); p++) {
                                                             String pkCol = srcPksList.get(p);
                                                             int fileIdx = filePkOrder.indexOf(pkCol.toUpperCase());
                                                             if (fileIdx == -1) fileIdx = p;
                                                             String val = fileIdx < vals.length ? vals[fileIdx] : "";
                                                             keyMap.put(pkCol.toUpperCase(), val);
                                                         }
                                                         resolvedKeys.add(keyMap);
                                                     }
                                                 }
                                             } else if (resolvedRandom > 0 && ti.srcMaxRrn > 0) {
                                                 Random rand = new Random();
                                                 int toFetch = Math.min(resolvedRandom, (int) ti.srcMaxRrn);
                                                 for (int r = 0; r < toFetch; r++) {
                                                     long randomRrn = 1 + (long)(rand.nextDouble() * ti.srcMaxRrn);
                                                     Map<String, Object> keyMap = new HashMap<>();
                                                     keyMap.put("RRN", randomRrn);
                                                     resolvedKeys.add(keyMap);
                                                 }
                                             } else if (resolvedLast > 0) {
                                                 Statement keyStmt = myAs400.createStatement();
                                                 String queryStr = "SELECT RRN(A) AS RRN_VAL FROM " + ti.schemaName + "." + ti.tableName + " A ORDER BY RRN(A) DESC FETCH FIRST " + resolvedLast + " ROWS ONLY";
                                                 if (finalDebug) {
                                                     System.out.println("[DEBUG] Resolving Last N Keys: " + queryStr);
                                                 }
                                                 ResultSet rs = keyStmt.executeQuery(queryStr);
                                                 while (rs.next()) {
                                                     Map<String, Object> keyMap = new HashMap<>();
                                                     keyMap.put("RRN", rs.getLong("RRN_VAL"));
                                                     resolvedKeys.add(keyMap);
                                                 }
                                                 rs.close();
                                                 keyStmt.close();
                                             } else if (resolvedFirst > 0) {
                                                 Statement keyStmt = myAs400.createStatement();
                                                 String queryStr = "SELECT RRN(A) AS RRN_VAL FROM " + ti.schemaName + "." + ti.tableName + " A FETCH FIRST " + resolvedFirst + " ROWS ONLY";
                                                 if (finalDebug) {
                                                     System.out.println("[DEBUG] Resolving First N Keys: " + queryStr);
                                                 }
                                                 ResultSet rs = keyStmt.executeQuery(queryStr);
                                                 while (rs.next()) {
                                                     Map<String, Object> keyMap = new HashMap<>();
                                                     keyMap.put("RRN", rs.getLong("RRN_VAL"));
                                                     resolvedKeys.add(keyMap);
                                                 }
                                                 rs.close();
                                                 keyStmt.close();
                                             }

                                             if (!resolvedKeys.isEmpty()) {
                                                 // Build target check query
                                                 StringBuilder targetQuery = new StringBuilder("SELECT ");
                                                 boolean firstTgt = true;
                                                 for (ColMapping cm : ti.colMappings) {
                                                     if (firstTgt) firstTgt = false;
                                                     else targetQuery.append(", ");
                                                     targetQuery.append("[").append(cm.trgCol).append("]");
                                                 }
                                                 targetQuery.append(" FROM ").append(queryTablePath).append(" WHERE ");
                                                 for (int pIdx = 0; pIdx < ti.pkMappings.size(); pIdx++) {
                                                     if (pIdx > 0) targetQuery.append(" AND ");
                                                     targetQuery.append("[").append(ti.pkMappings.get(pIdx).trgCol).append("] = ?");
                                                 }

                                                 int totalKeys = resolvedKeys.size();
                                                 int threadsToUse = Math.min(finalSplitThreads, totalKeys);
                                                 if (threadsToUse > 1) {
                                                     if (finalDebug) {
                                                         System.out.println("[DEBUG] Performing parallel source fetch & target check using " + threadsToUse + " split threads.");
                                                     }
                                                     int chunkSize = (totalKeys + threadsToUse - 1) / threadsToUse;
                                                     List<List<Map<String, Object>>> chunks = new ArrayList<>();
                                                     for (int j = 0; j < totalKeys; j += chunkSize) {
                                                         chunks.add(resolvedKeys.subList(j, Math.min(j + chunkSize, totalKeys)));
                                                     }

                                                     ExecutorService subExecutor = Executors.newFixedThreadPool(chunks.size());
                                                     List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
                                                     java.util.concurrent.atomic.AtomicInteger totalChecked = new java.util.concurrent.atomic.AtomicInteger(0);

                                                     for (List<Map<String, Object>> chunk : chunks) {
                                                         futures.add(subExecutor.submit(() -> {
                                                             Connection subAs400 = null;
                                                             Connection subMssql = null;
                                                             try {
                                                                 subAs400 = DriverManager.getConnection("jdbc:as400://" + finalHost + ";prompt=false", finalUser, finalPass);
                                                                 subMssql = DriverManager.getConnection(finalMssqlConnStr);
                                                                 
                                                                 List<Map<String, Object>> subFetched = new ArrayList<>();
                                                                 boolean isRrnBased = chunk.get(0).containsKey("RRN");
                                                                 StringBuilder chunkQuery = new StringBuilder(srcSqlBuilder.toString());
                                                                 if (isRrnBased) {
                                                                     chunkQuery.append(" WHERE RRN(A) IN (");
                                                                     for (int r = 0; r < chunk.size(); r++) {
                                                                         chunkQuery.append(chunk.get(r).get("RRN"));
                                                                         if (r < chunk.size() - 1) chunkQuery.append(",");
                                                                     }
                                                                     chunkQuery.append(")");
                                                                 } else {
                                                                     chunkQuery.append(" WHERE (");
                                                                     List<String> srcPksList = new ArrayList<>();
                                                                     for (PkMapping pm : ti.pkMappings) {
                                                                         srcPksList.add(pm.srcCol);
                                                                     }
                                                                     if (srcPksList.isEmpty()) {
                                                                         srcPksList.add("RRN");
                                                                     }
                                                                     for (int r = 0; r < chunk.size(); r++) {
                                                                         Map<String, Object> keyMap = chunk.get(r);
                                                                         if (r > 0) chunkQuery.append(" OR ");
                                                                         chunkQuery.append("(");
                                                                         for (int p = 0; p < srcPksList.size(); p++) {
                                                                             String pkCol = srcPksList.get(p);
                                                                             String val = String.valueOf(keyMap.get(pkCol.toUpperCase()));
                                                                             if (p > 0) chunkQuery.append(" AND ");
                                                                             if (pkCol.equals("RRN")) {
                                                                                 chunkQuery.append("RRN(A) = ").append(val);
                                                                             } else {
                                                                                 String type = "CHAR";
                                                                                 for (ColMapping cm : ti.colMappings) {
                                                                                     if (cm.srcCol.equalsIgnoreCase(pkCol)) {
                                                                                         type = cm.srcType;
                                                                                         break;
                                                                                     }
                                                                                 }
                                                                                 if (type.contains("INT") || type.contains("NUMERIC") || type.contains("DECIMAL")) {
                                                                                     chunkQuery.append(pkCol).append(" = ").append(val);
                                                                                 } else {
                                                                                     chunkQuery.append(pkCol).append(" = '").append(val.replace("'", "''")).append("'");
                                                                                 }
                                                                             }
                                                                         }
                                                                         chunkQuery.append(")");
                                                                     }
                                                                     chunkQuery.append(")");
                                                                 }
                                                                 
                                                                 Statement subStmt = subAs400.createStatement();
                                                                 ResultSet subRs = subStmt.executeQuery(chunkQuery.toString());
                                                                 while (subRs.next()) {
                                                                     subFetched.add(rowToMapAll(subRs, ti.colMappings));
                                                                 }
                                                                 subRs.close();
                                                                 subStmt.close();
                                                                 
                                                                 totalChecked.addAndGet(subFetched.size());

                                                                 PreparedStatement subMssqlStmt = subMssql.prepareStatement(targetQuery.toString());
                                                                 for (Map<String, Object> srcRow : subFetched) {
                                                                     for (int pIdx = 0; pIdx < ti.pkMappings.size(); pIdx++) {
                                                                         PkMapping pm = ti.pkMappings.get(pIdx);
                                                                         Object pkVal = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                                         subMssqlStmt.setObject(pIdx + 1, pkVal);
                                                                     }

                                                                     boolean foundRow = false;
                                                                     boolean rowValuesMatch = true;
                                                                     List<String> mismatchDetailMsgs = new ArrayList<>();

                                                                     try {
                                                                         ResultSet mssqlSampleRs = subMssqlStmt.executeQuery();
                                                                         if (mssqlSampleRs.next()) {
                                                                             foundRow = true;
                                                                             for (ColMapping cm : ti.colMappings) {
                                                                                 Object srcVal = cm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(cm.srcCol);
                                                                                 Object tgtVal = mssqlSampleRs.getObject(cm.trgCol);
                                                                                 if (!areValuesEqual(srcVal, tgtVal)) {
                                                                                     rowValuesMatch = false;
                                                                                     synchronized (failedColNames) {
                                                                                         failedColNames.add(cm.trgCol);
                                                                                     }
                                                                                     mismatchDetailMsgs.add(String.format("Col(%s): Src='%s' vs Tgt='%s'", cm.trgCol, srcVal, tgtVal));
                                                                                 }
                                                                             }
                                                                         }
                                                                         mssqlSampleRs.close();
                                                                     } catch (Exception ex) {
                                                                         if (finalDebug) {
                                                                             System.out.println("[DEBUG] Exception executing sub-target sample query: " + ex.getMessage());
                                                                         }
                                                                     }

                                                                     if (!foundRow) {
                                                                         rowValuesMatch = false;
                                                                         mismatchDetailMsgs.add("ROW MISSING!");
                                                                     }

                                                                     if (!rowValuesMatch) {
                                                                         synchronized (ti) {
                                                                             ti.mismatchedRowsCount++;
                                                                         }
                                                                     }

                                                                     if ((finalVerbose || finalDebug) && !rowValuesMatch && mismatchDetailMsgs.size() > 0) {
                                                                         synchronized (System.out) {
                                                                             StringBuilder pkValsBuilder = new StringBuilder();
                                                                             for (PkMapping pm : ti.pkMappings) {
                                                                                 Object val = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                                                 if (pkValsBuilder.length() > 0) pkValsBuilder.append(", ");
                                                                                 pkValsBuilder.append(pm.trgCol).append("=").append(val);
                                                                             }
                                                                             System.out.printf("   [VERBOSE] %s Row: PKs(%s) -> %s\n",
                                                                                               ti.schemaName + "." + ti.tableName, 
                                                                                               pkValsBuilder.toString(), 
                                                                                               String.join(" | ", mismatchDetailMsgs));
                                                                         }
                                                                     }
                                                                 }
                                                                 subMssqlStmt.close();
                                                             } catch (Exception ex) {
                                                                 if (finalDebug) {
                                                                     ex.printStackTrace(System.out);
                                                                 }
                                                             } finally {
                                                                 try { if (subAs400 != null) subAs400.close(); } catch (Exception e) {}
                                                                 try { if (subMssql != null) subMssql.close(); } catch (Exception e) {}
                                                             }
                                                         }));
                                                     }
                                                     subExecutor.shutdown();
                                                     for (java.util.concurrent.Future<?> f : futures) {
                                                         try { f.get(); } catch (Exception e) {}
                                                     }
                                                     ti.checkedRowsCount = totalChecked.get();
                                                 } else {
                                                     List<Map<String, Object>> subFetched = new ArrayList<>();
                                                     boolean isRrnBased = resolvedKeys.get(0).containsKey("RRN");
                                                     StringBuilder chunkQuery = new StringBuilder(srcSqlBuilder.toString());
                                                     if (isRrnBased) {
                                                         chunkQuery.append(" WHERE RRN(A) IN (");
                                                         for (int r = 0; r < resolvedKeys.size(); r++) {
                                                             chunkQuery.append(resolvedKeys.get(r).get("RRN"));
                                                             if (r < resolvedKeys.size() - 1) chunkQuery.append(",");
                                                         }
                                                         chunkQuery.append(")");
                                                     } else {
                                                         chunkQuery.append(" WHERE (");
                                                         List<String> srcPksList = new ArrayList<>();
                                                         for (PkMapping pm : ti.pkMappings) {
                                                             srcPksList.add(pm.srcCol);
                                                         }
                                                         if (srcPksList.isEmpty()) {
                                                             srcPksList.add("RRN");
                                                         }
                                                         for (int r = 0; r < resolvedKeys.size(); r++) {
                                                             Map<String, Object> keyMap = resolvedKeys.get(r);
                                                             if (r > 0) chunkQuery.append(" OR ");
                                                             chunkQuery.append("(");
                                                             for (int p = 0; p < srcPksList.size(); p++) {
                                                                 String pkCol = srcPksList.get(p);
                                                                 String val = String.valueOf(keyMap.get(pkCol.toUpperCase()));
                                                                 if (p > 0) chunkQuery.append(" AND ");
                                                                 if (pkCol.equals("RRN")) {
                                                                     chunkQuery.append("RRN(A) = ").append(val);
                                                                 } else {
                                                                     String type = "CHAR";
                                                                     for (ColMapping cm : ti.colMappings) {
                                                                         if (cm.srcCol.equalsIgnoreCase(pkCol)) {
                                                                             type = cm.srcType;
                                                                             break;
                                                                         }
                                                                     }
                                                                     if (type.contains("INT") || type.contains("NUMERIC") || type.contains("DECIMAL")) {
                                                                         chunkQuery.append(pkCol).append(" = ").append(val);
                                                                     } else {
                                                                         chunkQuery.append(pkCol).append(" = '").append(val.replace("'", "''")).append("'");
                                                                     }
                                                                 }
                                                             }
                                                             chunkQuery.append(")");
                                                         }
                                                         chunkQuery.append(")");
                                                     }
                                                     Statement subStmt = myAs400.createStatement();
                                                     ResultSet subRs = subStmt.executeQuery(chunkQuery.toString());
                                                     while (subRs.next()) {
                                                         subFetched.add(rowToMapAll(subRs, ti.colMappings));
                                                     }
                                                     subRs.close();
                                                     subStmt.close();
                                                     
                                                     ti.checkedRowsCount = subFetched.size();
                                                     
                                                     PreparedStatement mssqlSampleStmt = myMssql.prepareStatement(targetQuery.toString());
                                                     for (Map<String, Object> srcRow : subFetched) {
                                                         for (int pIdx = 0; pIdx < ti.pkMappings.size(); pIdx++) {
                                                             PkMapping pm = ti.pkMappings.get(pIdx);
                                                             Object pkVal = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                             mssqlSampleStmt.setObject(pIdx + 1, pkVal);
                                                         }

                                                         boolean foundRow = false;
                                                         boolean rowValuesMatch = true;
                                                         List<String> mismatchDetailMsgs = new ArrayList<>();

                                                         try {
                                                             ResultSet mssqlSampleRs = mssqlSampleStmt.executeQuery();
                                                             if (mssqlSampleRs.next()) {
                                                                 foundRow = true;
                                                                 for (ColMapping cm : ti.colMappings) {
                                                                     Object srcVal = cm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(cm.srcCol);
                                                                     Object tgtVal = mssqlSampleRs.getObject(cm.trgCol);
                                                                     
                                                                     if (!areValuesEqual(srcVal, tgtVal)) {
                                                                         rowValuesMatch = false;
                                                                         failedColNames.add(cm.trgCol);
                                                                         mismatchDetailMsgs.add(String.format("Col(%s): Src='%s' vs Tgt='%s'", cm.trgCol, srcVal, tgtVal));
                                                                     }
                                                                 }
                                                             }
                                                             mssqlSampleRs.close();
                                                         } catch (Exception ex) {
                                                             if (finalDebug) {
                                                                 System.out.println("[DEBUG] Exception executing target sample query: " + ex.getMessage());
                                                             }
                                                         }

                                                         if (!foundRow) {
                                                             rowValuesMatch = false;
                                                             mismatchDetailMsgs.add("ROW MISSING!");
                                                         }

                                                         if (!rowValuesMatch) {
                                                             ti.mismatchedRowsCount++;
                                                         }

                                                         if ((finalVerbose || finalDebug) && !rowValuesMatch && mismatchDetailMsgs.size() > 0) {
                                                             synchronized (System.out) {
                                                                 StringBuilder pkValsBuilder = new StringBuilder();
                                                                 for (PkMapping pm : ti.pkMappings) {
                                                                     Object val = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                                     if (pkValsBuilder.length() > 0) pkValsBuilder.append(", ");
                                                                     pkValsBuilder.append(pm.trgCol).append("=").append(val);
                                                                 }
                                                                 
                                                                 System.out.printf("   [VERBOSE] %s Row: PKs(%s) -> %s\n",
                                                                                   ti.schemaName + "." + ti.tableName, 
                                                                                   pkValsBuilder.toString(), 
                                                                                   String.join(" | ", mismatchDetailMsgs));
                                                             }
                                                         }
                                                     }
                                                     mssqlSampleStmt.close();
                                                 }
                                             } else {
                                                 ti.sampleStatus = "N/A (Empty Table)";
                                             }
                                         } else {
                                             List<Map<String, Object>> fetchedRows = new ArrayList<>();
                                             Statement sampleStmt = myAs400.createStatement();
                                             if (finalSampleFilePath != null) {
                                                 List<String[]> pkRows = readCsvFile(finalSampleFilePath);
                                                 if (!pkRows.isEmpty()) {
                                                     StringBuilder fileQuery = new StringBuilder(srcSqlBuilder.toString());
                                                     fileQuery.append(" WHERE ");
                                                     List<String> srcPksList = new ArrayList<>();
                                                     for (PkMapping pm : ti.pkMappings) {
                                                         srcPksList.add(pm.srcCol);
                                                     }
                                                     if (srcPksList.isEmpty()) {
                                                         srcPksList.add("RRN");
                                                     }
                                                     int startIdx = 0;
                                                     String[] header = pkRows.get(0);
                                                     boolean hasHeader = false;
                                                     for (String h : header) {
                                                         for (String pk : srcPksList) {
                                                             if (h.equalsIgnoreCase(pk)) {
                                                                 hasHeader = true;
                                                                 break;
                                                             }
                                                         }
                                                     }
                                                     List<String> filePkOrder = new ArrayList<>(srcPksList);
                                                     if (hasHeader) {
                                                         filePkOrder.clear();
                                                         for (String h : header) {
                                                             filePkOrder.add(h.toUpperCase());
                                                         }
                                                         startIdx = 1;
                                                     }
                                                     fileQuery.append("(");
                                                     for (int r = startIdx; r < pkRows.size(); r++) {
                                                         String[] vals = pkRows.get(r);
                                                         if (r > startIdx) fileQuery.append(" OR ");
                                                         fileQuery.append("(");
                                                         for (int p = 0; p < srcPksList.size(); p++) {
                                                             String pkCol = srcPksList.get(p);
                                                             int fileIdx = filePkOrder.indexOf(pkCol.toUpperCase());
                                                             if (fileIdx == -1) fileIdx = p;
                                                             String val = fileIdx < vals.length ? vals[fileIdx] : "";
                                                             if (p > 0) fileQuery.append(" AND ");
                                                             if (pkCol.equals("RRN")) {
                                                                 fileQuery.append("RRN(A) = ").append(val);
                                                             } else {
                                                                 String type = "CHAR";
                                                                 for (ColMapping cm : ti.colMappings) {
                                                                     if (cm.srcCol.equalsIgnoreCase(pkCol)) {
                                                                         type = cm.srcType;
                                                                         break;
                                                                     }
                                                                 }
                                                                 if (type.contains("INT") || type.contains("NUMERIC") || type.contains("DECIMAL")) {
                                                                     fileQuery.append(pkCol).append(" = ").append(val);
                                                                 } else {
                                                                     fileQuery.append(pkCol).append(" = '").append(val.replace("'", "''")).append("'");
                                                                 }
                                                             }
                                                         }
                                                         fileQuery.append(")");
                                                     }
                                                     fileQuery.append(")");
                                                     if (finalDebug) {
                                                         System.out.println("[DEBUG] Executing AS400 File Sample: " + fileQuery.toString());
                                                     }
                                                     try {
                                                         ResultSet rs = sampleStmt.executeQuery(fileQuery.toString());
                                                         while (rs.next()) {
                                                             fetchedRows.add(rowToMapAll(rs, ti.colMappings));
                                                         }
                                                         rs.close();
                                                     } catch (Exception ex) {
                                                         if (finalDebug) {
                                                             System.out.println("[DEBUG] Exception in File Sample query for " + ti.schemaName + "." + ti.tableName);
                                                             ex.printStackTrace(System.out);
                                                         }
                                                     }
                                                 }
                                             } else if (resolvedRandom > 0 && ti.srcMaxRrn > 0) {
                                                 Random rand = new Random();
                                                 int toFetch = Math.min(resolvedRandom, (int) ti.srcMaxRrn);
                                                 StringBuilder randomQuery = new StringBuilder(srcSqlBuilder.toString());
                                                 randomQuery.append(" WHERE RRN(A) IN (");
                                                 for (int r = 0; r < toFetch; r++) {
                                                     long randomRrn = 1 + (long)(rand.nextDouble() * ti.srcMaxRrn);
                                                     randomQuery.append(randomRrn);
                                                     if (r < toFetch - 1) randomQuery.append(",");
                                                 }
                                                 randomQuery.append(")");
                                                 if (finalDebug) {
                                                     System.out.println("[DEBUG] Executing AS400 Random Sample: " + randomQuery.toString());
                                                 }
                                                 try {
                                                     ResultSet rs = sampleStmt.executeQuery(randomQuery.toString());
                                                     while (rs.next()) {
                                                         fetchedRows.add(rowToMapAll(rs, ti.colMappings));
                                                     }
                                                     rs.close();
                                                 } catch (Exception ex) {
                                                     if (finalDebug) {
                                                         System.out.println("[DEBUG] Exception in Random Sample query for " + ti.schemaName + "." + ti.tableName);
                                                         ex.printStackTrace(System.out);
                                                     }
                                                 }
                                             } else if (resolvedLast > 0) {
                                                 String queryStr = srcSqlBuilder.toString() + " ORDER BY RRN(A) DESC FETCH FIRST " + resolvedLast + " ROWS ONLY";
                                                 if (finalDebug) {
                                                     System.out.println("[DEBUG] Executing AS400 Last Sample: " + queryStr);
                                                 }
                                                 ResultSet rs = sampleStmt.executeQuery(queryStr);
                                                 while (rs.next()) {
                                                     fetchedRows.add(rowToMapAll(rs, ti.colMappings));
                                                 }
                                                 rs.close();
                                             } else if (resolvedFirst > 0) {
                                                 String queryStr = srcSqlBuilder.toString() + " FETCH FIRST " + resolvedFirst + " ROWS ONLY";
                                                 if (finalDebug) {
                                                     System.out.println("[DEBUG] Executing AS400 First Sample: " + queryStr);
                                                 }
                                                 ResultSet rs = sampleStmt.executeQuery(queryStr);
                                                 while (rs.next()) {
                                                     fetchedRows.add(rowToMapAll(rs, ti.colMappings));
                                                 }
                                                 rs.close();
                                             }
                                             sampleStmt.close();
                                             ti.checkedRowsCount = fetchedRows.size();

                                             if (!fetchedRows.isEmpty()) {
                                                 StringBuilder targetQuery = new StringBuilder("SELECT ");
                                                 boolean firstTgt = true;
                                                 for (ColMapping cm : ti.colMappings) {
                                                     if (firstTgt) firstTgt = false;
                                                     else targetQuery.append(", ");
                                                     targetQuery.append("[").append(cm.trgCol).append("]");
                                                 }
                                                 targetQuery.append(" FROM ").append(queryTablePath).append(" WHERE ");
                                                 for (int pIdx = 0; pIdx < ti.pkMappings.size(); pIdx++) {
                                                     if (pIdx > 0) targetQuery.append(" AND ");
                                                     targetQuery.append("[").append(ti.pkMappings.get(pIdx).trgCol).append("] = ?");
                                                 }
                                                 PreparedStatement mssqlSampleStmt = myMssql.prepareStatement(targetQuery.toString());
                                                 for (Map<String, Object> srcRow : fetchedRows) {
                                                     for (int pIdx = 0; pIdx < ti.pkMappings.size(); pIdx++) {
                                                         PkMapping pm = ti.pkMappings.get(pIdx);
                                                         Object pkVal = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                         mssqlSampleStmt.setObject(pIdx + 1, pkVal);
                                                     }
                                                     boolean foundRow = false;
                                                     boolean rowValuesMatch = true;
                                                     List<String> mismatchDetailMsgs = new ArrayList<>();
                                                     try {
                                                         ResultSet mssqlSampleRs = mssqlSampleStmt.executeQuery();
                                                         if (mssqlSampleRs.next()) {
                                                             foundRow = true;
                                                             for (ColMapping cm : ti.colMappings) {
                                                                 Object srcVal = cm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(cm.srcCol);
                                                                 Object tgtVal = mssqlSampleRs.getObject(cm.trgCol);
                                                                 if (!areValuesEqual(srcVal, tgtVal)) {
                                                                     rowValuesMatch = false;
                                                                     failedColNames.add(cm.trgCol);
                                                                     mismatchDetailMsgs.add(String.format("Col(%s): Src='%s' vs Tgt='%s'", cm.trgCol, srcVal, tgtVal));
                                                                 }
                                                             }
                                                         }
                                                         mssqlSampleRs.close();
                                                     } catch (Exception ex) {
                                                         if (finalDebug) {
                                                             System.out.println("[DEBUG] Exception executing target sample query: " + ex.getMessage());
                                                         }
                                                     }
                                                     if (!foundRow) {
                                                         rowValuesMatch = false;
                                                         mismatchDetailMsgs.add("ROW MISSING!");
                                                     }
                                                     if (!rowValuesMatch) {
                                                         ti.mismatchedRowsCount++;
                                                     }
                                                     if ((finalVerbose || finalDebug) && !rowValuesMatch && mismatchDetailMsgs.size() > 0) {
                                                         synchronized (System.out) {
                                                             StringBuilder pkValsBuilder = new StringBuilder();
                                                             for (PkMapping pm : ti.pkMappings) {
                                                                 Object val = pm.srcCol.equals("RRN") ? srcRow.get("AS400_PHYSICAL_RRN") : srcRow.get(pm.srcCol);
                                                                 if (pkValsBuilder.length() > 0) pkValsBuilder.append(", ");
                                                                 pkValsBuilder.append(pm.trgCol).append("=").append(val);
                                                             }
                                                             System.out.printf("   [VERBOSE] %s Row: PKs(%s) -> %s\n",
                                                                               ti.schemaName + "." + ti.tableName, 
                                                                               pkValsBuilder.toString(), 
                                                                               String.join(" | ", mismatchDetailMsgs));
                                                         }
                                                     }
                                                 }
                                                 mssqlSampleStmt.close();
                                             } else {
                                                 ti.sampleStatus = "N/A (Empty Table)";
                                             }
                                         }
                                    } catch (Exception ex) {
                                        ti.sampleStatus = "ERROR";
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Exception in verification loop for " + ti.schemaName + "." + ti.tableName);
                                            ex.printStackTrace(System.out);
                                        }
                                    }
                                    
                                    if (ti.mismatchedRowsCount > 0) {
                                        ti.sampleStatus = "MISMATCH! (Col: " + String.join(", ", failedColNames) + ")";
                                        if (finalDebug) {
                                            System.out.println("[DEBUG] Mismatched rows count: " + ti.mismatchedRowsCount + " in table " + ti.schemaName + "." + ti.tableName);
                                        }
                                    }
                                } else {
                                    ti.sampleStatus = "MISSING METADATA PK";
                                }
                            }
                        } catch (Exception e) {
                            ti.sampleStatus = "ERROR";
                            if (finalDebug) {
                                System.out.println("[DEBUG] Exception in table check thread for " + ti.schemaName + "." + ti.tableName);
                                e.printStackTrace(System.out);
                            }
                        }
                    }
                } catch (Exception e) {
                    ti.reuseDltStr = "ERROR";
                    if (finalDebug) {
                        System.out.println("[DEBUG] Exception in DB connection logic for " + ti.schemaName + "." + ti.tableName);
                        e.printStackTrace(System.out);
                    }
                } finally {
                    try { if (myAs400 != null) myAs400.close(); } catch(Exception e) {}
                    try { if (myMssql != null) myMssql.close(); } catch(Exception e) {}
                }


                // Format redesigned outputs
                synchronized (System.out) {
                    int currentProg = completedCount.incrementAndGet();
                    String targetPath = ti.targetSchemaName + "." + ti.targetTableName;
                    if (ti.targetCatalogName != null && !ti.targetCatalogName.isEmpty()) {
                        targetPath = ti.targetCatalogName + "." + targetPath;
                    }
                    String progressTable = String.format("[%d/%d] %s.%s (%s)", currentProg, finalTables.size(), ti.schemaName, ti.tableName, targetPath);
                    
                    if (finalMetaSourceMode) {
                        String metaPks = formatList(ti.tgtDbPks, 28);
                        String dbPks = formatList(ti.srcDbPks, 28);
                        System.out.printf("%-60s | %-12d | %-10d | %-28s | %-28s | %-15s\n",
                                          progressTable,
                                          ti.mappedColsCount,
                                          ti.checkedRowsCount,
                                          metaPks,
                                          dbPks,
                                          ti.sampleStatus);
                    } else if (finalShowPks) {
                        List<String> metaSrcPksList = new ArrayList<>();
                        List<String> metaTgtPksList = new ArrayList<>();
                        for (PkMapping pm : ti.pkMappings) {
                            metaSrcPksList.add(pm.srcCol);
                            metaTgtPksList.add(pm.trgCol);
                        }
                        
                        String srcDbPkStr = formatList(ti.srcDbPks, 20);
                        String metaSrcPkStr = formatList(metaSrcPksList, 20);
                        String metaTgtPkStr = formatList(metaTgtPksList, 20);
                        String tgtDbPkStr = formatList(ti.tgtDbPks, 20);
                        
                        System.out.printf("%-60s | %-20s | %-20s | %-20s | %-20s | %-20s\n", 
                                          progressTable, 
                                          srcDbPkStr,
                                          metaSrcPkStr,
                                          metaTgtPkStr,
                                          tgtDbPkStr,
                                          ti.sampleStatus);
                    } else if (finalShowCount) {
                        boolean hasCounts = (ti.srcRowCount != -1 && ti.tgtRowCount != -1);
                        long diffCount = hasCounts ? (ti.srcRowCount - ti.tgtRowCount) : 0;
                        System.out.printf("%-60s | %-12s | %-12s | %-15s | %-15s | %-12s | %-15s\n", 
                                          progressTable,
                                          ti.srcMaxRrn == -1 ? "N/A" : String.valueOf(ti.srcMaxRrn), 
                                          ti.tgtMaxRrn == -1 ? "N/A" : String.valueOf(ti.tgtMaxRrn), 
                                          ti.srcRowCount == -1 ? "N/A" : String.valueOf(ti.srcRowCount), 
                                          ti.tgtRowCount == -1 ? "N/A" : String.valueOf(ti.tgtRowCount), 
                                          !hasCounts ? "N/A" : String.valueOf(diffCount), 
                                          ti.sampleStatus);
                    } else if (finalRrnMode) {
                        String tgtPkCol = "N/A";
                        if (ti.usesRrnPk) {
                            for (PkMapping pm : ti.pkMappings) {
                                if (pm.srcCol.equals("RRN")) {
                                    tgtPkCol = pm.trgCol;
                                    break;
                                }
                            }
                        }
                        System.out.printf("%-60s | %-12s | %-12s | %-12s | %-12s | %-10s | %-15s | %-15s\n",
                                          progressTable,
                                          ti.srcMaxRrn == -1 ? "N/A" : String.valueOf(ti.srcMaxRrn), 
                                          ti.tgtMaxRrn == -1 ? "N/A" : String.valueOf(ti.tgtMaxRrn), 
                                          ti.srcActiveRows == -1 ? "N/A" : String.valueOf(ti.srcActiveRows),
                                          ti.srcDeletedRows == -1 ? "N/A" : String.valueOf(ti.srcDeletedRows),
                                          ti.reuseDltStr,
                                          tgtPkCol,
                                          ti.sampleStatus);
                    } else if (finalSeqMode) {
                        String jrnNameAndRec = ti.tableJournalName + "(" + ti.tableJournalReceiver + ")";
                        String tsStr = formatDotNetTicks(ti.metaTxTS);
                        System.out.printf("%-60s | %-15s | %-15s | %-19s | %-15s | %-20s | %-15s\n",
                                          progressTable,
                                          ti.tableJournalSeq == -1 ? "N/A" : String.valueOf(ti.tableJournalSeq),
                                          ti.metaTxId == 0 ? "N/A" : String.valueOf(ti.metaTxId),
                                          tsStr,
                                          ti.lastRecordSeq == 0 ? "N/A" : String.valueOf(ti.lastRecordSeq),
                                          jrnNameAndRec,
                                          ti.sampleStatus);
                    } else {
                        String sampleType = "FIRST (" + finalSampleFirstStr + ")";
                        if (finalSampleLastStr != null) sampleType = "LAST (" + finalSampleLastStr + ")";
                        else if (finalSampleRandomStr != null) sampleType = "RANDOM (" + finalSampleRandomStr + ")";
                        else if (finalSampleFilePath != null) {
                            String baseName = new java.io.File(finalSampleFilePath).getName();
                            sampleType = "FILE (" + baseName + ")";
                        }
                        
                        System.out.printf("%-60s | %-15s | %-12d | %-12d | %-15d | %-12s\n", 
                                          progressTable, 
                                          sampleType,
                                          ti.mappedColsCount,
                                          ti.checkedRowsCount,
                                          ti.mismatchedRowsCount,
                                          ti.sampleStatus);
                    }
                }
            });
        }

        executor.shutdown();
        try {
            executor.awaitTermination(30, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            System.out.println("Execution interrupted.");
        }
        System.out.println(tableDivider);
        
        long endTime = System.currentTimeMillis();
        double elapsedSeconds = (endTime - startTime) / 1000.0;
        System.out.printf("\nExecution Summary:\n");
        System.out.printf("  - Active Workers: 10 parallel threads\n");
        System.out.printf("  - Total Time: %.2f seconds\n\n", elapsedSeconds);
        if (finalRrnMode) {
            System.out.println("RRN Details & Layout Explanation:");
            System.out.println("  - Active Rows (NUMBER_ROWS): Count of currently active records residing in physical storage.");
            System.out.println("  - Deleted Rows (NUMBER_DELETED_ROWS): Count of deleted record slots/holes occupying RRN positions.");
            System.out.println("  - REUSEDLT: Indicates if the table reuses deleted record slots. Must be NO to preserve RRN.");
            System.out.println("  - Note: Active + Deleted may exceed Max RRN if deleted slots exist at the end of the file or REUSEDLT is YES.");
            System.out.println();
        } else if (finalSeqMode) {
            System.out.println("Sequence Lag & Audit Explanation:");
            System.out.println("  - Current Seq: The latest sequence offset in the attached AS400 journal receiver.");
            System.out.println("  - Meta Checkpoint: Syniti Replicate checkpoint sequence recorded in metadata.");
            System.out.println("  - Last Record Seq: The actual highest transaction sequence printed in the journal for this table.");
            System.out.println();
        }
    }

    private static Map<String, Object> rowToMapAll(ResultSet rs, List<ColMapping> cols) throws Exception {
        Map<String, Object> rowMap = new HashMap<>();
        rowMap.put("AS400_PHYSICAL_RRN", rs.getLong("AS400_PHYSICAL_RRN"));
        for (ColMapping cm : cols) {
            if (cm.srcCol.equals("RRN") || cm.srcCol.isEmpty()) continue;
            rowMap.put(cm.srcCol, rs.getObject(cm.srcCol));
        }
        return rowMap;
    }

    private static boolean areValuesEqual(Object v1, Object v2) {
        if (v1 == null && v2 == null) return true;
        if (v1 == null || v2 == null) return false;
        
        String s1 = v1.toString().trim();
        String s2 = v2.toString().trim();
        
        if (s1.endsWith(".0")) s1 = s1.substring(0, s1.length() - 2);
        if (s2.endsWith(".0")) s2 = s2.substring(0, s2.length() - 2);
        
        return s1.equalsIgnoreCase(s2);
    }

    private static String formatList(List<String> list, int width) {
        if (list.isEmpty()) return "";
        List<String> nonOpts = new ArrayList<>();
        for (String s : list) {
            if (s != null && !s.trim().isEmpty()) {
                nonOpts.add(s);
            }
        }
        if (nonOpts.isEmpty()) return "";
        String joined = String.join(", ", nonOpts);
        if (joined.length() > width) {
            return joined.substring(0, width - 3) + "...";
        }
        return joined;
    }

    private static String formatList(String rawJoined, int width) {
        if (rawJoined == null || rawJoined.trim().isEmpty()) return "";
        if (rawJoined.length() > width) {
            return rawJoined.substring(0, width - 3) + "...";
        }
        return rawJoined;
    }

    private static String formatDotNetTicks(long ticks) {
        if (ticks <= 0) return "N/A";
        try {
            long javaMillis = (ticks - 621355968000000000L) / 10000;
            java.time.Instant instant = java.time.Instant.ofEpochMilli(javaMillis);
            
            // Adjust the absolute UTC instant by the net timezone shift between runner and AS400
            instant = instant.plus(netTimezoneShiftHours, java.time.temporal.ChronoUnit.HOURS);
            
            // Format in UTC (ZoneOffset.UTC) so it displays the adjusted time as-is
            java.time.LocalDateTime dt = java.time.LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
            
            java.time.format.DateTimeFormatter dtf = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            return dtf.format(dt);
        } catch (Exception ex) {
            return "ERROR";
        }
    }

    private static void printHelp() {
        System.out.println("CheckMigrationSync - Syniti Migration & RRN Verification Tool");
        System.out.println("Usage:");
        System.out.println("  java CheckMigrationSync [options] [configPath]");
        System.out.println();
        System.out.println("Options:");
        // Sample Verification Options (Default Mode)
        System.out.println("  --sample-first <N|N%>  Verify first N rows or N% percentage of total rows (default: 5 if sample chosen).");
        System.out.println("  --sample-last <N|N%>   Verify last N rows or N% percentage of total rows (ordered by descending RRN).");
        System.out.println("  --sample-random <N|N%> Verify N random rows or N% percentage of total rows (using direct index lookups).");
        System.out.println("  --sample-file <path>   Verify specific rows matching keys listed in the CSV file (comma-separated keys).");
        System.out.println();
        // Primary Key Validation
        System.out.println("  --show-pks          Compare Primary Keys configurations (Incompatible with other main modes).");
        System.out.println("  --show-pks-full     Display detailed Primary Key lists and exit (Incompatible with other main modes).");
        System.out.println();
        // Replication & RRN Sync Checks
        System.out.println("  --rrn               Compare physical Max RRNs, active/deleted rows, and REUSEDLT settings.");
        System.out.println("  --rrn-only          Only check tables using RRN as primary key (Must be used with --rrn).");
        System.out.println("  --seq               Compare replication sequence logs (Current Seq, Meta Checkpoint, Last Record Seq).");
        System.out.println();
        // Schema Definitions
        System.out.println("  --meta-source       Compare metadata schema vs actual AS400 columns (Incompatible with other main modes).");
        System.out.println("  --from-file <path>  Force loading metadata from the specified XML file path.");
        System.out.println();
        // Logging & Details
        System.out.println("  --verbose           Enable detailed output (Only supported with --meta-source or sample verification modes).");
        System.out.println("  --debug             Enable detailed debug logging (exception traces, SQL queries, etc.).");
        System.out.println("  --log-file <path>   Redirect/copy console output to the specified log file.");
        System.out.println();
        // Utilities
        System.out.println("  --table <name>      Filter checks to run on a single table only (e.g. CUSTOMERS).");
        System.out.println("  --split-threads <n> Split verification of a single table across n parallel threads (default: 10).");
        System.out.println("  --count, --show-count   Compare row counts (Incompatible with other main modes).");
        System.out.println("  --encrypt           Start the interactive password encryption utility.");
        System.out.println("  --test-connection   Test all database and metadata connections and exit.");
        System.out.println("  --help, -h          Show this help screen.");
        System.out.println();
        System.out.println("Arguments:");
        System.out.println("  configPath          Path to config JSON file (default: db_config.json).");
    }

    private static void encryptUtility() {
        Console console = System.console();
        if (console == null) {
            System.out.println("Error: Console not available for secure encryption.");
            return;
        }

        System.out.println("Select the field you want to encrypt in db_config.json:");
        System.out.println("1. AS400 Source Password");
        System.out.println("2. Target MSSQL Connection Password");
        System.out.println("3. Metadata MSSQL Connection Password");
        System.out.print("Enter choice (1, 2 or 3): ");
        String choice = console.readLine().trim();

        if (!choice.equals("1") && !choice.equals("2") && !choice.equals("3")) {
            System.out.println("Invalid choice. Exiting.");
            return;
        }

        String rawValueToEncrypt = "";
        char[] passArray = console.readPassword("Enter password: ");
        rawValueToEncrypt = new String(passArray);

        if (rawValueToEncrypt.trim().isEmpty()) {
            System.out.println("Error: Password cannot be empty.");
            return;
        }

        try {
            Cipher cipher = Cipher.getInstance("AES");
            Key key = new SecretKeySpec(KEY_VAL, "AES");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] encBytes = cipher.doFinal(rawValueToEncrypt.getBytes("UTF-8"));
            String encToken = "ENC:" + Base64.getEncoder().encodeToString(encBytes);
            System.out.println("\nGenerated Token:");
            System.out.println(encToken);

            System.out.print("\nDo you want to overwrite this password in db_config.json? (Y/N): ");
            String confirm = console.readLine().trim();
            if (confirm.equalsIgnoreCase("Y")) {
                File configFile = new File("db_config.json");
                if (configFile.exists()) {
                    List<String> lines = Files.readAllLines(Paths.get("db_config.json"));
                    List<String> updatedLines = new ArrayList<>();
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
                        
                        if (choice.equals("3") && trimmed.startsWith("\"MssqlConnectionString\"") && currentSection.equals("Metadata")) {
                            // Replace Password=[^;]+ with Password=encToken
                            String updatedLine = line.replaceAll("(?i)password=[^;\"]+", "Password=" + encToken);
                            updatedLines.add(updatedLine);
                        } else if (trimmed.startsWith("\"Password\"") && 
                                   ((choice.equals("1") && currentSection.equals("AS400")) || 
                                    (choice.equals("2") && currentSection.equals("TargetMSSQL")))) {
                            String updatedLine = line.replaceAll("\":\\s*\"[^\"]*\"", "\": \"" + encToken + "\"");
                            updatedLines.add(updatedLine);
                        } else {
                            updatedLines.add(line);
                        }
                    }
                    Files.write(Paths.get("db_config.json"), updatedLines);
                    System.out.println("db_config.json successfully updated!");
                } else {
                    System.out.println("Error: db_config.json file not found.");
                }
            } else {
                System.out.println("Skipped updating db_config.json.");
            }
        } catch (Exception e) {
            System.out.println("Operation failed: " + e.getMessage());
        }
    }

    private static String getSafeString(ResultSet rs, String colName) throws Exception {
        String val = rs.getString(colName);
        return val == null ? "" : val.trim();
    }

    private static String getSafeString(ResultSet rs, int colIdx) throws Exception {
        String val = rs.getString(colIdx);
        return val == null ? "" : val.trim();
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
            System.out.println("Warning: Decryption failed. Using raw password. Error: " + e.getMessage());
            return input;
        }
    }

    private static boolean isTypeCompatible(String metaType, String dbType) {
        if (metaType == null || dbType == null) return false;
        String m = metaType.trim().toLowerCase();
        String d = dbType.trim().toLowerCase();
        
        if (m.equals(d)) return true;
        
        // Normalize integers
        if ((m.equals("int") || m.equals("integer")) && (d.equals("int") || d.equals("integer") || d.equals("numeric") || d.equals("decimal"))) return true;
        
        // Normalize chars
        if ((m.equals("char") || m.equals("character")) && (d.equals("char") || d.equals("character"))) return true;
        if (m.contains("char") && d.contains("char")) return true;
        
        // Normalize timestamps
        if ((m.equals("timestamp") || m.equals("datetime") || m.equals("timestmp")) && (d.equals("timestamp") || d.equals("datetime") || d.equals("timestmp"))) return true;

        // Decimal and numeric
        if ((m.equals("decimal") || m.equals("numeric")) && (d.equals("decimal") || d.equals("numeric") || d.equals("double") || d.equals("float"))) return true;

        if (m.contains(d) || d.contains(m)) return true;
        
        return false;
    }

    private static int resolveSampleSize(String sampleStr, long totalCount, int defaultVal) {
        if (sampleStr == null) return 0;
        sampleStr = sampleStr.trim();
        if (sampleStr.isEmpty()) return 0;
        try {
            if (sampleStr.endsWith("%")) {
                double percent = Double.parseDouble(sampleStr.substring(0, sampleStr.length() - 1)) / 100.0;
                int resolved = (int) Math.round(totalCount * percent);
                return Math.max(1, resolved); // at least 1 row if percentage > 0%
            } else {
                return Integer.parseInt(sampleStr);
            }
        } catch (Exception e) {
            return defaultVal;
        }
    }

    private static List<String[]> readCsvFile(String path) {
        List<String[]> lines = new ArrayList<>();
        try {
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(path));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty() || line.trim().startsWith("#")) continue;
                String[] parts = line.split(",");
                for (int i = 0; i < parts.length; i++) {
                    parts[i] = parts[i].trim();
                }
                lines.add(parts);
            }
            reader.close();
        } catch (Exception e) {
            System.out.println("Warning: Failed to read PK sample file: " + e.getMessage());
        }
        return lines;
    }

    private static void testConnections(String as400Host, String as400User, String as400Pass,
                                        String metaType, String xmlPath, String sqlCePath, String mssqlConnStr,
                                        String tgHost, String tgDb, String tgUser, String tgPass, boolean debug) {
        System.out.println("========================================================================");
        System.out.println("TESTING DATABASE CONNECTIONS");
        System.out.println("========================================================================");

        // 1. Test Metadata Connection
        System.out.println("\n[1/3] Testing Metadata connection (" + metaType + ")...");
        boolean metaOk = false;
        try {
            if (metaType.equalsIgnoreCase("XML")) {
                File f = new File(xmlPath);
                if (!f.exists()) {
                    throw new Exception("XML file not found: " + f.getAbsolutePath());
                }
                if (!f.canRead()) {
                    throw new Exception("XML file cannot be read: " + f.getAbsolutePath());
                }
                // Try parsing it
                DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
                DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
                Document doc = dBuilder.parse(f);
                doc.getDocumentElement().normalize();
                
                System.out.println("  -> SUCCESS: Metadata XML file loaded and parsed successfully.");
                System.out.println("  -> File Size: " + f.length() + " bytes");
                
                // Print connections defined in XML
                NodeList connNodes = doc.getElementsByTagName("DBMMConnections");
                System.out.println("  -> Connections found in XML:");
                for (int i = 0; i < connNodes.getLength(); i++) {
                    Element connEl = (Element) connNodes.item(i);
                    String cid = connEl.getElementsByTagName("ConnectionID").item(0).getTextContent().trim();
                    String name = connEl.getElementsByTagName("Name").item(0).getTextContent().trim();
                    String isSrc = connEl.getElementsByTagName("IsSource").item(0).getTextContent().trim();
                    String type = connEl.getElementsByTagName("Type").item(0).getTextContent().trim();
                    System.out.printf("     - ConnectionID %s: Name='%s', IsSource='%s', Type='%s'\n", cid, name, isSrc, type);
                }
                metaOk = true;
            } else if (metaType.equalsIgnoreCase("MSSQL")) {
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
                Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
                Connection conn = DriverManager.getConnection(jdbcUrl);
                System.out.println("  -> SUCCESS: Connected to Metadata MSSQL database successfully.");
                
                // Query connections
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT ConnectionID, Name, IsSource, Type FROM DBMMConnections");
                System.out.println("  -> Connections found in Metadata DB:");
                while (rs.next()) {
                    System.out.printf("     - ConnectionID %s: Name='%s', IsSource='%s', Type='%s'\n",
                            rs.getString("ConnectionID"), rs.getString("Name"), rs.getString("IsSource"), rs.getString("Type"));
                }
                rs.close();
                stmt.close();
                conn.close();
                metaOk = true;
            } else if (metaType.equalsIgnoreCase("SQLCE")) {
                File f = new File(sqlCePath);
                if (!f.exists()) {
                    throw new Exception("SQLCE SDF file not found: " + f.getAbsolutePath());
                }
                System.out.println("  -> SQLCE SDF file exists: " + f.getAbsolutePath());
                
                // Spawn PowerShell to test connection and list connections
                String escapedSqlCePath = sqlCePath.replace("'", "''");
                File folder = f.getParentFile();
                File dllFile = new File(folder, "System.Data.SqlServerCe.dll");
                if (!dllFile.exists()) {
                    dllFile = new File(folder.getParentFile(), "SQLServerCe\\System.Data.SqlServerCe.dll");
                }
                String escapedDllPath = dllFile.getAbsolutePath().replace("'", "''");

                String psCommand = 
                    "[System.Reflection.Assembly]::LoadFrom('" + escapedDllPath + "') | Out-Null; " +
                    "$conn = New-Object System.Data.SqlServerCe.SqlCeConnection('Data Source=" + escapedSqlCePath + "'); " +
                    "$conn.Open(); " +
                    "Write-Host '  -> SUCCESS: Opened SQL Server CE connection successfully.'; " +
                    "$cmd = $conn.CreateCommand(); " +
                    "$cmd.CommandText = 'SELECT ConnectionID, Name, IsSource, Type FROM DBMMConnections'; " +
                    "$reader = $cmd.ExecuteReader(); " +
                    "Write-Host '  -> Connections found in Metadata SQLCE DB:'; " +
                    "while ($reader.Read()) { " +
                    "  Write-Host ('     - ConnectionID ' + $reader['ConnectionID'].ToString().Trim() + ': Name=''' + $reader['Name'].ToString().Trim() + ''', IsSource=''' + $reader['IsSource'].ToString().Trim() + ''', Type=''' + $reader['Type'].ToString().Trim() + '''') " +
                    "}; " +
                    "$reader.Close(); " +
                    "$conn.Close();";

                ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-ExecutionPolicy", "Bypass", "-Command", psCommand);
                pb.redirectErrorStream(true);
                Process process = pb.start();
                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);
                }
                process.waitFor();
                metaOk = true;
            }
        } catch (Exception e) {
            System.out.println("  -> FAILED: Metadata connection test failed: " + e.getMessage());
            if (debug) e.printStackTrace(System.out);
        }

        // 2. Test AS400 Connection
        System.out.println("\n[2/3] Testing AS400 source connection (Host: " + as400Host + ", User: " + as400User + ")...");
        boolean as400Ok = false;
        try {
            if (as400Host == null || as400Host.isEmpty()) {
                throw new Exception("AS400 Host is not configured.");
            }
            Class.forName("com.ibm.as400.access.AS400JDBCDriver");
            Connection conn = DriverManager.getConnection("jdbc:as400://" + as400Host + ";prompt=false", as400User, as400Pass);
            System.out.println("  -> SUCCESS: Connected to AS400 database successfully.");
            conn.close();
            as400Ok = true;
        } catch (Exception e) {
            System.out.println("  -> FAILED: AS400 connection test failed: " + e.getMessage());
            if (debug) e.printStackTrace(System.out);
        }

        // 3. Test Target SQL Server Connection
        System.out.println("\n[3/3] Testing Target SQL Server connection (Host: " + tgHost + ", DB: " + tgDb + ", User: " + tgUser + ")...");
        boolean tgOk = false;
        try {
            if (tgHost == null || tgHost.isEmpty()) {
                throw new Exception("Target SQL Server Host is not configured.");
            }
            String jdbcUrl = "jdbc:sqlserver://" + tgHost + ";databaseName=" + tgDb + ";user=" + tgUser + ";password=" + tgPass + ";encrypt=false;trustServerCertificate=true;";
            Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
            Connection conn = DriverManager.getConnection(jdbcUrl);
            System.out.println("  -> SUCCESS: Connected to Target SQL Server database successfully.");
            conn.close();
            tgOk = true;
        } catch (Exception e) {
            System.out.println("  -> FAILED: Target SQL Server connection test failed: " + e.getMessage());
            if (debug) e.printStackTrace(System.out);
        }

        System.out.println("\n========================================================================");
        System.out.println("CONNECTION TEST SUMMARY");
        System.out.println("------------------------------------------------------------------------");
        System.out.println("Metadata Database Connection: " + (metaOk ? "OK" : "FAILED"));
        System.out.println("AS400 Source Connection:      " + (as400Ok ? "OK" : "FAILED"));
        System.out.println("Target MSSQL Connection:      " + (tgOk ? "OK" : "FAILED"));
        System.out.println("========================================================================");
    }
}
