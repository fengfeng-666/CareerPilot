param(
    [Parameter(Mandatory = $true)] [ValidateSet("backend", "frontend")] [string]$Service,
    [Parameter(Mandatory = $true)] [string]$GateName,
    [int]$Port = 5173,
    [int]$ApiPort = 8080,
    [switch]$BypassLock
)
$ErrorActionPreference = "Stop"
# Never spawn Maven/npm before the parent has assigned this process to its job.
$gate = [System.Threading.EventWaitHandle]::OpenExisting($GateName)
try {
    if (-not $gate.WaitOne(30000)) { throw "Launcher did not authorize service startup within 30 seconds." }
} finally {
    $gate.Dispose()
}
if ($Service -eq "backend") {
    & (Join-Path $PSScriptRoot "backend.ps1") -Action run
} else {
    & (Join-Path $PSScriptRoot "frontend.ps1") -Action dev -Mode api -Port $Port -ApiPort $ApiPort -BypassLock:$BypassLock
}
exit $LASTEXITCODE
