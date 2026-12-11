$RootDir = Split-Path -Parent $PSScriptRoot
$PidFile = Join-Path $RootDir ".local-pids.json"

function Check-Endpoint([string]$Name, [string]$Url) {
    try {
        $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
        Write-Host ("[OK]   {0,-24} {1} (HTTP {2})" -f $Name, $Url, $resp.StatusCode) -ForegroundColor Green
        return $true
    } catch {
        Write-Host ("[DOWN] {0,-24} {1}" -f $Name, $Url) -ForegroundColor Red
        return $false
    }
}

Write-Host "=== Service Health Status ===" -ForegroundColor Cyan
wsl -u postgres pg_isready 2>$null | Out-Null
if ($LASTEXITCODE -eq 0) {
    Write-Host "[OK]   PostgreSQL 16 (WSL2)     127.0.0.1:5432" -ForegroundColor Green
} else {
    Write-Host "[DOWN] PostgreSQL 16 (WSL2)     127.0.0.1:5432" -ForegroundColor Red
}

Check-Endpoint "Billing Backend" "http://localhost:8080/api/v1/health" | Out-Null
Check-Endpoint "Billing Frontend" "http://localhost:5173" | Out-Null
Check-Endpoint "AIConnect Server" "http://localhost:4000/aiconnect/api/health" | Out-Null
Check-Endpoint "AIConnect Web UI" "http://localhost:5174" | Out-Null

if (Test-Path $PidFile) {
    Write-Host ""
    Write-Host "Tracked PIDs ($PidFile):" -ForegroundColor Gray
    Get-Content $PidFile | Write-Host
}
$global:LASTEXITCODE = 0
exit 0
