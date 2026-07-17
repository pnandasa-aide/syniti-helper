#!/bin/bash
# generate_discrepancies.sh - Introduce mock discrepancies on target MSSQL tables

TABLES=(
  "synitidb.dbo.CUSTOMERS"
  "synitidb.dbo.CHDRPF50"
  "synitidb.dbo.DEMOTABLETEST_2"
  "synitidb.dbo.DEMOTABLETEST_3"
  "synitidb.dbo.DEMOTABLETEST_4"
)

for TBL in "${TABLES[@]}"; do
  echo "========================================="
  echo "Generating discrepancies for $TBL"
  echo "========================================="
  # Insert 3 mock rows
  ./run_dbhelper.sh --mock-data "$TBL" --rows 3 --mssql-target --operation INSERT
  
  # Update 3 mock rows
  ./run_dbhelper.sh --mock-data "$TBL" --rows 3 --mssql-target --operation UPDATE
  
  # Delete 3 mock rows
  ./run_dbhelper.sh --mock-data "$TBL" --rows 3 --mssql-target --operation DELETE
done
