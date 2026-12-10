$RootDir = Split-Path -Parent $PSScriptRoot
$PidFile = Join-Path $RootDir ".local-pids.json"

if (Test-Path $PidFile) {
    $pids = Get-Content $PidFile -Raw | ConvertFrom-Json
    foreach ($prop in $pids.PSObject.Properties) {
        $name = $prop.Name
        $procId = [int]$prop.Value
        if ($procId -gt 0) {
            Write-Host "Stopping $name (PID $procId)..." -ForegroundColor Cyan
            cmd.exe /c "taskkill /PID $procId /T /F >nul 2>&1"
        }
    }
    Remove-Item $PidFile -Force
} else {
    Write-Host "No .local-pids.json found; skipping process tree cleanup." -ForegroundColor Yellow
}

Write-Host "Stopping WSL2 PostgreSQL 16 cluster..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "pg-local.ps1") -Action stop 2>$null | Out-Null
Write-Host "Shutdown complete." -ForegroundColor Green
