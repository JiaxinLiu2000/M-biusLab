# Mobius Lab end-to-end demo: promoter vs non-promoter classification (Genomic Benchmarks).
# Usage: powershell -ExecutionPolicy Bypass -File demo\run-demo.ps1 [-Base http://localhost:58080] [-MaxMinutes 30]
param([string]$Base = "http://localhost:58080", [int]$MaxMinutes = 30)
$ErrorActionPreference = "Stop"
$Tasks = Join-Path $PSScriptRoot "promoters\tasks.jsonl"
$Goal = "Classify 251-bp human DNA sequences as promoter vs non-promoter; score = exact label accuracy"
$Hint = "Hint: steps from 'post goal' onwards call models; install Claude Code so `claude` is on PATH and restart the server."

function Fail($step, $err) {
    $detail = $err.ErrorDetails.Message
    if (-not $detail) { $detail = $err.Exception.Message }
    Write-Host "FAILED at step: $step" -ForegroundColor Red
    Write-Host $detail
    Write-Host $Hint
    exit 1
}

function Call($step, $method, $path, $body = $null) {
    try {
        if ($null -ne $body) {
            return Invoke-RestMethod -Method $method -Uri "$Base$path" -ContentType "application/json" -Body ($body | ConvertTo-Json -Depth 5 -Compress)
        }
        return Invoke-RestMethod -Method $method -Uri "$Base$path"
    } catch { Fail $step $_ }
}

Write-Host "== 1. health"
$h = Call "health" GET "/api/health"
$h | ConvertTo-Json -Compress -Depth 5
if (-not $h.providers.claudeCli) { Write-Warning "local Claude CLI not found; model steps will fail." }

Write-Host "== 2. create project"
$p = Call "create project" POST "/api/projects" @{ name = "promoter-demo-$([DateTimeOffset]::UtcNow.ToUnixTimeSeconds())"; rootFolder = $null }
$pid_ = $p.id; $board = $p.boardId
Write-Host "project=$pid_ board=$board"

Write-Host "== 3. upload tasks.jsonl"
# Use curl.exe for multipart: works on Windows PowerShell 5.1 and 7.
$up = & curl.exe -s -w "`n%{http_code}" -X POST "$Base/api/projects/$pid_/uploads" -F "file=@$Tasks;type=application/x-ndjson"
$code = $up[-1]; $upBody = ($up[0..($up.Length - 2)] -join "`n")
if ($code -notlike "2*") { Write-Host "FAILED at step: upload (HTTP $code)" -ForegroundColor Red; Write-Host $upBody; exit 1 }
Write-Host $upBody

Write-Host "== 4. post research goal"
Call "post goal" POST "/api/projects/$pid_/messages" @{ text = $Goal } | Out-Null
Write-Host "ok"

Write-Host "== 5. draft design"
$d = Call "draft design" POST "/api/projects/$pid_/design/draft"
$ver = $d.version
Write-Host "design version=$ver"

Write-Host "== 6. approve design v$ver"
Call "approve" POST "/api/projects/$pid_/design/$ver/approve" | Out-Null
Write-Host "ok"

Write-Host "== 7. deploy (hold 2000 ms)"
$r = Call "deploy" POST "/api/projects/$pid_/deploy" @{ holdMillis = 2000 }
$r | ConvertTo-Json -Compress -Depth 6
if (-not $r.deployed) { Write-Host "FAILED at step: deploy ($($r.failedStep)): $($r.error)" -ForegroundColor Red; exit 1 }
$agent = ($r.agentIds | Where-Object { -not $_.StartsWith("master") } | Select-Object -First 1)
if (-not $agent) { $agent = $r.agentIds[0] }
if ($r.project.boardId) { $board = $r.project.boardId }
Write-Host "agent=$agent board=$board goal=$pid_"

Write-Host "== 8. watching evolution (every 10 s, max $MaxMinutes min)"
$end = (Get-Date).AddMinutes($MaxMinutes)
while ((Get-Date) -lt $end) {
    try {
        $tree = Invoke-RestMethod "$Base/api/evolution/$pid_/tree"
        $items = Invoke-RestMethod "$Base/api/tasks/$board"
        $nodes = if ($tree -is [array]) { $tree.Count } elseif ($tree.nodes) { $tree.nodes.Count } else { 0 }
        $status = ($items | Group-Object status | ForEach-Object { "$($_.Name)=$($_.Count)" }) -join " "
        Write-Host "[$(Get-Date -Format HH:mm:ss)] tree nodes=$nodes tasks: $status"
    } catch { Write-Host "[$(Get-Date -Format HH:mm:ss)] poll error: $($_.Exception.Message)" }
    Start-Sleep -Seconds 10
}

Write-Host "== 9. final held-out comparison"
$f = Call "final" POST "/api/evolution/$pid_/final?agentId=$agent"
$f | ConvertTo-Json -Compress -Depth 5
Write-Host "baseline held-out accuracy: $($f.baselineHeldOut)"
Write-Host "current  held-out accuracy: $($f.currentHeldOut)"
