# Check-MigrationSync.ps1
# Run this on your Windows Server in 32-bit PowerShell:
# C:\Windows\SysWOW64\WindowsPowerShell\v1.0\powershell.exe -ExecutionPolicy Bypass -File .\Check-MigrationSync.ps1

# 1. Load Configurations from db_config.json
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
$mssqlConnStr = $config.Metadata.MssqlConnectionString

# 2. Load Ritmo/i DLL
if (-not (Test-Path $dllPath)) {
    Write-Error "Ritmo/i DLL not found at: $dllPath"
    exit 1
}
try {
    [System.Reflection.Assembly]::LoadFrom($dllPath) | Out-Null
} catch {
    Write-Error "Failed to load Ritmo/i assembly from: $dllPath"
    exit 1
}

# 3. Establish Connections
Write-Host "Connecting to AS400 ($hostIP) via Ritmo/i..." -ForegroundColor Cyan
$as400ConnString = "DataSource=$hostIP;UserID=$user;Password=$password;"
$as400Conn = New-Object System.Data.Sql400.Sql400Connection($as400ConnString)
try { $as400Conn.Open() } catch { Write-Error "Failed to connect to AS400: $_"; exit 1 }

Write-Host "Connecting to MSSQL Target Database..." -ForegroundColor Cyan
$mssqlConn = New-Object System.Data.SqlClient.SqlConnection($mssqlConnStr)
try { $mssqlConn.Open() } catch { Write-Error "Failed to connect to MSSQL: $_"; $as400Conn.Close(); exit 1 }

try {
    # PART 1: QUERY JOURNAL SEQUENCE
    Write-Host "`n1. QUERYING CURRENT ATTACHED RECEIVER & SEQUENCE ON AS400..." -ForegroundColor Yellow
    $jrnQuery = "SELECT JOURNAL_RECEIVER_NAME, LAST_SEQUENCE_NUMBER FROM QSYS2.JOURNAL_RECEIVER_INFO WHERE STATUS = 'ATTACHED' AND JOURNAL_LIBRARY = 'TBLIBTST' AND JOURNAL_NAME = 'QSQJRN'"
    $cmd = New-Object System.Data.Sql400.Sql400Command($jrnQuery, $as400Conn)
    $reader = $cmd.ExecuteReader()
    if ($reader.Read()) {
        Write-Host "   Attached Receiver: $($reader['JOURNAL_RECEIVER_NAME'].ToString().Trim())"
        Write-Host "   Current Sequence Number: $($reader['LAST_SEQUENCE_NUMBER'].ToString())"
    } else {
        Write-Warning "   No attached journal receiver information found."
    }
    $reader.Close()

    # PART 2: COMPARE MAXIMUM RRN
    Write-Host "`n2. COMPARING MAXIMUM PHYSICAL RRN VALUES (FOR DEMOTABLETEST_4)..." -ForegroundColor Yellow
    
    # Source (AS400)
    $srcMaxQuery = "SELECT MAX(RRN(A)) FROM TBLIBTST.DEMOTABLETEST_4 A"
    $srcCmd = New-Object System.Data.Sql400.Sql400Command($srcMaxQuery, $as400Conn)
    $srcMax = $srcCmd.ExecuteScalar()

    # Target (MSSQL)
    $tgtMaxQuery = "SELECT MAX(RRN) FROM dbo.DEMOTABLETEST_4"
    $tgtCmd = New-Object System.Data.SqlClient.SqlCommand($tgtMaxQuery, $mssqlConn)
    $tgtMax = $tgtCmd.ExecuteScalar()

    Write-Host "   Source (AS400) Max RRN: $srcMax"
    Write-Host "   Target (MSSQL) Max RRN: $tgtMax"

    # PART 3: SAMPLE SUBSET COMPARISON
    Write-Host "`n3. COMPARING SAMPLE ROW VALUES (AS400 RRN VS. TARGET MSSQL RRN PRIMARY KEY)..." -ForegroundColor Yellow
    
    $sampleQuery = "SELECT ID, RRN(A) AS SOURCE_RRN FROM TBLIBTST.DEMOTABLETEST_4 A FETCH FIRST 5 ROWS ONLY"
    $sampleCmd = New-Object System.Data.Sql400.Sql400Command($sampleQuery, $as400Conn)
    $sampleReader = $sampleCmd.ExecuteReader()

    Write-Host ("   {0,-12} | {1,-12} | {2,-15} | {3,-10}" -f "ID", "Source RRN", "Target RRN (PK)", "Status")
    Write-Host "   ----------------------------------------------------------------"

    while ($sampleReader.Read()) {
        $id = $sampleReader["ID"].ToString()
        $srcRrn = $sampleReader["SOURCE_RRN"].ToString()

        # Query MSSQL to see if this ID exists and check its Primary Key RRN
        $mssqlQuery = "SELECT RRN FROM dbo.DEMOTABLETEST_4 WHERE ID = @id"
        $mssqlCmd = New-Object System.Data.SqlClient.SqlCommand($mssqlQuery, $mssqlConn)
        $mssqlCmd.Parameters.AddWithValue("@id", $id) | Out-Null
        $tgtRrnVal = $mssqlCmd.ExecuteScalar()

        if ($tgtRrnVal -eq $null) {
            $tgtRrnStr = "NOT FOUND"
            $status = "MISMATCH!"
        } else {
            $tgtRrnStr = $tgtRrnVal.ToString()
            if ($srcRrn -eq $tgtRrnStr) {
                $status = "MATCH"
            } else {
                $status = "MISMATCH!"
            }
        }

        Write-Host ("   {0,-12} | {1,-12} | {2,-15} | {3,-10}" -f $id, $srcRrn, $tgtRrnStr, $status)
    }
    $sampleReader.Close()
}
finally {
    $as400Conn.Close()
    $mssqlConn.Close()
    Write-Host "`nConnections closed."
}
