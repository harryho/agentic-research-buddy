# Package refresh: rebuild the installable app from the current tree, prove the packaged
# content, and run the install smoke legs - one command, one summary.
# Runbook: package-refresh.md (repo root). Double-click scripts\package-refresh.cmd instead.
param(
    [string]$JavaHome = "",
    [string]$Maven = "",
    [switch]$SkipGate,
    [switch]$SkipAppImage,
    [switch]$SkipMsi,
    [switch]$SkipSmoke
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location $projectRoot
$started = Get-Date

# the shared preflight: a running studio and the read-only packaged launcher both make a
# clean fail (scripts/build-prep.ps1)
. (Join-Path $PSScriptRoot "build-prep.ps1")
. (Join-Path $PSScriptRoot "toolchain.ps1")

function Say([string]$msg) {
    Write-Host ("[{0:HH:mm:ss}] {1}" -f (Get-Date), $msg)
}

function Fail([string]$msg, [int]$code) {
    Write-Host ("[{0:HH:mm:ss}] FAIL: {1}" -f (Get-Date), $msg) -ForegroundColor Red
    exit $code
}

# Native tools (java, mvn, jpackage) write progress to stderr; under a Stop preference that
# turns into a terminating error, so every native call runs with Continue and is judged by
# its exit code. Out-Host keeps the output on the console instead of in the return value.
function Invoke-Build([string]$exe, [string[]]$argv) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & $exe @argv | Out-Host
        return $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
}

function Test-Native([string]$exe, [string[]]$argv) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "SilentlyContinue"
    try {
        & $exe @argv *> $null
        return $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
}

Say "package refresh starting in $projectRoot"

$java = Resolve-Java $JavaHome
if (-not $java) {
    Fail "no Temurin JDK 25 found (pass -JavaHome <path-to-jdk-25>; the host java may be another major)" 2
}
$mvn = Resolve-Maven $Maven
if (-not $mvn) {
    Fail "no Maven found (pass -Maven <path-to-mvn.cmd>)" 2
}
$env:JAVA_HOME = $java
Say "jdk  : $java"
Say "maven: $mvn"

Prepare-Build (Join-Path $projectRoot "target")

$gateStatus = "green"
if (-not $SkipGate) {
    Say "step 1/5  gate: mvn -B clean verify (compile + suites + format check)"
    $rc = Invoke-Build $mvn @("-B", "clean", "verify")
    if ($rc -ne 0) {
        Fail "gate failed (exit $rc) - nothing is packaged from a red build" 1
    }
    Say "step 1/5  gate green"
} else {
    $gateStatus = "SKIPPED"
    Say "step 1/5  gate skipped (-SkipGate) - the packaged tree is NOT proven green"
}

# The per-user MSI needs the WiX toolset; the application image does not.
$wix = Get-Command "wix" -ErrorAction SilentlyContinue
$haveWix = $false
if ($wix) {
    if ((Test-Native $wix.Source @("--version")) -eq 0) { $haveWix = $true }
}
if ($haveWix) { Say "wix   : $($wix.Source) - per-user MSI will be built" }
else { Say "wix   : not usable - the MSI leg is skipped (see package-refresh.md for the WiX setup)" }

$appImageExe = "target\installer\AgenticResearchBuddy\AgenticResearchBuddy.exe"
$msiPattern = "target\installer\*.msi"

if (-not $SkipAppImage) {
    Say "step 2/5  package: mvn -B -Pinstaller -DskipTests package (jar + target\package)"
    if ($haveWix) {
        $rc = Invoke-Build $mvn @("-B", "-Pinstaller", "-DskipTests", "package")
    } else {
        $rc = Invoke-Build $mvn @("-B", "-Pinstaller", "-DskipTests", "-Dinstaller.cfg=scripts/installer-appimage.cfg", "package")
    }
    if ($rc -ne 0) {
        Fail "packaging failed (exit $rc)" 2
    }
    if (-not (Test-Path "target\package\research-buddy.jar")) {
        Fail "target\package\research-buddy.jar missing after packaging" 2
    }
    $msiBuilt = Get-ChildItem $msiPattern -ErrorAction SilentlyContinue
    if ($msiBuilt) {
        Say "step 2/5  per-user MSI built: $(($msiBuilt | ForEach-Object { $_.Name }) -join ', ')"
    }
    if (-not (Test-Path $appImageExe)) {
        Say "step 3/5  application image: jpackage @scripts\installer-appimage.cfg"
        if (Test-Path "target\installer\AgenticResearchBuddy") {
            Remove-Item "target\installer\AgenticResearchBuddy" -Recurse -Force
        }
        $rc = Invoke-Build (Join-Path $java "bin\jpackage.exe") @("@scripts\installer-appimage.cfg")
        if ($rc -ne 0) {
            Fail "jpackage application image failed (exit $rc)" 2
        }
    }
    if (-not (Test-Path $appImageExe)) {
        Fail "application image launcher missing at $appImageExe" 2
    }
    $roCleared = Clear-ReadOnlyBuildOutput (Join-Path $projectRoot "target\installer")
    if ($roCleared -gt 0) {
        Say "step 3/5  cleared the read-only attribute on $roCleared packaged file(s) so the next clean can delete them"
    }
    Say "step 3/5  application image ready: $appImageExe"
} else {
    Say "step 2/5 and 3/5  packaging skipped (-SkipAppImage)"
}

Say "step 4/5  packaged content check: shipped demos, layout, entry point"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = "target\package\research-buddy.jar"
if (-not (Test-Path $jar)) { Fail "packaged jar missing at $jar" 3 }
$zip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $jar))
try {
    $names = @($zip.Entries | ForEach-Object { $_.FullName })
    $demoFlows = @($names | Where-Object { $_ -like "demo/*.flow.json" })
    $contentProblems = @()
    if ($names -notcontains "ui/StudioShell.class") { $contentProblems += "ui/StudioShell.class missing" }
    if ($names -notcontains "demo/alumni.flow.json") { $contentProblems += "demo/alumni.flow.json missing" }
    if ($names -notcontains "demo/alumni.layout.json") { $contentProblems += "demo/alumni.layout.json missing" }
    if ($names -contains "demo/alumni.flow.json") {
        $entry = $zip.Entries | Where-Object { $_.FullName -eq "demo/alumni.flow.json" } | Select-Object -First 1
        $reader = New-Object System.IO.StreamReader($entry.Open())
        $alumni = ($reader.ReadToEnd() | ConvertFrom-Json)
        $reader.Close()
        $nodes = @($alumni.nodes).Count
        $wires = @($alumni.wires).Count
        Say "        alumni demo in the jar: $nodes nodes / $wires wires"
        if ($nodes -ne 6 -or $wires -ne 5) {
            $contentProblems += "alumni demo in the jar is $nodes nodes / $wires wires (expected 6 / 5)"
        }
    }
    Say "        demo flows in the jar: $($demoFlows.Count) ($((($demoFlows | ForEach-Object { Split-Path $_ -Leaf }) -join ', ')))"
    if ($contentProblems.Count -gt 0) {
        Fail ("packaged content: " + ($contentProblems -join "; ")) 3
    }
} finally {
    $zip.Dispose()
}
Say "step 4/5  packaged content ok"

$smokeApp = "SKIPPED"
$smokeMsi = "SKIPPED"
if (-not $SkipSmoke) {
    Say "step 5/5  install smoke legs"
    if (Test-Path $appImageExe) {
        $rc = Invoke-Build "powershell" @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts\install-smoke.ps1", "-UseAppImage")
        if ($rc -eq 0) { $smokeApp = "PASS" } else { $smokeApp = "FAIL (exit $rc)" }
    }
    $msi = Get-ChildItem $msiPattern -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($msi -and -not $SkipMsi) {
        $rc = Invoke-Build "powershell" @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts\install-smoke.ps1")
        if ($rc -eq 0) { $smokeMsi = "PASS" } else { $smokeMsi = "FAIL (exit $rc)" }
    } else {
        $smokeMsi = "SKIPPED (no MSI built)"
    }
} else {
    Say "step 5/5  smoke legs skipped (-SkipSmoke)"
}

$elapsed = (Get-Date) - $started
$msiFiles = Get-ChildItem $msiPattern -ErrorAction SilentlyContinue
Write-Host ""
Write-Host "== PACKAGE REFRESH SUMMARY =="
Write-Host ("gate                : $gateStatus")
Write-Host ("app image           : " + $(if (Test-Path $appImageExe) { (Resolve-Path $appImageExe).Path } else { "not built" }))
Write-Host ("per-user msi        : " + $(if ($msiFiles) { ($msiFiles | ForEach-Object { $_.FullName }) -join ", " } else { "not built" }))
Write-Host ("smoke app-image leg : $smokeApp")
Write-Host ("smoke msi leg       : $smokeMsi")
Write-Host ("elapsed             : $(([int]$elapsed.TotalMinutes))m $(([int]$elapsed.TotalSeconds % 60))s")
Write-Host ""
Write-Host "Next: install the MSI (per-user; unsigned, so SmartScreen warns once) or run the app-image"
Write-Host "launcher directly. Shipped demos in an existing workspace re-seed themselves when they lag"
Write-Host "the build; delete workspace\library\demo\*.flow.zip to force a fresh copy. The human close"
Write-Host "gate (judging the running app) is still the owner's - see package-refresh.md."

if ($smokeApp -like "FAIL*" -or $smokeMsi -like "FAIL*") { exit 4 }
exit 0
