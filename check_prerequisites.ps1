# PowerShell Script to Check Prerequisites for AS400 ODBC/OLEDB/.NET Connection on Windows
# Run this on your Windows Syniti Server to check available drivers and DSN configurations.

Write-Host "======================================================================="
Write-Host "AS400 DRIVER & DSN PRE-REQUISITE CHECK"
Write-Host "======================================================================="

# 1. Check for Installed ODBC Drivers in Registry
Write-Host "`n[1/3] Scanning registry for IBM i / DB2 ODBC Drivers..."
$odbcPaths = @(
    "HKLM:\SOFTWARE\ODBC\ODBCINST.INI\ODBC Drivers",
    "HKLM:\SOFTWARE\Wow6432Node\ODBC\ODBCINST.INI\ODBC Drivers" # 32-bit drivers
)

$ibmOdbcDrivers = @()
foreach ($path in $odbcPaths) {
    if (Test-Path $path) {
        $drivers = Get-ItemProperty -Path $path
        foreach ($name in $drivers.PSObject.Properties.Name) {
            if ($name -like "*iSeries*" -or $name -like "*IBM i*" -or $name -like "*DB2*") {
                $bitness = if ($path -like "*Wow6432Node*") { "32-bit" } else { "64-bit" }
                Write-Host "  -> FOUND ODBC Driver ($bitness): $name" -ForegroundColor Green
                $ibmOdbcDrivers += [PSCustomObject]@{ Bitness = $bitness; Name = $name }
            }
        }
    }
}

if ($ibmOdbcDrivers.Count -eq 0) {
    Write-Host "  -> NO IBM i / DB2 ODBC drivers found in registry." -ForegroundColor Yellow
}

# 2. Check for Configured ODBC DSNs (User and System)
Write-Host "`n[2/3] Checking configured System and User DSNs..."
$dsnPaths = @(
    @{ Path = "HKLM:\SOFTWARE\ODBC\ODBC.INI"; Scope = "System (64-bit)" },
    @{ Path = "HKLM:\SOFTWARE\Wow6432Node\ODBC\ODBC.INI"; Scope = "System (32-bit)" },
    @{ Path = "HKCU:\Software\ODBC\ODBC.INI"; Scope = "User" }
)

$foundDsns = @()
foreach ($dsn in $dsnPaths) {
    if (Test-Path $dsn.Path) {
        $keys = Get-ChildItem -Path $dsn.Path | Select-Object -ExpandProperty PSChildName
        foreach ($k in $keys) {
            if ($k -eq "ODBC Data Sources") { continue }
            $details = Get-ItemProperty -Path "$($dsn.Path)\$k" -ErrorAction SilentlyContinue
            if ($details -and $details.Driver) {
                # Check if it uses an IBM/DB2/iSeries driver
                if ($details.Driver -like "*iSeries*" -or $details.Driver -like "*cwbodbc*" -or $details.Driver -like "*db2*") {
                    Write-Host "  -> FOUND DSN [$($dsn.Scope)]: Name='$k', Driver='$($details.Driver)', System='$($details.System)'" -ForegroundColor Green
                    $foundDsns += [PSCustomObject]@{ Name = $k; Scope = $dsn.Scope; Driver = $details.Driver; System = $details.System }
                }
            }
        }
    }
}

if ($foundDsns.Count -eq 0) {
    Write-Host "  -> No IBM i DSNs configured." -ForegroundColor Yellow
}

# 3. Check for .NET Provider Registration in GAC/Machine Config
Write-Host "`n[3/3] Scanning for IBM DB2 / iSeries .NET Data Providers..."
try {
    # Check if we can load the IBM .NET Provider assembly from GAC
    # Standard IBM i Provider name: IBM.Data.DB2.iSeries
    [System.Reflection.Assembly]::LoadWithPartialName("IBM.Data.DB2.iSeries") | Out-Null
    Write-Host "  -> FOUND IBM.Data.DB2.iSeries .NET Provider in GAC." -ForegroundColor Green
} catch {
    Write-Host "  -> IBM.Data.DB2.iSeries .NET Provider not found in GAC." -ForegroundColor Gray
}

# 4. Generate Connection String Recommendations
Write-Host "`n======================================================================="
Write-Host "RECOMMENDED CONNECTION METHOD"
Write-Host "======================================================================="

if ($foundDsns.Count -gt 0) {
    $firstDsn = $foundDsns[0]
    Write-Host "Option A (Use Existing DSN):" -ForegroundColor Cyan
    Write-Host "  `$dsn = `"DSN=$($firstDsn.Name);Uid=YOUR_USER;Pwd=YOUR_PASSWORD;`""
} else {
    Write-Host "Option A (Use DSN):" -ForegroundColor Gray
    Write-Host "  No IBM i DSN configured. Set one up in Windows 'ODBC Data Source Administrator'."
}

if ($ibmOdbcDrivers.Count -gt 0) {
    $driverName = $ibmOdbcDrivers[0].Name
    Write-Host "`nOption B (DSN-less / Direct Connection):" -ForegroundColor Cyan
    Write-Host "  `$dsn = `"Driver={$driverName};System=161.82.146.249;Uid=YOUR_USER;Pwd=YOUR_PASSWORD;`""
} else {
    Write-Host "`nOption B (DSN-less):" -ForegroundColor Gray
    Write-Host "  No compatible ODBC drivers detected. Download 'IBM i Access Client Solutions' (ACS) package."
}
Write-Host "======================================================================="
