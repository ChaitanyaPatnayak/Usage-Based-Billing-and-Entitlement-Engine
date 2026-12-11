param(
    [switch]$SkipAiConnect
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
$PidFile = Join-Path $RootDir ".local-pids.json"
$LogDir = Join-Path $RootDir ".local-logs"
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

# Load optional root .env for child processes without overriding existing env vars
$RootEnv = Join-Path $RootDir ".env"
if (Test-Path $RootEnv) {
    Get-Content $RootEnv | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
            $idx = $line.IndexOf("=")
            $k = $line.Substring(0, $idx).Trim()
            $v = $line.Substring($idx + 1).Trim().Trim('"').Trim("'")
            if (-not (Test-Path "Env:$k")) {
                Set-Item -Path "Env:$k" -Value $v
            }
        }
    }
}

$pids = @{}
if (Test-Path $PidFile) {
    Write-Host "Found existing $PidFile. Stop running services first with .\scripts\stop-all.ps1." -ForegroundColor Yellow
    exit 1
}

function Wait-HttpOk([string]$Url, [int]$TimeoutSeconds = 60) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($resp.StatusCode -ge 200 -and $resp.StatusCode -lt 400) {
                return $true
            }
        } catch {
            Start-Sleep -Milliseconds 700
        }
    }
    return $false
}

Write-Host "[1/4] Starting WSL2 PostgreSQL 16..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "pg-local.ps1") -Action start | Out-Null
$pgKeepAlive = Start-Process -FilePath "wsl.exe" -ArgumentList "-u", "root", "-e", "bash", "-c", "`"/usr/sbin/service postgresql start && exec sleep infinity`"" -WindowStyle Hidden -PassThru
$pids["pgKeepAlive"] = $pgKeepAlive.Id

$pgReady = $false
for ($i = 0; $i -lt 20; $i++) {
    wsl -u postgres pg_isready 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) { $pgReady = $true; break }
    Start-Sleep -Milliseconds 500
}
if (-not $pgReady) {
    Write-Host "PostgreSQL 16 failed to become ready." -ForegroundColor Red
    if ($pgKeepAlive -and $pgKeepAlive.Id) {
        cmd.exe /c "taskkill /PID $($pgKeepAlive.Id) /T /F >nul 2>&1"
    }
    exit 1
}
Write-Host "PostgreSQL 16 ready on 127.0.0.1:5432." -ForegroundColor Green

Write-Host "[2/4] Starting Billing Engine Spring Boot backend (:8080)..." -ForegroundColor Cyan
$backendDir = Join-Path $RootDir "backend"
$backendLog = Join-Path $LogDir "backend.log"
$backendErr = Join-Path $LogDir "backend.err.log"
$backendProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "mvnw.cmd spring-boot:run" -WorkingDirectory $backendDir -RedirectStandardOutput $backendLog -RedirectStandardError $backendErr -WindowStyle Hidden -PassThru
$pids["backend"] = $backendProc.Id

if (-not (Wait-HttpOk "http://localhost:8080/api/v1/health" 90)) {
    Write-Host "Spring Boot backend failed health check on http://localhost:8080/api/v1/health. Check $backendLog / $backendErr." -ForegroundColor Red
    $pids | ConvertTo-Json | Set-Content $PidFile
    exit 1
}
Write-Host "Billing Engine backend UP at http://localhost:8080." -ForegroundColor Green

Write-Host "[3/4] Starting Main Frontend Dashboard (:5173)..." -ForegroundColor Cyan
$frontendDir = Join-Path $RootDir "frontend"
$frontendLog = Join-Path $LogDir "frontend.log"
$frontendErr = Join-Path $LogDir "frontend.err.log"
$frontendProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "npm run dev -- --port 5173" -WorkingDirectory $frontendDir -RedirectStandardOutput $frontendLog -RedirectStandardError $frontendErr -WindowStyle Hidden -PassThru
$pids["frontend"] = $frontendProc.Id

if (-not (Wait-HttpOk "http://localhost:5173" 30)) {
    Write-Host "Main frontend failed to start on http://localhost:5173." -ForegroundColor Red
    $pids | ConvertTo-Json | Set-Content $PidFile
    exit 1
}
Write-Host "Main Frontend UP at http://localhost:5173." -ForegroundColor Green

$aiEnvFile = Join-Path $RootDir "demos\aiconnect\.env"
if (-not $SkipAiConnect) {
    $hasValidKey = $false
    if (Test-Path $aiEnvFile) {
        $keyLine = Get-Content $aiEnvFile | Where-Object { $_ -match '^AICONNECT_API_KEY=' } | Select-Object -First 1
        if ($keyLine -match '^AICONNECT_API_KEY=(.+)$') {
            $keyVal = $Matches[1].Trim().Trim('"').Trim("'")
            if ($keyVal -and ($keyVal -notmatch 'replace_with_api_key')) {
                $hasValidKey = $true
            }
        }
    }

    if ($hasValidKey) {
        Write-Host "[4/4] Starting AIConnect Express BFF (:4000) & Web UI (:5174)..." -ForegroundColor Cyan
        $aiServerDir = Join-Path $RootDir "demos\aiconnect\server"
        if (-not (Test-Path (Join-Path $aiServerDir "dist\src\index.js"))) {
            Push-Location $aiServerDir; npm run build; Pop-Location
        }
        $aiServerProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "npm start" -WorkingDirectory $aiServerDir -RedirectStandardOutput (Join-Path $LogDir "aiconnect-server.log") -RedirectStandardError (Join-Path $LogDir "aiconnect-server.err.log") -WindowStyle Hidden -PassThru
        $pids["aiconnectServer"] = $aiServerProc.Id

        if (-not (Wait-HttpOk "http://localhost:4000/aiconnect/api/health" 25)) {
            Write-Host "AIConnect Express BFF failed health check on http://localhost:4000/aiconnect/api/health." -ForegroundColor Red
        } else {
            Write-Host "AIConnect BFF UP at http://localhost:4000." -ForegroundColor Green
        }

        $aiWebDir = Join-Path $RootDir "demos\aiconnect\web"
        $aiWebProc = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "npm run dev -- --port 5174" -WorkingDirectory $aiWebDir -RedirectStandardOutput (Join-Path $LogDir "aiconnect-web.log") -RedirectStandardError (Join-Path $LogDir "aiconnect-web.err.log") -WindowStyle Hidden -PassThru
        $pids["aiconnectWeb"] = $aiWebProc.Id

        if (-not (Wait-HttpOk "http://localhost:5174" 25)) {
            Write-Host "AIConnect Web UI failed to start on http://localhost:5174." -ForegroundColor Red
        } else {
            Write-Host "AIConnect Web UI UP at http://localhost:5174." -ForegroundColor Green
        }
    } else {
        Write-Host "[4/4] Skipping AIConnect: configure AICONNECT_API_KEY in demos\aiconnect\.env first (see demos\aiconnect\README.md)." -ForegroundColor Yellow
    }
}

$pids | ConvertTo-Json | Set-Content $PidFile
Write-Host ""
Write-Host "Stack started. Check health anytime via .\scripts\status.ps1 and stop via .\scripts\stop-all.ps1." -ForegroundColor Green
