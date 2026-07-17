# zip_release.ps1
# Run this script to package the necessary application files into a zip archive for deployment.

$zipPath = Join-Path $PSScriptRoot "syniti_release.zip"

if (Test-Path $zipPath) {
    Remove-Item $zipPath -Force
}

$filesToInclude = @(
    "CheckMigrationSync.java",
    "CheckMigrationSync.class",
    "CheckMigrationSync`$ColMapping.class",
    "CheckMigrationSync`$DualPrintStream.class",
    "CheckMigrationSync`$PkMapping.class",
    "CheckMigrationSync`$TableInfo.class",
    "DbHelper.java",
    "DbHelper.class",
    "db_config.json",
    "run.ps1",
    "build.ps1",
    "run_dbhelper.sh",
    "run_dbhelper.ps1",
    "dbhelper_guide.md",
    "lib"
)

$existingItems = @()
foreach ($file in $filesToInclude) {
    $fullPath = Join-Path $PSScriptRoot $file
    if (Test-Path $fullPath) {
        $existingItems += $fullPath
    }
}

Write-Host "Creating zip package at: $zipPath" -ForegroundColor Cyan
Compress-Archive -Path $existingItems -DestinationPath $zipPath -Force
Write-Host "Package created successfully!" -ForegroundColor Green
