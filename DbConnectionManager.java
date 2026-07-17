import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.regex.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.security.Key;

public class DbConnectionManager {
    private static final byte[] KEY_VAL = new byte[] {
        'S', 'y', 'n', 'i', 't', 'i', 'V', 'e', 'r', 'i', 'f', 'y', 'K', 'e', 'y', '1'
    };

    private static Map<String, String> configMap = new HashMap<>();

    public static Map<String, String> getConfig() {
        return configMap;
    }

    public static void loadConfig(String configPath) {
        configMap.clear();
        try {
            File configFile = new File(configPath);
            if (!configFile.exists()) {
                System.out.println("Configuration file " + configPath + " not found.");
                return;
            }
            List<String> lines = Files.readAllLines(Paths.get(configPath));
            String currentSection = "";
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.startsWith("\"AS400\"") || trimmed.startsWith("\"Source\"")) {
                    currentSection = "Source";
                } else if (trimmed.startsWith("\"Metadata\"")) {
                    currentSection = "Metadata";
                } else if (trimmed.startsWith("\"TargetMSSQL\"") || trimmed.startsWith("\"Target\"")) {
                    currentSection = "Target";
                }
                
                Pattern p = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"");
                Matcher m = p.matcher(trimmed);
                if (m.find()) {
                    String key = m.group(1);
                    String value = m.group(2);
                    configMap.put(currentSection + "." + key, value);
                    // Flat/legacy compatibility
                    if (!configMap.containsKey(key)) {
                        configMap.put(key, value);
                    }
                }
            }
        } catch (Exception e) {
            System.out.println("Error reading config file: " + e.getMessage());
        }
    }

    public static String decryptPassword(String input) {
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

    public static String encryptPassword(String input) {
        try {
            Cipher cipher = Cipher.getInstance("AES");
            Key key = new SecretKeySpec(KEY_VAL, "AES");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] encryptedBytes = cipher.doFinal(input.getBytes("UTF-8"));
            return "ENC:" + Base64.getEncoder().encodeToString(encryptedBytes);
        } catch (Exception e) {
            return input;
        }
    }

    public static String getSourceType() {
        String type = configMap.get("Source.Type");
        if (type == null) type = configMap.get("AS400.Type");
        if (type == null) {
            if (configMap.containsKey("Source.Host") || configMap.containsKey("AS400.Host")) {
                type = "AS400";
            } else {
                type = "MSSQL";
            }
        }
        return type.trim().toUpperCase();
    }

    public static String getTargetType() {
        String type = configMap.get("Target.Type");
        if (type == null) type = configMap.get("TargetMSSQL.Type");
        if (type == null) {
            if (configMap.containsKey("Target.Host") || configMap.containsKey("TargetMSSQL.Host")) {
                type = "MSSQL";
            } else {
                type = "MSSQL";
            }
        }
        return type.trim().toUpperCase();
    }

    public static String getDefaultDriverClass(String type) {
        switch (type.toUpperCase()) {
            case "AS400": return "com.ibm.as400.access.AS400JDBCDriver";
            case "MSSQL": return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            case "ORACLE": return "oracle.jdbc.OracleDriver";
            case "POSTGRESQL":
            case "POSTGRES": return "org.postgresql.Driver";
            case "MYSQL": return "com.mysql.cj.jdbc.Driver";
            default: return "";
        }
    }

    public static String getDefaultJdbcUrl(String type, String host, String port, String database) {
        if (port == null) port = "";
        if (database == null) database = "";
        switch (type.toUpperCase()) {
            case "AS400":
                return "jdbc:as400://" + host + ";prompt=false";
            case "MSSQL":
                return "jdbc:sqlserver://" + host + (port.isEmpty() ? "" : ":" + port) + ";databaseName=" + database + ";encrypt=false;trustServerCertificate=true;";
            case "ORACLE":
                return "jdbc:oracle:thin:@" + host + ":" + (port.isEmpty() ? "1521" : port) + ":" + database;
            case "POSTGRESQL":
            case "POSTGRES":
                return "jdbc:postgresql://" + host + ":" + (port.isEmpty() ? "5432" : port) + "/" + database;
            case "MYSQL":
                return "jdbc:mysql://" + host + ":" + (port.isEmpty() ? "3306" : port) + "/" + database;
            default:
                return "";
        }
    }

    public static Connection getSourceConnection() throws Exception {
        String type = getSourceType();
        String host = configMap.get("Source.Host");
        if (host == null) host = configMap.get("AS400.Host");
        String port = configMap.getOrDefault("Source.Port", "");
        String db = configMap.getOrDefault("Source.Database", "");
        String user = configMap.get("Source.User");
        if (user == null) user = configMap.get("AS400.User");
        String pass = decryptPassword(configMap.containsKey("Source.Password") ? configMap.get("Source.Password") : configMap.get("AS400.Password"));

        String driverClass = configMap.getOrDefault("Source.DriverClass", getDefaultDriverClass(type));
        String jdbcUrl = configMap.getOrDefault("Source.JdbcUrl", getDefaultJdbcUrl(type, host, port, db));

        if (driverClass != null && !driverClass.isEmpty()) {
            Class.forName(driverClass);
        }
        if (user != null && !user.isEmpty()) {
            return DriverManager.getConnection(jdbcUrl, user, pass);
        } else {
            return DriverManager.getConnection(jdbcUrl);
        }
    }

    public static Connection getTargetConnection() throws Exception {
        String type = getTargetType();
        String host = configMap.get("Target.Host");
        if (host == null) host = configMap.get("TargetMSSQL.Host");
        String port = configMap.getOrDefault("Target.Port", "");
        String db = configMap.get("Target.Database");
        if (db == null) db = configMap.get("TargetMSSQL.Database");
        String user = configMap.get("Target.User");
        if (user == null) user = configMap.get("TargetMSSQL.User");
        String pass = decryptPassword(configMap.containsKey("Target.Password") ? configMap.get("Target.Password") : configMap.get("TargetMSSQL.Password"));

        String driverClass = configMap.getOrDefault("Target.DriverClass", getDefaultDriverClass(type));
        String jdbcUrl = configMap.getOrDefault("Target.JdbcUrl", getDefaultJdbcUrl(type, host, port, db));

        if (driverClass != null && !driverClass.isEmpty()) {
            Class.forName(driverClass);
        }
        if (user != null && !user.isEmpty()) {
            return DriverManager.getConnection(jdbcUrl, user, pass);
        } else {
            return DriverManager.getConnection(jdbcUrl);
        }
    }

    public static String getTargetConnectionString() {
        String type = getTargetType();
        String host = configMap.get("Target.Host");
        if (host == null) host = configMap.get("TargetMSSQL.Host");
        String port = configMap.getOrDefault("Target.Port", "");
        String db = configMap.get("Target.Database");
        if (db == null) db = configMap.get("TargetMSSQL.Database");
        
        return configMap.getOrDefault("Target.JdbcUrl", getDefaultJdbcUrl(type, host, port, db));
    }
}
