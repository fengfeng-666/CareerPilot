param([ValidateSet("run", "test", "build")] [string]$Action = "run")
$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = Join-Path $projectRoot ".tools\jdk"
$env:PATH = (Join-Path $env:JAVA_HOME "bin") + ";" + $env:PATH
$maven = Join-Path $projectRoot ".tools\maven\bin\mvn.cmd"
if (-not (Test-Path $maven)) { throw "Run scripts/bootstrap-java.ps1 first." }
$pom = Join-Path $projectRoot "backend\pom.xml"
$repository = Join-Path $projectRoot ".tools\m2"
if (-not $env:DATABASE_URL) {
    $databasePath = (Join-Path $projectRoot "backend\data\careerpilot").Replace("\","/")
    $env:DATABASE_URL = "jdbc:h2:file:$databasePath;MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE"
}
$arguments = @("-f", $pom, "-Dmaven.repo.local=$repository")
if ($Action -eq "run") { $arguments += "spring-boot:run" }
elseif ($Action -eq "test") { $arguments += "test" }
else { $arguments += "package" }
& $maven @arguments
exit $LASTEXITCODE
