import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class VerifyJournalSync {

    static class Checkpoint {
        String repId;
        String metaSeq;
        String journalLib;
        String journalName;
        String tableName;
        String schemaName;
    }

    public static void main(String[] args) {
        String configPath = "db_config.json";
        if (args.length > 0) configPath = args[0];

        String sourceType = "XML";
        String xmlPath = "Metadata_20260702offline.xml";
        String sqlCePath = "C:\\Program Files\\Syniti\\Data Replication V9\\SQLServerCe\\metadata.sdf";
        String hostIP = "161.82.146.249";
        String user = "user001";
        String password = "pwdN03xpr";
        String mssqlConnStr = "";

        // 1. Load Configurations from db_config.json
        try {
            File configFile = new File(configPath);
            if (configFile.exists()) {
                String content = new String(Files.readAllBytes(Paths.get(configPath)));
                Pattern p = Pattern.compile("\"(\\w+)\"\\s*:\\s*\"([^\"]+)\"");
                Matcher m = p.matcher(content);
                Map<String, String> configMap = new HashMap<>();
                while (m.find()) {
                    configMap.put(m.group(1), m.group(2));
                }
                
                if (configMap.containsKey("Host")) hostIP = configMap.get("Host");
                if (configMap.containsKey("User")) user = configMap.get("User");
                if (configMap.containsKey("Password")) password = configMap.get("Password");
                if (configMap.containsKey("SourceType")) sourceType = configMap.get("SourceType").toUpperCase();
                if (configMap.containsKey("XmlPath")) xmlPath = configMap.get("XmlPath");
                if (configMap.containsKey("SqlCePath")) sqlCePath = configMap.get("SqlCePath");
                if (configMap.containsKey("MssqlConnectionString")) mssqlConnStr = configMap.get("MssqlConnectionString");
                
                System.out.println("Loaded configurations from: " + configPath);
            } else {
                System.out.println("Configuration file " + configPath + " not found, using defaults.");
            }
        } catch (Exception e) {
            System.out.println("Error reading config file: " + e.getMessage());
        }

        List<Checkpoint> checkpoints = new ArrayList<>();

        try {
            if (sourceType.equals("XML")) {
                // 2. Parse XML Metadata
                System.out.println("Reading checkpoints from XML: " + xmlPath);
                File xmlFile = new File(xmlPath);
                DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
                DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
                Document doc = dBuilder.parse(xmlFile);
                doc.getDocumentElement().normalize();

                // A. Collect Schemas
                Map<String, String> schemas = new HashMap<>();
                NodeList schemaNodes = doc.getElementsByTagName("DBMMSchemas");
                for (int i = 0; i < schemaNodes.getLength(); i++) {
                    Element el = (Element) schemaNodes.item(i);
                    String sid = el.getElementsByTagName("SchemaID").item(0).getTextContent();
                    String name = el.getElementsByTagName("Name").item(0).getTextContent();
                    schemas.put(sid, name.trim());
                }

                // B. Collect Tables
                Map<String, Map<String, String>> tables = new HashMap<>();
                NodeList tableNodes = doc.getElementsByTagName("DBMMTables");
                for (int i = 0; i < tableNodes.getLength(); i++) {
                    Element el = (Element) tableNodes.item(i);
                    String tid = el.getElementsByTagName("TableID").item(0).getTextContent();
                    String name = el.getElementsByTagName("Name").item(0).getTextContent();
                    String cid = el.getElementsByTagName("ConnectionID").item(0).getTextContent();
                    String sid = el.getElementsByTagName("SchemaID").item(0).getTextContent();
                    
                    Map<String, String> tblData = new HashMap<>();
                    tblData.put("name", name.trim());
                    tblData.put("connectionId", cid);
                    tblData.put("schemaId", sid);
                    tables.put(tid, tblData);
                }

                // C. Collect Replications
                Map<String, String> replications = new HashMap<>();
                NodeList repNodes = doc.getElementsByTagName("DBMMReplications");
                for (int i = 0; i < repNodes.getLength(); i++) {
                    Element el = (Element) repNodes.item(i);
                    String rid = el.getElementsByTagName("ReplicationID").item(0).getTextContent();
                    String srcTid = el.getElementsByTagName("SrcTableID").item(0).getTextContent();
                    replications.put(rid, srcTid);
                }

                // D. Collect Replication Statuses
                NodeList list = doc.getElementsByTagName("DBMMReplStatuses");
                for (int temp = 0; temp < list.getLength(); temp++) {
                    Element el = (Element) list.item(temp);
                    String repId = el.getElementsByTagName("ReplicationID").item(0).getTextContent();
                    String txId = el.getElementsByTagName("TransactionID").item(0).getTextContent();
                    String props = el.getElementsByTagName("Properties").item(0).getTextContent();

                    String srcTid = replications.get(repId);
                    if (srcTid != null) {
                        Map<String, String> tbl = tables.get(srcTid);
                        if (tbl != null) {
                            String tblName = tbl.get("name");
                            String schemaId = tbl.get("schemaId");
                            String schemaName = schemas.getOrDefault(schemaId, "UNKNOWN");

                            String jLib = schemaName;
                            String jName = "QSQJRN";
                            for (String part : props.split(";")) {
                                if (part.startsWith("JournalLibrary=")) jLib = part.substring(15).trim();
                                if (part.startsWith("JournalName=")) jName = part.substring(12).trim();
                            }

                            Checkpoint cp = new Checkpoint();
                            cp.repId = repId;
                            cp.metaSeq = txId;
                            cp.journalLib = jLib;
                            cp.journalName = jName;
                            cp.tableName = tblName;
                            cp.schemaName = schemaName;
                            checkpoints.add(cp);
                        }
                    }
                }
            } else if (sourceType.equals("SQLCE")) {
                // 2. Read from SQLCE via PowerShell Spawn (32-bit since SQLCE is 32-bit)
                System.out.println("Spawning PowerShell to read from SQL Server CE: " + sqlCePath);
                
                String escapedSqlCePath = sqlCePath.replace("'", "''");
                // Locate DLL next to SDF or in default path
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
                    "$cmd = $conn.CreateCommand(); " +
                    "$cmd.CommandText = 'SELECT RS.ReplicationID, T.Name AS TableName, S.Name AS SchemaName, RS.TransactionID, RS.Properties FROM DBMMReplStatuses RS INNER JOIN DBMMReplications R ON RS.ReplicationID = R.ReplicationID INNER JOIN DBMMTables T ON R.SrcTableID = T.TableID INNER JOIN DBMMSchemas S ON T.SchemaID = S.SchemaID WHERE T.ConnectionID = 1'; " +
                    "$reader = $cmd.ExecuteReader(); " +
                    "while ($reader.Read()) { " +
                    "  Write-Host ($reader['ReplicationID'].ToString() + '||' + $reader['TableName'].ToString().Trim() + '||' + $reader['SchemaName'].ToString().Trim() + '||' + $reader['TransactionID'].ToString() + '||' + $reader['Properties'].ToString()) " +
                    "}; " +
                    "$reader.Close(); " +
                    "$conn.Close();";

                // Execute system-default (64-bit) powershell
                ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe",
                    "-ExecutionPolicy", "Bypass",
                    "-Command", psCommand
                );
                pb.redirectErrorStream(true);
                Process process = pb.start();

                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("||")) {
                        String[] parts = line.split("\\|\\|");
                        if (parts.length >= 5) {
                            String repId = parts[0];
                            String tblName = parts[1];
                            String schemaName = parts[2];
                            String txId = parts[3];
                            String props = parts[4];

                            String jLib = schemaName;
                            String jName = "QSQJRN";
                            for (String part : props.split(";")) {
                                if (part.startsWith("JournalLibrary=")) jLib = part.substring(15).trim();
                                if (part.startsWith("JournalName=")) jName = part.substring(12).trim();
                            }

                            Checkpoint cp = new Checkpoint();
                            cp.repId = repId;
                            cp.metaSeq = txId;
                            cp.journalLib = jLib;
                            cp.journalName = jName;
                            cp.tableName = tblName;
                            cp.schemaName = schemaName;
                            checkpoints.add(cp);
                        }
                    } else if (line.contains("Error") || line.contains("Exception")) {
                        System.out.println("PowerShell Error: " + line);
                    }
                }
                process.waitFor();
            } else if (sourceType.equals("MSSQL")) {
                // 2. Read from MSSQL Metadata Database
                System.out.println("Reading checkpoints from MSSQL metadata database...");
                
                String jdbcUrl = mssqlConnStr;
                if (!jdbcUrl.startsWith("jdbc:sqlserver:")) {
                    String host = "localhost";
                    String db = "";
                    String u = "";
                    String p = "";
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
                
                String sqlQuery = "SELECT " +
                                  "    RS.ReplicationID, " +
                                  "    T.Name AS TableName, " +
                                  "    S.Name AS SchemaName, " +
                                  "    RS.TransactionID, " +
                                  "    RS.Properties " +
                                  "FROM DBMMReplStatuses RS " +
                                  "INNER JOIN DBMMReplications R ON RS.ReplicationID = R.ReplicationID " +
                                  "INNER JOIN DBMMTables T ON R.SrcTableID = T.TableID " +
                                  "INNER JOIN DBMMSchemas S ON T.SchemaID = S.SchemaID " +
                                  "WHERE T.ConnectionID = 1";
                                  
                PreparedStatement stmt = mssqlConn.prepareStatement(sqlQuery);
                ResultSet reader = stmt.executeQuery();
                while (reader.next()) {
                    String repId = reader.getString("ReplicationID");
                    String tblName = reader.getString("TableName").trim();
                    String schemaName = reader.getString("SchemaName").trim();
                    String txId = reader.getString("TransactionID");
                    String props = reader.getString("Properties");
                    
                    String jLib = schemaName;
                    String jName = "QSQJRN";
                    for (String part : props.split(";")) {
                        if (part.startsWith("JournalLibrary=")) jLib = part.substring(15).trim();
                        if (part.startsWith("JournalName=")) jName = part.substring(12).trim();
                    }
                    
                    Checkpoint cp = new Checkpoint();
                    cp.repId = repId;
                    cp.metaSeq = txId;
                    cp.journalLib = jLib;
                    cp.journalName = jName;
                    cp.tableName = tblName;
                    cp.schemaName = schemaName;
                    checkpoints.add(cp);
                }
                reader.close();
                stmt.close();
                mssqlConn.close();
            } else {
                System.out.println("SourceType '" + sourceType + "' is not supported (supported: XML, SQLCE, MSSQL).");
                return;
            }
        } catch (Exception e) {
            System.out.println("Failed to read metadata checkpoints: " + e.getMessage());
            e.printStackTrace();
            return;
        }

        if (checkpoints.isEmpty()) {
            System.out.println("No replication checkpoints found.");
            return;
        }

        try {
            // 3. Connect to AS400 via JDBC
            System.out.println("Connecting to AS400 (" + hostIP + ") via JDBC...");
            Class.forName("com.ibm.as400.access.AS400JDBCDriver");
            String url = "jdbc:as400://" + hostIP + ";prompt=false";
            Connection conn = DriverManager.getConnection(url, user, password);

            // Cache for attached receivers: "Lib.Jrn" -> "Receiver"
            Map<String, String> receiverCache = new HashMap<>();

            // 4. Query and Compare
            System.out.println("\n=====================================================================================================================");
            System.out.println("REPLICATION STATUS COMPARISON (Using jt400 JDBC)");
            System.out.println("=====================================================================================================================");
            System.out.printf("%-6s | %-32s | %-28s | %-12s | %-12s | %-10s\n", "ReplID", "Table", "Journal (Receiver)", "Metadata Seq", "Live Seq", "Diff");
            System.out.println("---------------------------------------------------------------------------------------------------------------------");

            for (Checkpoint cp : checkpoints) {
                // A. First resolve system short name from QSYS2.SYSTABLES
                String systemName = cp.tableName;
                String systemNameQuery = "SELECT SYSTEM_TABLE_NAME FROM QSYS2.SYSTABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?";
                PreparedStatement nameStmt = conn.prepareStatement(systemNameQuery);
                nameStmt.setString(1, cp.schemaName);
                nameStmt.setString(2, cp.tableName);
                ResultSet nameRs = nameStmt.executeQuery();
                if (nameRs.next()) {
                    String resolved = nameRs.getString(1);
                    if (resolved != null && !resolved.trim().isEmpty()) {
                        systemName = resolved.trim();
                    }
                }
                nameRs.close();
                nameStmt.close();

                // B. Resolve attached receiver for the journal (cache it to speed up)
                String cacheKey = cp.journalLib + "." + cp.journalName;
                String attachedReceiver = receiverCache.get(cacheKey);
                if (attachedReceiver == null) {
                    String rcvQuery = "SELECT JOURNAL_RECEIVER_NAME FROM QSYS2.JOURNAL_RECEIVER_INFO WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = ? AND JOURNAL_NAME = ?";
                    PreparedStatement rcvStmt = conn.prepareStatement(rcvQuery);
                    rcvStmt.setString(1, cp.journalLib);
                    rcvStmt.setString(2, cp.journalName);
                    ResultSet rcvRs = rcvStmt.executeQuery();
                    if (rcvRs.next()) {
                        attachedReceiver = rcvRs.getString(1);
                    }
                    rcvRs.close();
                    rcvStmt.close();
                    if (attachedReceiver == null) {
                        attachedReceiver = "UNKNOWN";
                    }
                    receiverCache.put(cacheKey, attachedReceiver.trim());
                }

                // C. Query DISPLAY_JOURNAL for sequence (restricted to current attached receiver for speed)
                String query = "SELECT SEQUENCE_NUMBER " +
                               "FROM TABLE(QSYS2.DISPLAY_JOURNAL(" +
                               "  JOURNAL_LIBRARY => ?, " +
                               "  JOURNAL_NAME => ?, " +
                               "  STARTING_RECEIVER_LIBRARY => ?, " +
                               "  STARTING_RECEIVER_NAME => ?" +
                               ")) AS X " +
                               "WHERE OBJECT LIKE ? " +
                               "ORDER BY SEQUENCE_NUMBER DESC " +
                               "FETCH FIRST 1 ROW ONLY";

                PreparedStatement pstmt = conn.prepareStatement(query);
                pstmt.setString(1, cp.journalLib);
                pstmt.setString(2, cp.journalName);
                pstmt.setString(3, cp.journalLib);
                pstmt.setString(4, attachedReceiver);
                pstmt.setString(5, "%" + systemName + "%");

                ResultSet rs = pstmt.executeQuery();
                String liveSeqStr = "N/A";
                String diffStr = "N/A";

                if (rs.next()) {
                    long liveSeq = rs.getLong(1);
                    liveSeqStr = String.valueOf(liveSeq);
                    try {
                        long metaSeq = Long.parseLong(cp.metaSeq);
                        diffStr = String.valueOf(liveSeq - metaSeq);
                    } catch (Exception e) {}
                }

                rs.close();
                pstmt.close();

                String journalDisplay = cp.journalLib + "." + cp.journalName + " (" + attachedReceiver + ")";

                System.out.printf("%-6s | %-32s | %-28s | %-12s | %-12s | %-10s\n", 
                                  cp.repId, cp.schemaName + "." + cp.tableName, journalDisplay, cp.metaSeq, liveSeqStr, diffStr);
            }

            conn.close();
            System.out.println("=====================================================================================================================");

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
