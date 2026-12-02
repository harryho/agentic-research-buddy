# Shared toolchain resolution. Dot-source this to find the JDK 25 and Maven:
#
#   . (Join-Path $PSScriptRoot "toolchain.ps1")
#   $java = Resolve-Java $JavaHome
#   $mvn  = Resolve-Maven $Maven
#
# The search is portable: an explicit path, then the environment, then PATH, then the
# common install locations. Nothing here assumes one machine's home directory.

function Get-JavaMajor([string]$jdkDir) {
    if (-not $jdkDir) { return $null }
    $release = Join-Path $jdkDir "release"
    if (Test-Path $release) {
        $line = Get-Content $release -ErrorAction SilentlyContinue |
            Where-Object { $_ -match '^JAVA_VERSION=' } | Select-Object -First 1
        if ($line -and $line -match 'JAVA_VERSION="(\d+)') { return $Matches[1] }
    }
    $exe = Join-Path $jdkDir "bin\java.exe"
    if (Test-Path $exe) {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $banner = (& $exe -version 2>&1 | Out-String)
        } finally {
            $ErrorActionPreference = $prev
        }
        if ($banner -match '"(\d+)') { return $Matches[1] }
    }
    return $null
}

# The JDK 25 the project pins: the explicit path, then JAVA_HOME, then PATH, then the
# usual install locations.
function Resolve-Java([string]$explicit) {
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($explicit) { $candidates.Add($explicit) }
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
    foreach ($name in @("java.exe")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) { $candidates.Add((Split-Path -Parent (Split-Path -Parent $cmd.Source))) }
    }
    foreach ($userHome in @($env:USERPROFILE, $env:HOME)) {
        if (-not $userHome) { continue }
        $candidates.Add((Join-Path $userHome "scoop\apps\temurin25-jdk\current"))
        $candidates.Add((Join-Path $userHome "scoop\apps\temurin25-jdk\installed"))
        $candidates.Add((Join-Path $userHome ".jdks\temurin-25"))
    }
    $adoptium = "C:\Program Files\Eclipse Adoptium"
    if (Test-Path $adoptium) {
        Get-ChildItem $adoptium -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | ForEach-Object { $candidates.Add($_.FullName) }
    }
    foreach ($candidate in $candidates) {
        if (-not $candidate) { continue }
        if ((Get-JavaMajor $candidate) -eq "25") { return $candidate }
    }
    return $null
}

# Maven: the explicit path, then PATH, then the usual install locations.
function Resolve-Maven([string]$explicit) {
    if ($explicit -and (Test-Path $explicit)) { return $explicit }
    foreach ($name in @("mvn.cmd", "mvn")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
    }
    foreach ($userHome in @($env:USERPROFILE, $env:HOME)) {
        if (-not $userHome) { continue }
        foreach ($p in @("scoop\apps\maven\current\bin\mvn.cmd", ".m2\wrapper\dists\apache-maven\bin\mvn.cmd")) {
            $candidate = Join-Path $userHome $p
            if (Test-Path $candidate) { return $candidate }
        }
    }
    foreach ($p in @("C:\Program Files\Apache\maven\bin\mvn.cmd", "C:\apache-maven\bin\mvn.cmd")) {
        if (Test-Path $p) { return $p }
    }
    return $null
}
