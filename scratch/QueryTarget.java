package scratch;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

public class QueryTarget {
    public static void main(String[] args) throws Exception {
        Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        Connection conn = DriverManager.getConnection(
            "jdbc:sqlserver://192.168.13.226;databaseName=synitidb;encrypt=false", 
            "sa", "P@ssw0rd"
        );
        Statement stmt = conn.createStatement();
        int restored = stmt.executeUpdate(
            "UPDATE CHDRPF50_MULTI SET BILLFREQ = 'fQ' " +
            "WHERE CHDRCOY = 'I' AND CHDRNUM = 'MnItXhkb'"
        );
        System.out.println("Restored " + restored + " row(s) on Target back to BILLFREQ=fQ");
        stmt.close();
        conn.close();
    }
}
