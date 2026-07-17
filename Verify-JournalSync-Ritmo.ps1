# Verify-JournalSync-Ritmo.ps1
# PowerShell script using Syniti's native Ritmo/i .NET Data Provider (Sql400.dll)
# Supports metadata from: XML file, SQL Server CE (.sdf), or Standard SQL Server (MSSQL).
# Run this with: PowerShell.exe -ExecutionPolicy Bypass -File .\Verify-JournalSync-Ritmo.ps1

# 1. Load Configurations from JSON file
$configPath = Join-Path $PSScriptRoot "db_config.json"
if (-not (Test-Path $configPath)) {
    Write-Error "Configuration file not found at: $configPath"
    exit 1
}

$config = Get-Content $configPath | ConvertFrom-Json
$hostIP = $config.AS400.Host
$user = $config.AS400.User
$password = $config.AS400.Password
$dllPath = $config.AS400.DriverPath
$sourceType = $config.Metadata.SourceType.ToUpper()

# 2. Load Ritmo/i Assembly
if (-not (Test-Path $dllPath)) {
    Write-Error "Ritmo/i DLL not found at: $dllPath"
    exit 1
}
try {
    [System.Reflection.Assembly]::LoadFrom($dllPath) | Out-Null
    Write-Host "Loaded Ritmo/i Provider successfully." -ForegroundColor Green
} catch {
    Write-Error "Failed to load Ritmo/i assembly from: $dllPath"
    exit 1
}

# 3. Retrieve Checkpoints based on SourceType
$checkpoints = @{}

if ($sourceType -eq "XML") {
    $xmlPath = Join-Path $PSScriptRoot $config.Metadata.XmlPath
    Write-Host "Reading checkpoints from XML: $xmlPath" -ForegroundColor Cyan
    if (-not (Test-Path $xmlPath)) {
        Write-Error "Metadata XML file not found at: $xmlPath"
        exit 1
    }
    
    [xml]$doc = Get-Content $xmlPath
    $doc.SelectNodes("//DBMMReplStatuses") | ForEach-Object {
        $repId = $_.ReplicationID
        $txId = $_.TransactionID
        $props = $_.Properties
        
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
}
elseif ($sourceType -eq "SQLCE" -or $sourceType -eq "MSSQL") {
    $sqlQuery = @"
SELECT 
    RS.ReplicationID,
    T.Name AS TableName,
    S.Name AS SchemaName,
    RS.TransactionID,
    RS.Properties
FROM DBMMReplStatuses RS
INNER JOIN DBMMReplications R ON RS.ReplicationID = R.ReplicationID
INNER JOIN DBMMTables T ON R.SrcTableID = T.TableID
INNER JOIN DBMMSchemas S ON T.SchemaID = S.SchemaID
WHERE T.ConnectionID = 1
"@

    $dbConn = $null
    if ($sourceType -eq "SQLCE") {
        $sdfPath = $config.Metadata.SqlCePath
        Write-Host "Reading checkpoints from SQL Server CE: $sdfPath" -ForegroundColor Cyan
        if (-not (Test-Path $sdfPath)) {
            Write-Error "SQL Server CE database file not found at: $sdfPath"
            exit 1
        }
        
        # Load SQL Server CE Provider
        $ceDllDir = Split-Path $dllPath
        $ceDllPath = Join-Path (Split-Path $sdfPath) "System.Data.SqlServerCe.dll"
        if (-not (Test-Path $ceDllPath)) {
            $ceDllPath = Join-Path (Split-Path (Split-Path $dllPath)) "SQLServerCe\System.Data.SqlServerCe.dll"
        }
        
        try {
            [System.Reflection.Assembly]::LoadFrom($ceDllPath) | Out-Null
            $dbConn = New-Object System.Data.SqlServerCe.SqlCeConnection("Data Source=$sdfPath")
        } catch {
            Write-Error "Failed to load System.Data.SqlServerCe.dll or establish CE connection: $_"
            exit 1
        }
    }
    else {
        # MSSQL
        $connStr = $config.Metadata.MssqlConnectionString
        Write-Host "Reading checkpoints from MSSQL Server..." -ForegroundColor Cyan
        $dbConn = New-Object System.Data.SqlClient.SqlConnection($connStr)
    }

    try {
        $dbConn.Open()
        
        $cmd = $dbConn.CreateCommand()
        $cmd.CommandText = $sqlQuery
        $reader = $cmd.ExecuteReader()
        
        while ($reader.Read()) {
            $repId = $reader["ReplicationID"].ToString()
            $tbl = $reader["TableName"].ToString().Trim()
            $schema = $reader["SchemaName"].ToString().Trim()
            $txId = $reader["TransactionID"].ToString()
            $props = $reader["Properties"].ToString()
            
            $jLib = $schema
            $jName = "QSQJRN"
            $props.Split(";") | ForEach-Object {
                if ($_ -match "JournalLibrary=(.*)") { $jLib = $Matches[1].Trim() }
                if ($_ -match "JournalName=(.*)") { $jName = $Matches[1].Trim() }
            }
            
            $checkpoints["$jLib.$tbl"] = @{
                RepID = $repId
                MetaSeq = $txId
                JournalLib = $jLib
                JournalName = $jName
                TableName = $tbl
            }
        }
        
        $reader.Close()
        $dbConn.Close()
    }
    catch {
        Write-Error "Failed to retrieve metadata from database: $_"
        if ($dbConn -and $dbConn.State -eq "Open") { $dbConn.Close() }
        exit 1
    }
}
else {
    Write-Error "Invalid SourceType: '$sourceType'. Supported: XML, SQLCE, MSSQL"
    exit 1
}

if ($checkpoints.Count -eq 0) {
    Write-Warning "No replication checkpoints retrieved from source."
    exit 0
}

# 4. Connect to AS400 via Ritmo/i SQL400 Connection
Write-Host "Connecting to AS400 ($hostIP) using Ritmo/i..."
$connString = "DataSource=$hostIP;UserID=$user;Password=$password;"
$conn = New-Object System.Data.Sql400.Sql400Connection($connString)

try {
    $conn.Open()
} catch {
    Write-Error "Failed to connect to AS400 via Ritmo/i: $_"
    exit 1
}

# Cache for receiver info: "Lib.Jrn" -> "ReceiverName"
$receiverCache = @{}

Write-Host "`n====================================================================================================================="
Write-Host "REPLICATION STATUS COMPARISON"
Write-Host "====================================================================================================================="
Write-Host ("{0,-6} | {1,-32} | {2,-28} | {3,-12} | {4,-12} | {5,-10}" -f "ReplID", "Table", "Journal (Receiver)", "Metadata Seq", "Live Seq", "Diff")
Write-Host "---------------------------------------------------------------------------------------------------------------------"

foreach ($key in $checkpoints.Keys) {
    $cp = $checkpoints[$key]
    
    # A. Resolve System Name (Short Name) from QSYS2.SYSTABLES
    $systemName = $cp.TableName
    $sysQuery = "SELECT SYSTEM_TABLE_NAME FROM QSYS2.SYSTABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?"
    $sysCmd = New-Object System.Data.Sql400.Sql400Command($sysQuery, $conn)
    $sysCmd.Parameters.Add("schema", $cp.JournalLib) | Out-Null
    $sysCmd.Parameters.Add("table", $cp.TableName) | Out-Null
    $sysReader = $sysCmd.ExecuteReader()
    if ($sysReader.Read()) {
        $resolved = $sysReader["SYSTEM_TABLE_NAME"].ToString().Trim()
        if (-not [string]::IsNullOrEmpty($resolved)) {
            $systemName = $resolved
        }
    }
    $sysReader.Close()
    
    # B. Resolve attached receiver (caching for speed)
    $cacheKey = "$($cp.JournalLib).$($cp.JournalName)"
    $attachedReceiver = $receiverCache[$cacheKey]
    if ($attachedReceiver -eq $null) {
        $rcvQuery = "SELECT JOURNAL_RECEIVER_NAME FROM QSYS2.JOURNAL_RECEIVER_INFO WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = ? AND JOURNAL_NAME = ?"
        $rcvCmd = New-Object System.Data.Sql400.Sql400Command($rcvQuery, $conn)
        $rcvCmd.Parameters.Add("lib", $cp.JournalLib) | Out-Null
        $rcvCmd.Parameters.Add("jrn", $cp.JournalName) | Out-Null
        $rcvReader = $rcvCmd.ExecuteReader()
        if ($rcvReader.Read()) {
            $attachedReceiver = $rcvReader["JOURNAL_RECEIVER_NAME"].ToString().Trim()
        }
        $rcvReader.Close()
        if ($attachedReceiver -eq $null) { $attachedReceiver = "UNKNOWN" }
        $receiverCache[$cacheKey] = $attachedReceiver
    }
    
    # C. Query DISPLAY_JOURNAL using system name and attached receiver scoping
    $query = @"
SELECT SEQUENCE_NUMBER 
FROM TABLE(QSYS2.DISPLAY_JOURNAL(
  JOURNAL_LIBRARY => ?, 
  JOURNAL_NAME => ?, 
  STARTING_RECEIVER_LIBRARY => ?, 
  STARTING_RECEIVER_NAME => ?
)) AS X 
WHERE OBJECT LIKE ? 
ORDER BY SEQUENCE_NUMBER DESC 
FETCH FIRST 1 ROW ONLY
"@
    
    try {
        $cmd = New-Object System.Data.Sql400.Sql400Command($query, $conn)
        $cmd.Parameters.Add("lib1", $cp.JournalLib) | Out-Null
        $cmd.Parameters.Add("jrn1", $cp.JournalName) | Out-Null
        $cmd.Parameters.Add("lib2", $cp.JournalLib) | Out-Null
        $cmd.Parameters.Add("rcv2", $attachedReceiver) | Out-Null
        $cmd.Parameters.Add("obj", "%$systemName%") | Out-Null
        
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
    
    $journalDisplay = "$($cp.JournalLib).$($cp.JournalName) ($attachedReceiver)"
    Write-Host ("{0,-6} | {1,-32} | {2,-28} | {3,-12} | {4,-12} | {5,-10}" -f $cp.RepID, "$($cp.JournalLib).$($cp.TableName)", $journalDisplay, $cp.MetaSeq, $liveSeqStr, $diffStr)
}

$conn.Close()
Write-Host "====================================================================================================================="
