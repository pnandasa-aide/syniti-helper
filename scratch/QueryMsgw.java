package scratch;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;

public class QueryMsgw {
    public static void main(String[] args) throws Exception {
        Class.forName("com.ibm.as400.access.AS400JDBCDriver");
        Connection conn = DriverManager.getConnection("jdbc:as400://161.82.146.249;prompt=false", "user001", "pwdN03xpr");
        Statement stmt = conn.createStatement();
        
        System.out.println("--- JOBS IN MSGW (MESSAGE WAIT) STATUS ---");
        try {
            ResultSet rs = stmt.executeQuery(
                "SELECT JOB_NAME, JOB_STATUS, AUTHORIZATION_NAME, CPU_TIME " +
                "FROM TABLE(QSYS2.ACTIVE_JOB_INFO('NO', '', '', '', 'NONE')) A " +
                "WHERE JOB_STATUS = 'MSGW'"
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
            System.out.println("Error querying active jobs: " + e.getMessage());
        }

        stmt.close();
        conn.close();
    }
}
