$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$toolsRoot = Join-Path $projectRoot ".tools"
if (-not (Test-Path $toolsRoot)) { New-Item -ItemType Directory -Path $toolsRoot | Out-Null }
$jdkRoot = Join-Path $toolsRoot "jdk"
if (-not (Test-Path (Join-Path $jdkRoot "bin\java.exe"))) {
    $release = Invoke-RestMethod "https://api.azul.com/metadata/v1/zulu/packages/0b2738b0-e246-41dc-82ce-fc211c930075"
    $archive = Join-Path $toolsRoot $release.name
    & curl.exe -fL --retry 2 --connect-timeout 20 --max-time 600 $release.download_url -o $archive
    if ($LASTEXITCODE -ne 0) { throw "JDK download failed." }
    if ((Get-FileHash $archive -Algorithm SHA256).Hash.ToLower() -ne $release.sha256_hash.ToLower()) { throw "JDK checksum mismatch." }
    $tempRoot = Join-Path $toolsRoot "java-extraction"
    if (Test-Path $tempRoot) { throw "Inspect existing java-extraction before continuing." }
    Expand-Archive $archive -DestinationPath $tempRoot
    $directory = Get-ChildItem $tempRoot -Directory | Select-Object -First 1
    Move-Item -LiteralPath $directory.FullName -Destination $jdkRoot
}
$mavenRoot = Join-Path $toolsRoot "maven"
if (-not (Test-Path (Join-Path $mavenRoot "bin\mvn.cmd"))) {
    $name = "apache-maven-3.9.12-bin.zip"
    $url = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.12/$name"
    $archive = Join-Path $toolsRoot $name
    $expected = (Invoke-WebRequest -UseBasicParsing "https://archive.apache.org/dist/maven/maven-3/3.9.12/binaries/$name.sha512").Content.Trim().Split(" ")[0]
    & curl.exe -fL --retry 2 --connect-timeout 20 --max-time 300 $url -o $archive
    if ($LASTEXITCODE -ne 0) { throw "Maven download failed." }
    if ((Get-FileHash $archive -Algorithm SHA512).Hash.ToLower() -ne $expected.ToLower()) { throw "Maven checksum mismatch." }
    Expand-Archive $archive -DestinationPath $toolsRoot
    Move-Item -LiteralPath (Join-Path $toolsRoot "apache-maven-3.9.12") -Destination $mavenRoot
}
& (Join-Path $jdkRoot "bin\java.exe") --version
