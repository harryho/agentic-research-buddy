# One documented development-environment command: compile + test suites + format check +
# coverage report, on the pinned JDK. Runs the project's one primary gate.
#
# The preflight clears the two things that make a clean fail on a stale build: a running
# studio holding the packaged output, and the read-only attribute jpackage puts on the
# packaged launcher. Both have bitten this repo before (the harness's DEV-7 note records
# the first one).
param(
    [string]$JavaHome = "",
    [string]$Maven = ""
)

. (Join-Path $PSScriptRoot "toolchain.ps1")
. (Join-Path $PSScriptRoot "build-prep.ps1")

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

$jdk = Resolve-Java $JavaHome
if (-not $jdk) {
    Write-Host "FAIL: no JDK 25 found - pass -JavaHome <path> or install a Temurin 25" -ForegroundColor Red
    exit 2
}
$mvn = Resolve-Maven $Maven
if (-not $mvn) {
    Write-Host "FAIL: no Maven found - pass -Maven <path-to-mvn.cmd>" -ForegroundColor Red
    exit 2
}
$env:JAVA_HOME = $jdk
Write-Host ("[{0:HH:mm:ss}] jdk: {1}   maven: {2}" -f (Get-Date), $jdk, $mvn)

Prepare-Build (Join-Path $projectRoot "target")

& $mvn -B clean verify @args
exit $LASTEXITCODE
