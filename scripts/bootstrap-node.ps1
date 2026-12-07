param([switch]$ForceLocal)
$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$toolsRoot = Join-Path $projectRoot ".tools"
$localNode = Join-Path $toolsRoot "node"
if ((Test-Path (Join-Path $localNode "node.exe")) -and -not $ForceLocal) {
    & (Join-Path $localNode "node.exe") --version
    exit $LASTEXITCODE
}
if (-not (Test-Path $toolsRoot)) { New-Item -ItemType Directory -Path $toolsRoot | Out-Null }
$manifest = (Invoke-WebRequest -UseBasicParsing "https://nodejs.org/dist/latest-v24.x/SHASUMS256.txt").Content
$entry = ($manifest -split "`n" | Where-Object { $_ -match "node-v24\.\d+\.\d+-win-x64\.zip$" } | Select-Object -First 1).Trim()
if (-not $entry) { throw "Unable to resolve the official Node.js 24 Windows package." }
$parts = $entry -split "\s+"
$archiveName = $parts[1]
$archivePath = Join-Path $toolsRoot $archiveName
Invoke-WebRequest -UseBasicParsing "https://nodejs.org/dist/latest-v24.x/$archiveName" -OutFile $archivePath
if ((Get-FileHash $archivePath -Algorithm SHA256).Hash.ToLower() -ne $parts[0].ToLower()) { throw "Node.js archive checksum mismatch." }
$extractedPath = Join-Path $toolsRoot ($archiveName -replace "\.zip$", "")
if (-not (Test-Path $extractedPath)) { Expand-Archive -Path $archivePath -DestinationPath $toolsRoot }
if (Test-Path $localNode) { throw "Local Node destination already exists; inspect it before replacing it." }
Move-Item -LiteralPath $extractedPath -Destination $localNode
& (Join-Path $localNode "node.exe") --version
