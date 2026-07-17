package scratch;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

public class QuerySource {
    public static void main(String[] args) throws Exception {
        Class.forName("com.ibm.as400.access.AS400JDBCDriver");
        Connection conn = DriverManager.getConnection("jdbc:as400://161.82.146.249;prompt=false", "user001", "pwdN03xpr");
        Statement stmt = conn.createStatement();
        
        ResultSet rs = stmt.executeQuery(
            "SELECT SERVUNIT FROM TBLIBTST.CHDRPF50 FETCH FIRST 5 ROWS ONLY"
        );
        System.out.println("SERVUNIT values:");
        while (rs.next()) {
            System.out.println("[" + rs.getString(1) + "]");
        }
        rs.close();
        stmt.close();
        conn.close();
    }
}
