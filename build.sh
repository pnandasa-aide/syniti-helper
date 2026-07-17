#!/bin/bash
# build.sh - Bash compile helper

MSSQL_JAR="lib/mssql-jdbc-13.4.0.jre11.jar"
if [ ! -f "$MSSQL_JAR" ]; then
    MSSQL_JAR="sqljdbc_13.4.0.0_enu/sqljdbc_13.4/enu/jars/mssql-jdbc-13.4.0.jre11.jar"
fi

javac -cp "lib/*:." DbConnectionManager.java CheckMigrationSync.java DbHelper.java ReconcileRrn.java VerifyJournalSync.java
