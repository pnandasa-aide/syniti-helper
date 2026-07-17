# Verify-JournalSync-Net.ps1
# PowerShell script using native IBM.Data.DB2.iSeries .NET Data Provider
# Run this with: PowerShell.exe -ExecutionPolicy Bypass -File .\Verify-JournalSync-Net.ps1

# Configurations
$xmlPath = "Metadata_20260702offline.xml"
$hostIP = "161.82.146.249"
$user = "user001"
$password = "pwdN03xpr"

# 1. Load the IBM iSeries .NET Provider Assembly
$assembly = $null
try {
    $assembly = [System.Reflection.Assembly]::LoadWithPartialName("IBM.Data.DB2.iSeries")
} catch {}

if ($assembly -eq $null) {
    # Search common directories for the DLL on disk
    $searchPaths = @(
        "C:\Program Files\Syniti",
        "C:\Program Files (x86)\Syniti",
        "C:\Program Files\DBMoto",
        "C:\Program Files (x86)\DBMoto",
        "C:\Program Files\IBM",
        "C:\Program Files (x86)\IBM"
    )
    
    foreach ($p in $searchPaths) {
        if (Test-Path $p) {
            $dllFile = Get-ChildItem -Path $p -Filter "IBM.Data.DB2.iSeries.dll" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($dllFile) {
                try {
                    $assembly = [System.Reflection.Assembly]::LoadFrom($dllFile.FullName)
                    Write-Host "Loaded assembly from disk: $($dllFile.FullName)" -ForegroundColor Green
                    break
                } catch {}
            }
        }
    }
}

if ($assembly -eq $null) {
    Write-Error "Could not load the IBM.Data.DB2.iSeries assembly from GAC or disk."
    Write-Host "Please locate 'IBM.Data.DB2.iSeries.dll' on your system and load it manually using:" -ForegroundColor Yellow
    Write-Host "  [System.Reflection.Assembly]::LoadFrom('C:\path\to\IBM.Data.DB2.iSeries.dll')" -ForegroundColor Cyan
    exit 1
}

# 2. Parse Metadata XML for Checkpoints
if (-not (Test-Path $xmlPath)) {
    Write-Error "Metadata XML file not found at: $xmlPath"
    exit 1
}

[xml]$doc = Get-Content $xmlPath
$checkpoints = @{}
$doc.SelectNodes("//DBMMReplStatuses") | ForEach-Object {
    $repId = $_.ReplicationID
    $txId = $_.TransactionID
    $props = $_.Properties
    
    # Extract Table/Journal from Properties string
    $jLib = ""
    $jName = ""
    $tbl = ""
    $props.Split(";") | ForEach-Object {
        if ($_ -match "JournalLibrary=(.*)") { $jLib = $Matches[1] }
        if ($_ -match "JournalName=(.*)") { $jName = $Matches[1] }
        if ($_ -match "SrcTableName=(.*)") { $tbl = $Matches[1] }
    }
    
    if ($tbl -ne "") {
        $checkpoints["$jLib.$tbl"] = @{
            RepID = $repId
            MetaSeq = $txId
            JournalLib = $jLib
            JournalName = $jName
            TableName = $tbl
        }
    }
}

# 3. Connect to AS400 via IBM iSeries .NET Provider
Write-Host "Connecting to AS400 ($hostIP)..."
$connString = "DataSource=$hostIP;UserID=$user;Password=$password;Naming=SQL;"
$conn = New-Object IBM.Data.DB2.iSeries.iDB2Connection($connString)

try {
    $conn.Open()
} catch {
    Write-Error "Failed to connect to AS400: $_"
    exit 1
}

Write-Host "`n======================================================================="
Write-Host "REPLICATION STATUS COMPARISON (Using Native .NET Provider)"
Write-Host "======================================================================="
Write-Host ("{0,-6} | {1,-28} | {2,-12} | {3,-12} | {4,-10}" -f "ReplID", "Table", "Metadata Seq", "Live Seq", "Diff")
Write-Host "-----------------------------------------------------------------------"

foreach ($key in $checkpoints.Keys) {
    $cp = $checkpoints[$key]
    $query = @"
SELECT JOURNAL_ENTRY_SEQUENCE_NUMBER 
FROM TABLE(QSYS2.DISPLAY_JOURNAL('$($cp.JournalLib)', '$($cp.JournalName)')) AS X 
WHERE OBJECT_NAME = '$($cp.TableName)' AND OBJECT_TYPE = '*FILE' 
ORDER BY JOURNAL_ENTRY_SEQUENCE_NUMBER DESC 
FETCH FIRST 1 ROW ONLY
"@
    
    try {
        $cmd = New-Object IBM.Data.DB2.iSeries.iDB2Command($query, $conn)
        $liveSeq = $cmd.ExecuteScalar()
        
        if ($liveSeq -eq $null) {
            $liveSeqStr = "N/A"
            $diffStr = "N/A"
        } else {
            $liveSeqStr = "$liveSeq"
            $diffStr = "$([int]$liveSeq - [int]$cp.MetaSeq)"
        }
    } catch {
        $liveSeqStr = "ERROR"
        $diffStr = "ERROR"
    }
    
    Write-Host ("{0,-6} | {1,-28} | {2,-12} | {3,-12} | {4,-10}" -f $cp.RepID, $key, $cp.MetaSeq, $liveSeqStr, $diffStr)
}

$conn.Close()
Write-Host "======================================================================="
