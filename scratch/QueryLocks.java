package scratch;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;

public class QueryLocks {
    public static void main(String[] args) throws Exception {
        Class.forName("com.ibm.as400.access.AS400JDBCDriver");
        Connection conn = DriverManager.getConnection("jdbc:as400://161.82.146.249;prompt=false", "user001", "pwdN03xpr");
        Statement stmt = conn.createStatement();
        
        System.out.println("--- OBJECT LOCKS ON CHDRPF50 ---");
        try {
            ResultSet rs = stmt.executeQuery(
                "SELECT OBJECT_SCHEMA, OBJECT_NAME, SQL_OBJECT_TYPE, LOCK_STATE, LOCK_STATUS, JOB_NAME " +
                "FROM QSYS2.OBJECT_LOCK_INFO " +
                "WHERE OBJECT_SCHEMA = 'TBLIBTST' AND OBJECT_NAME = 'CHDRPF50'"
            );
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                System.out.print(meta.getColumnName(i) + " | ");
            }
            System.out.println("\n------------------------------------");
            while (rs.next()) {
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    System.out.print(rs.getString(i) + " | ");
                }
                System.out.println();
            }
            rs.close();
        } catch (Exception e) {
            System.out.println("Error querying object locks: " + e.getMessage());
        }

        System.out.println("\n--- RECORD LOCKS ON CHDRPF50 ---");
        try {
            ResultSet rs = stmt.executeQuery(
                "SELECT TABLE_SCHEMA, TABLE_NAME, RELATIVE_RECORD_NUMBER, LOCK_STATE, LOCK_STATUS, JOB_NAME " +
                "FROM QSYS2.RECORD_LOCK_INFO " +
                "WHERE TABLE_SCHEMA = 'TBLIBTST' AND TABLE_NAME = 'CHDRPF50'"
            );
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                System.out.print(meta.getColumnName(i) + " | ");
            }
            System.out.println("\n------------------------------------");
            while (rs.next()) {
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    System.out.print(rs.getString(i) + " | ");
                }
                System.out.println();
            }
            rs.close();
        } catch (Exception e) {
            System.out.println("Error querying record locks: " + e.getMessage());
        }

        stmt.close();
        conn.close();
    }
}
