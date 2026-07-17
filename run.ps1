$JAVA_HOME="C:\Users\Administrator\SynitiVerify\jdk-21.0.11+10"
$MSSQL_JAR="lib\mssql-jdbc-13.4.0.jre11.jar"
if (-not (Test-Path $MSSQL_JAR)) {
    $MSSQL_JAR="sqljdbc_13.4.0.0_enu\sqljdbc_13.4\enu\jars\mssql-jdbc-13.4.0.jre11.jar"
}
& "$JAVA_HOME\bin\java.exe" "-Djava.security.properties=custom.security" -cp "lib\jt400.jar;$MSSQL_JAR;." CheckMigrationSync $args

