package scratch;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

public class QueryJournal {
    public static void main(String[] args) throws Exception {
        Class.forName("com.ibm.as400.access.AS400JDBCDriver");
        Connection conn = DriverManager.getConnection("jdbc:as400://161.82.146.249;prompt=false", "user001", "pwdN03xpr");

        Statement stmt = conn.createStatement();
        ResultSet rs = stmt.executeQuery(
            "SELECT COLUMN_NAME, IS_IDENTITY, IDENTITY_GENERATION FROM QSYS2.SYSCOLUMNS " +
            "WHERE TABLE_SCHEMA = 'TBLIBTST' AND TABLE_NAME = 'CUSTOMERS'"
        );
        System.out.println("Column Name          | Is Identity | Identity Gen");
        System.out.println("-------------------------------------------------");
        while (rs.next()) {
            System.out.printf("%-20s | %-11s | %-12s\n", rs.getString(1), rs.getString(2), rs.getString(3));
        }
        rs.close();
        stmt.close();
        conn.close();
    }
}
