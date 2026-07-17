#!/bin/bash
# zip_release.sh
# Run this script to package the necessary application files into a zip archive for deployment.

ZIP_FILE="syniti_release.zip"
rm -f "$ZIP_FILE"

echo "Creating zip package: $ZIP_FILE"
zip -r "$ZIP_FILE" \
    CheckMigrationSync.java \
    CheckMigrationSync.class \
    CheckMigrationSync\$ColMapping.class \
    CheckMigrationSync\$DualPrintStream.class \
    CheckMigrationSync\$PkMapping.class \
    CheckMigrationSync\$TableInfo.class \
    DbHelper.java \
    DbHelper.class \
    db_config.json \
    custom.security \
    run.ps1 \
    build.ps1 \
    run.sh \
    run_dbhelper.sh \
    run_dbhelper.ps1 \
    dbhelper_guide.md \
    lib/

echo "Package created successfully!"
