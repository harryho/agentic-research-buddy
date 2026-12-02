# Shared build preparation. Dot-source this before any clean:
#
#   . (Join-Path $PSScriptRoot "build-prep.ps1")
#
# A clean dies on two things, and both have bitten this repo before:
#
#  - jpackage marks the packaged launcher read-only, and a read-only file cannot be
#    deleted - so `mvn clean` fails on target\installer\...\AgenticResearchBuddy.exe;
#  - a running studio holds that same executable (and target\classes), so the delete
#    fails with "the process cannot access the file".
#
# Both are cleared here, so every clean - the gate, the package refresh - starts from a
# deletable tree.

function Stop-RunningStudio {
    $stopped = 0
    foreach ($p in @(Get-Process -Name "AgenticResearchBuddy" -ErrorAction SilentlyContinue)) {
        Write-Host ("[{0:HH:mm:ss}] closing the running studio (pid {1}) - it holds the build output" -f (Get-Date), $p.Id)
        try { $p.CloseMainWindow() | Out-Null; Start-Sleep -Milliseconds 800 } catch { }
        if (-not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
        $stopped++
    }
    foreach ($p in @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
            Where-Object { $_.CommandLine -like "*ui.StudioShell*" })) {
        Write-Host ("[{0:HH:mm:ss}] closing the dev-launched studio (pid {1}) - it holds target\classes" -f (Get-Date), $p.ProcessId)
        Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
        $stopped++
    }
    return $stopped
}

function Clear-ReadOnlyBuildOutput([string]$root) {
    if (-not $root -or -not (Test-Path $root)) { return 0 }
    $cleared = 0
    Get-ChildItem $root -Recurse -File -Force -ErrorAction SilentlyContinue |
        Where-Object { $_.Attributes -band [System.IO.FileAttributes]::ReadOnly } |
        ForEach-Object {
            try {
                $_.Attributes = $_.Attributes -bxor [System.IO.FileAttributes]::ReadOnly
                $cleared++
            } catch { }
        }
    return $cleared
}

function Prepare-Build([string]$root) {
    $stopped = Stop-RunningStudio
    if ($stopped -gt 0) {
        Write-Host ("[{0:HH:mm:ss}] preflight: closed {1} running studio process(es)" -f (Get-Date), $stopped)
    }
    $cleared = Clear-ReadOnlyBuildOutput $root
    if ($cleared -gt 0) {
        Write-Host ("[{0:HH:mm:ss}] preflight: cleared the read-only attribute on {1} build file(s) - a read-only file cannot be deleted" -f (Get-Date), $cleared)
    }
}
