#!/bin/bash
# run_dbhelper.sh - Bash run helper for DbHelper

MSSQL_JAR="lib/mssql-jdbc-13.4.0.jre11.jar"
if [ ! -f "$MSSQL_JAR" ]; then
    MSSQL_JAR="sqljdbc_13.4.0.0_enu/sqljdbc_13.4/enu/jars/mssql-jdbc-13.4.0.jre11.jar"
fi

java -cp "lib/jt400.jar:$MSSQL_JAR:." DbHelper "$@"
