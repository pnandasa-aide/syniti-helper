param (
    [Parameter(Mandatory=$true)]
    [string]$FilePath
)

if (-not (Test-Path $FilePath)) {
    Write-Error "File not found: $FilePath"
    exit 1
}

$lines = Get-Content $FilePath
$records = [System.Collections.Generic.List[PSCustomObject]]::new()

$lineNum = 0
foreach ($line in $lines) {
    $lineNum++
    if ($line -match '^\s*\[\d+/\d+\]') {
        $parts = $line.Split('|')
        if ($parts.Count -ge 6) {
            $currentSeqVal = $parts[1].Trim()
            $metaChkVal = $parts[2].Trim()
            $chkTimeVal = $parts[3].Trim()
            $lastRecVal = $parts[4].Trim()
            $journalVal = $parts[5].Trim()

            $currentSeq = $null
            $metaChk = $null
            $lastRec = $null

            if ($currentSeqVal -match '^\d+$') { $currentSeq = [int64]$currentSeqVal }
            if ($metaChkVal -match '^\d+$') { $metaChk = [int64]$metaChkVal }
            if ($lastRecVal -match '^\d+$') { $lastRec = [int64]$lastRecVal }

            $records.Add([PSCustomObject]@{
                LineNum        = $lineNum
                Table          = $parts[0].Trim()
                CurrentSeq     = $currentSeq
                MetaCheckpoint = $metaChk
                CheckpointTime = $chkTimeVal
                LastRecordSeq  = $lastRec
                Journal        = $journalVal
            })
        }
    }
}

if ($records.Count -eq 0) {
    Write-Host "No table records found."
    exit 0
}

# Determine baselines
$commonChkTime = ($records | Group-Object CheckpointTime | Sort-Object Count -Descending | Select-Object -First 1).Name
$commonJournal = ($records | Group-Object Journal | Sort-Object Count -Descending | Select-Object -First 1).Name

Write-Host "File: $FilePath"
Write-Host "Common Checkpoint Time Baseline: $commonChkTime"
Write-Host "Common Journal Baseline:        $commonJournal"
Write-Host "------------------------------------------------------------"

$matchedAny = $false
foreach ($r in $records) {
    $reasons = [System.Collections.Generic.List[string]]::new()

    if ($null -ne $r.LastRecordSeq -and $null -ne $r.CurrentSeq -and $r.LastRecordSeq -gt $r.CurrentSeq) {
        $reasons.Add("Last Record Seq ($($r.LastRecordSeq)) > Current Seq ($($r.CurrentSeq))")
    }
    if ($null -ne $r.MetaCheckpoint -and $null -ne $r.CurrentSeq -and $r.MetaCheckpoint -gt $r.CurrentSeq) {
        $reasons.Add("Meta Checkpoint ($($r.MetaCheckpoint)) > Current Seq ($($r.CurrentSeq))")
    }
    if ($r.CheckpointTime -ne $commonChkTime) {
        $reasons.Add("Checkpoint Time ($($r.CheckpointTime)) != baseline ($commonChkTime)")
    }
    if ($r.Journal -ne $commonJournal) {
        $reasons.Add("Journal ($($r.Journal)) != baseline ($commonJournal)")
    }

    if ($reasons.Count -gt 0) {
        $matchedAny = $true
        Write-Host "Line $($r.LineNum): $($r.Table)"
        foreach ($reason in $reasons) {
            Write-Host "  - $reason"
        }
        Write-Host ""
    }
}

if (-not $matchedAny) {
    Write-Host "No records match the anomaly criteria."
}
