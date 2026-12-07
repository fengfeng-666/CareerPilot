param(
    [ValidateSet("dev", "build", "test", "preview", "typecheck")] [string]$Action = "dev",
    [ValidateSet("", "demo", "api")] [string]$Mode = ""
)
$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$frontendRoot = Join-Path $projectRoot "frontend"
$localBin = Join-Path $projectRoot ".tools\node"
if (Test-Path (Join-Path $localBin "node.exe")) { $env:PATH = $localBin + ";" + $env:PATH }
$npmCommand = Get-Command npm.cmd -ErrorAction SilentlyContinue
if (-not $npmCommand) { throw "Install Node.js 24 or run scripts/bootstrap-node.ps1 first." }
if ($Mode) { $env:VITE_DATA_MODE = $Mode }
& $npmCommand.Source --prefix $frontendRoot run $Action
exit $LASTEXITCODE
