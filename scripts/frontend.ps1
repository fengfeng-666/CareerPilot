param(
    [ValidateSet("dev", "build", "test", "preview", "typecheck")] [string]$Action = "dev",
    [ValidateSet("", "demo", "api")] [string]$Mode = "",
    [ValidateRange(0, 65535)] [int]$Port = 0,
    [ValidateRange(0, 65535)] [int]$ApiPort = 0,
    [switch]$BypassLock
)
$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$frontendRoot = Join-Path $projectRoot "frontend"
$localBin = Join-Path $projectRoot ".tools\node"
if (Test-Path (Join-Path $localBin "node.exe")) { $env:PATH = $localBin + ";" + $env:PATH }
$npmCommand = Get-Command npm.cmd -ErrorAction SilentlyContinue
if (-not $npmCommand) { throw "Install Node.js 24 or run scripts/bootstrap-node.ps1 first." }
if ($Mode) { $env:VITE_DATA_MODE = $Mode }
if ($ApiPort) { $env:CAREERPILOT_API_PROXY_TARGET = "http://127.0.0.1:$ApiPort" }
$arguments = @("--prefix", $frontendRoot, "run", $Action)
if ($Action -in @("dev", "preview")) {
    $viteArguments = @()
    if ($Port) { $viteArguments += @("--port", [string]$Port, "--strictPort") }
    if ($BypassLock) { $viteArguments += "--bypass-lock" }
    if ($viteArguments.Count) { $arguments += @("--") + $viteArguments }
}
& $npmCommand.Source @arguments
exit $LASTEXITCODE
