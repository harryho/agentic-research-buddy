# Launch the studio. Prefers the packaged app image (the app the user would install);
# falls back to the built classes when nothing is packaged yet.
#
#   powershell -ExecutionPolicy Bypass -File scripts\run.ps1
#   powershell -ExecutionPolicy Bypass -File scripts\run.ps1 -Workspace D:\my\workspace
#   powershell -ExecutionPolicy Bypass -File scripts\run.ps1 -Fresh     (a clean workspace)
param(
    [string]$Workspace = "",
    [string]$JavaHome = "",
    [string]$Maven = "",
    [switch]$Fresh,
    [switch]$Source
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot

function Say([string]$msg) {
    Write-Host ("[{0:HH:mm:ss}] {1}" -f (Get-Date), $msg)
}

$workspacePath = if ($Workspace) { $Workspace } else { Join-Path $projectRoot "workspace" }
if ($Fresh -and (Test-Path $workspacePath)) {
    Say "clearing the workspace at $workspacePath"
    Remove-Item $workspacePath -Recurse -Force
}

$appImage = Join-Path $projectRoot "target\installer\AgenticResearchBuddy\AgenticResearchBuddy.exe"
if (-not $Source -and (Test-Path $appImage)) {
    Say "launching the packaged app image"
    Say "  $appImage"
    Say "  workspace: $workspacePath"
    & $appImage $workspacePath
    exit $LASTEXITCODE
}

Say "no packaged app image found - launching from the built classes"
Say "  build it first with: scripts\package-refresh.cmd  (or scripts\verify.ps1)"
. (Join-Path $PSScriptRoot "toolchain.ps1")
$jdk = Resolve-Java $JavaHome
if (-not $jdk) {
    Write-Host "FAIL: no JDK 25 found - set JAVA_HOME to a Temurin 25, or pass -JavaHome" -ForegroundColor Red
    exit 2
}
$java = Join-Path $jdk "bin\java.exe"
if (-not (Test-Path "target\classes\ui\StudioShell.class")) {
    Write-Host "FAIL: target\classes is empty - run scripts\verify.ps1 first" -ForegroundColor Red
    exit 2
}
$cpFile = Join-Path "target" "classpath.txt"
if (-not (Test-Path $cpFile)) {
    $mvn = Resolve-Maven $Maven
    if (-not $mvn) {
        Write-Host "FAIL: no Maven found - pass -Maven <path-to-mvn.cmd>" -ForegroundColor Red
        exit 2
    }
    Say "building the dependency classpath"
    & $mvn -B dependency:build-classpath "-Dmdep.outputFile=$cpFile" | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Host "FAIL: could not build the classpath" -ForegroundColor Red
        exit 2
    }
}
$depcp = Get-Content $cpFile -Raw
Say "  workspace: $workspacePath"
& $java "-cp" "target\classes;$depcp" ui.StudioShell $workspacePath
exit $LASTEXITCODE
