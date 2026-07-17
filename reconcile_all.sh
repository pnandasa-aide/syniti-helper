#!/bin/bash
# reconcile_all.sh - Reconcile all target tables against source AS400 tables

# Define source and target mappings explicitly
declare -A TABLE_PAIRS=(
  ["TBLIBTST.CUSTOMERS"]="synitidb.dbo.CUSTOMERS"
  ["TBLIBTST.CHDRPF50"]="synitidb.dbo.CHDRPF50"
  ["TBLIBTST.DEMOTABLETEST_2"]="synitidb.dbo.DEMOTABLETEST_2"
  ["TBLIBTST.DEMOTABLETEST_3"]="synitidb.dbo.DEMOTABLETEST_3"
  ["TBLIBTST.DEMOTABLETEST_4"]="synitidb.dbo.DEMOTABLETEST_4"
)

# Reconcile each table sequentially
for SRC in "TBLIBTST.CUSTOMERS" "TBLIBTST.CHDRPF50" "TBLIBTST.DEMOTABLETEST_2" "TBLIBTST.DEMOTABLETEST_3" "TBLIBTST.DEMOTABLETEST_4"; do
  TGT="${TABLE_PAIRS[$SRC]}"
  echo "========================================="
  echo "Reconciling: $SRC -> $TGT"
  echo "========================================="
  ./reconcile.sh "$SRC" "$TGT" --list-only
done
