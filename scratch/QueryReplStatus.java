package scratch;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.FileReader;
import java.security.Key;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class QueryReplStatus {
    private static final byte[] KEY_VAL = new byte[] {
        'S', 'y', 'n', 'i', 't', 'i', 'V', 'e', 'r', 'i', 'f', 'y', 'K', 'e', 'y', '1'
    };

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
            System.out.println("Warning: Decryption failed. " + e.getMessage());
            return input;
        }
    }

    public static void main(String[] args) {
        try {
            // Read db_config.json
            StringBuilder sb = new StringBuilder();
            try (FileReader fr = new FileReader("db_config.json")) {
                int ch;
                while ((ch = fr.read()) != -1) {
                    sb.append((char) ch);
                }
            }
            String json = sb.toString();

            // Extract Metadata MssqlConnectionString
            Pattern p = Pattern.compile("\"MssqlConnectionString\"\\s*:\\s*\"([^\"]+)\"");
            Matcher m = p.matcher(json);
            if (!m.find()) {
                System.out.println("Could not find MssqlConnectionString in db_config.json");
                return;
            }
            String connStr = m.group(1);

            // Parse connection string
            String host = "localhost", db = "", u = "", passEnc = "";
            for (String part : connStr.split(";")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2) {
                    String k = kv[0].trim().toLowerCase();
                    String v = kv[1].trim();
                    if (k.equals("server")) host = v;
                    else if (k.equals("database")) db = v;
                    else if (k.equals("user id") || k.equals("user")) u = v;
                    else if (k.equals("password") || k.equals("pwd")) passEnc = v;
                }
            }

            String decryptedPass = decryptPassword(passEnc);
            String jdbcUrl = "jdbc:sqlserver://" + host + ";databaseName=" + db + ";user=" + u + ";password=" + decryptedPass + ";encrypt=false;trustServerCertificate=true;";

            System.out.println("Connecting to metadata database at " + host + "...");
            Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
            try (Connection conn = DriverManager.getConnection(jdbcUrl);
                 Statement stmt = conn.createStatement()) {
                
                System.out.println("Querying status of replications...");
                String query = "SELECT R.ReplicationID, R.ReplStatus, T_src.Name AS SrcTable, T_trg.Name AS TrgTable " +
                               "FROM DBMMReplications R " +
                               "INNER JOIN DBMMTables T_src ON R.SrcTableID = T_src.TableID " +
                               "INNER JOIN DBMMTables T_trg ON R.TrgTableID = T_trg.TableID " +
                               "WHERE T_src.Name = 'SCEXPF'";
                
                try (ResultSet rs = stmt.executeQuery(query)) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        String rid = rs.getString("ReplicationID");
                        int status = rs.getInt("ReplStatus");
                        String src = rs.getString("SrcTable");
                        String trg = rs.getString("TrgTable");
                        System.out.printf("ReplicationID: %s | Source: %s | Target: %s | ReplStatus: %d\n",
                                rid, src, trg, status);
                    }
                    if (!found) {
                        System.out.println("No matching replications for SCEXPF found in database.");
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
