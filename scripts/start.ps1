param(
    [ValidateRange(1, 65535)] [int]$BackendPort = 8080,
    [ValidateRange(1, 65535)] [int]$FrontendPort = 5173,
    [ValidateRange(10, 1800)] [int]$StartupTimeoutSeconds = 180,
    [switch]$SkipInstall,
    [switch]$NoBrowser,
    [switch]$Check,
    [switch]$SmokeTest,
    [switch]$AllowConcurrentFrontend
)

# Keep this file ASCII-compatible for Windows PowerShell 5.1.
$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$frontendRoot = Join-Path $projectRoot "frontend"
$powershell = Join-Path $PSHOME "powershell.exe"
$node = Join-Path $projectRoot ".tools\node\node.exe"
$npm = Join-Path $projectRoot ".tools\node\npm.cmd"
$java = Join-Path $projectRoot ".tools\jdk\bin\java.exe"
$maven = Join-Path $projectRoot ".tools\maven\bin\mvn.cmd"
$vite = Join-Path $frontendRoot "node_modules\.bin\vite.cmd"
$lockFile = Join-Path $frontendRoot "package-lock.json"
$lockStamp = Join-Path $frontendRoot "node_modules\.careerpilot-lock.sha256"
$backendUrl = "http://127.0.0.1:$BackendPort"
$frontendUrl = "http://127.0.0.1:$FrontendPort"
$services = New-Object System.Collections.ArrayList
$processJob = $null
$exitCode = 1
$savedEnvironment = @{}
foreach ($name in @("PATH", "PORT", "BIND_ADDRESS", "VITE_API_BASE")) {
    $savedEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, "Process")
}

function Assert-FreePort([int]$Port) {
    $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, $Port)
    try {
        $listener.Start()
    } catch {
        throw "Port $Port is unavailable. Stop its service yourself or choose another port; no existing process was stopped."
    } finally {
        $listener.Stop()
    }
}

function Invoke-ProjectScript([string]$Name) {
    & $powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot $Name)
    if ($LASTEXITCODE -ne 0) { throw "$Name failed (exit $LASTEXITCODE)." }
}

function Assert-Dependencies {
    foreach ($path in @($node, $npm, $java, $maven, $vite)) {
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
            throw "Missing dependency: $path. Run without -SkipInstall / -Check to prepare dependencies."
        }
    }
}

function Start-ServiceProcess([string]$Name, [string[]]$ScriptArguments) {
    $stdout = Join-Path $logRoot "$Name.stdout.log"
    $stderr = Join-Path $logRoot "$Name.stderr.log"
    $scriptPath = Join-Path $PSScriptRoot "run-service.ps1"
    $gateName = "Local\CareerPilot-" + [Guid]::NewGuid().ToString("N")
    $gate = New-Object System.Threading.EventWaitHandle($false, [System.Threading.EventResetMode]::ManualReset, $gateName)
    try {
        $arguments = @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$scriptPath`"", "-Service", $Name, "-GateName", $gateName) + $ScriptArguments
        $process = Start-Process -FilePath $powershell -ArgumentList $arguments -WorkingDirectory $projectRoot `
            -NoNewWindow -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
        $service = [pscustomobject]@{ Name = $Name; Process = $process; Assigned = $false; Gate = $gate }
        [void]$services.Add($service)
        $processJob.Add($process.Handle)
        $service.Assigned = $true
        [void]$gate.Set()
        return $process
    } catch {
        # If process creation failed, there is no service entry to retain this handle.
        if (-not $process) { $gate.Dispose() }
        throw
    }
}

function Assert-ServicesRunning {
    foreach ($service in $services) {
        if ($service.Process.HasExited) {
            throw "$($service.Name) exited (code $($service.Process.ExitCode)). See logs in $logRoot."
        }
    }
}

function Wait-Service([string]$Name, [string]$Url, [switch]$Health) {
    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    $nextMessage = 0
    while ($timer.Elapsed.TotalSeconds -lt $StartupTimeoutSeconds) {
        Assert-ServicesRunning
        try {
            if ($Health) {
                $response = Invoke-RestMethod -Uri $Url -TimeoutSec 3
                if ($response.data.status -eq "UP") { return }
            } else {
                $response = Invoke-WebRequest -UseBasicParsing -Uri $Url -TimeoutSec 3
                if ($response.StatusCode -eq 200) { return }
            }
        } catch {
            # Connection refused is normal while Maven / Vite is starting.
        }
        if ($timer.Elapsed.TotalSeconds -ge $nextMessage) {
            Write-Host "Waiting for $Name... ($([int]$timer.Elapsed.TotalSeconds)s; logs: $logRoot)"
            $nextMessage += 10
        }
        Start-Sleep -Milliseconds 500
    }
    throw "$Name was not ready within $StartupTimeoutSeconds seconds. See logs in $logRoot; first-time Maven downloads may need a longer timeout."
}

try {
    if ($env:OS -ne "Windows_NT") { throw "This launcher requires Windows PowerShell on Windows." }
    if ($BackendPort -eq $FrontendPort) { throw "BackendPort and FrontendPort must be different." }
    Assert-FreePort $BackendPort
    Assert-FreePort $FrontendPort

    if ($Check) {
        Assert-Dependencies
        Write-Host "Check passed: local tools, frontend dependencies and both ports are available. No services were started."
        $exitCode = 0
    } else {
        if (-not $SkipInstall) {
            if (-not (Test-Path -LiteralPath $node) -or -not (Test-Path -LiteralPath $npm)) {
                Write-Host "Preparing project-local Node.js..."
                Invoke-ProjectScript "bootstrap-node.ps1"
            }
            if (-not (Test-Path -LiteralPath $java) -or -not (Test-Path -LiteralPath $maven)) {
                Write-Host "Preparing project-local JDK and Maven..."
                Invoke-ProjectScript "bootstrap-java.ps1"
            }
            $env:PATH = (Split-Path -Parent $node) + ";" + $env:PATH
            $lockHash = (Get-FileHash -LiteralPath $lockFile -Algorithm SHA256).Hash
            $installedHash = if (Test-Path -LiteralPath $lockStamp) { (Get-Content -LiteralPath $lockStamp -Raw).Trim() } else { "" }
            if (-not (Test-Path -LiteralPath $vite) -or $installedHash -ne $lockHash) {
                Write-Host "Installing locked frontend dependencies (npm ci)..."
                & $npm --prefix $frontendRoot ci --include=dev
                if ($LASTEXITCODE -ne 0) { throw "npm ci failed (exit $LASTEXITCODE)." }
                Assert-Dependencies
                Set-Content -LiteralPath $lockStamp -Value $lockHash -Encoding ASCII
            }
        }
        Assert-Dependencies
        # Recheck after downloads, since another process may have claimed a port.
        Assert-FreePort $BackendPort
        Assert-FreePort $FrontendPort

        if (-not ("CareerPilot.LauncherProcessJob" -as [type])) {
            Add-Type -Path (Join-Path $PSScriptRoot "LauncherProcessJob.cs")
        }
        $processJob = New-Object CareerPilot.LauncherProcessJob
        $runId = (Get-Date -Format "yyyyMMdd-HHmmss") + "-" + [Guid]::NewGuid().ToString("N").Substring(0, 8)
        $logRoot = Join-Path $projectRoot ".tools\logs\start\$runId"
        New-Item -ItemType Directory -Path $logRoot -Force | Out-Null
        Write-Host "Service logs: $logRoot"
        # Child processes inherit caller database/model settings; never generate or print secrets.
        $env:PORT = [string]$BackendPort
        $env:BIND_ADDRESS = "127.0.0.1"
        $env:VITE_API_BASE = "/api/v1"
        $null = Start-ServiceProcess "backend" @()
        Wait-Service "backend" "$backendUrl/api/v1/health" -Health
        $frontendArguments = @(
            "-Port", [string]$FrontendPort, "-ApiPort", [string]$BackendPort
        )
        if ($AllowConcurrentFrontend) { $frontendArguments += "-BypassLock" }
        $null = Start-ServiceProcess "frontend" $frontendArguments
        Wait-Service "frontend" "$frontendUrl/"
        Wait-Service "frontend API proxy" "$frontendUrl/api/v1/health" -Health
        $exitCode = 0

        Write-Host "CareerPilot is ready (API mode)."
        Write-Host "Frontend: $frontendUrl/"
        Write-Host "Backend:  $backendUrl/api/v1/health"
        if ($SmokeTest) {
            Write-Host "Smoke test passed. Stopping only the services started by this launcher."
        } else {
            Write-Host "Keep this terminal open. Press Ctrl+C to stop both services. Database files are retained."
            if (-not $NoBrowser) {
                try { Start-Process "$frontendUrl/" } catch { Write-Warning "Could not open a browser; open $frontendUrl/ manually." }
            }
            while ($true) {
                Assert-ServicesRunning
                Start-Sleep -Seconds 1
            }
        }
    }
} catch {
    $exitCode = 1
    Write-Host "Startup failed: $($_.Exception.Message)" -ForegroundColor Red
} finally {
    try {
        if ($processJob) {
            try {
                Write-Host "Stopping this launcher's service job..."
                $processJob.Stop()
            } catch {
                $exitCode = 1
                Write-Warning "Could not terminate service job: $($_.Exception.Message)"
            } finally {
                # KILL_ON_JOB_CLOSE also cleans up orphan descendants and abrupt parent exits.
                $processJob.Dispose()
            }
        }
        foreach ($service in $services) {
            try {
                if (-not $service.Assigned -and -not $service.Process.HasExited) {
                    # An unassigned wrapper is still waiting at its gate and has no children.
                    $service.Process.Kill()
                }
                if (-not $service.Process.WaitForExit(5000)) { throw "$($service.Name) did not stop." }
            } catch {
                $exitCode = 1
                Write-Warning "Service cleanup failed: $($_.Exception.Message)"
            } finally {
                $service.Gate.Dispose()
                $service.Process.Dispose()
            }
        }
    } finally {
        foreach ($name in $savedEnvironment.Keys) {
            [Environment]::SetEnvironmentVariable($name, $savedEnvironment[$name], "Process")
        }
        # A cancelled -File invocation skips code after finally; keep its exit status explicit.
        exit $exitCode
    }
}
