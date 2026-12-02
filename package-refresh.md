# Package refresh

One command that rebuilds the installable app from the current tree, proves the packaged
content, and runs the install smoke legs. Use it whenever you want the *installed* app to
match the source you just changed — before judging the UI, before a walkthrough, before
shipping a release.

## Quick start (Windows)

Double-click:

    scripts\package-refresh.cmd

or from a shell:

    powershell -ExecutionPolicy Bypass -File scripts\package-refresh.ps1

or from WSL:

    cmd.exe /c "powershell -ExecutionPolicy Bypass -File scripts\package-refresh.ps1"

The script prints a summary at the end and exits `0` only when every leg it ran passed.

## What it does

| Step | Action | Notes |
|---|---|---|
| 0 | Finds JDK 25 and Maven | The host `java` is often another major version; the script pins a Temurin 25 and refuses anything else. Override with `-JavaHome` / `-Maven`. |
| 0b | Preflight | Closes a running studio (installed or dev-launched) — it holds the packaged launcher and `target\classes`, which blocks the clean — and clears the read-only attribute that jpackage puts on the packaged launcher, because a read-only file cannot be deleted. |
| 1 | `mvn -B clean verify` | The project gate: compile, suites, format check, coverage. A red gate stops the refresh — nothing is packaged from a red build. |
| 2 | `mvn -B -Pinstaller -DskipTests package` | Builds the jar and `target\package\`, then jpackage. With the WiX toolset present this produces the per-user MSI; without it, the application image is produced instead. |
| 3 | `jpackage @scripts\installer-appimage.cfg` | The application image (bundled runtime, no JDK needed on the machine that runs it). |
| 4 | Packaged content check | Reads the packaged jar: entry point, shipped demo flows, and the alumni demo's shape (6 nodes / 5 wires). Fails loudly if the jar does not carry the current demos. |
| 5 | Install smoke legs | `scripts\install-smoke.ps1` for the application image and for the MSI: install → launch → project → demo run → artifacts in open formats → uninstall → no surviving process. |

Typical total: about 6–10 minutes (the gate dominates).

Exit codes: `0` every leg that ran passed (a skipped gate prints `gate: SKIPPED`),
`1` the gate failed (nothing packaged), `2` tooling or packaging failure, `3` the packaged
content did not match, `4` a smoke leg failed.

## Flags

| Flag | Effect |
|---|---|
| `-SkipGate` | Skip `clean verify`. The packaged tree is then **not** proven green — use only when the gate ran minutes earlier. |
| `-SkipAppImage` | Skip packaging and jpackage; only the content check and smoke legs run against whatever is already in `target\`. |
| `-SkipMsi` | Skip the MSI install smoke leg (the MSI itself is still built). The leg is skipped automatically when the WiX toolset is unusable. |
| `-SkipSmoke` | Skip both install smoke legs (faster when you only want the artifacts). |
| `-JavaHome <path>` | Use a specific JDK (must be a JDK 25). |
| `-Maven <path-to-mvn.cmd>` | Use a specific Maven. |

## What you get

| Artifact | Path |
|---|---|
| Application image | `target\installer\AgenticResearchBuddy\AgenticResearchBuddy.exe` |
| Per-user MSI | `target\installer\AgenticResearchBuddy-0.2.0.msi` (~117 MB) |
| Packaged jar (staged input) | `target\package\research-buddy.jar` |

The installer carries only what the app can load: the DuckDB JDBC driver Smile drags in
(73 MB, used by exactly one Smile class this app never calls) is excluded, and the Linux and
macOS native jars are trimmed away — the staged library is 84 MB instead of 196 MB.

## After the refresh

1. **Install**: run the MSI (per-user; it is unsigned by the current ruling, so SmartScreen
   warns on first install — allow it), or skip installing and launch the application image
   exe directly.
2. **Launch it**: `powershell -ExecutionPolicy Bypass -File scripts\run.ps1` — the run
   script prefers the packaged app image and falls back to the built classes; `-Fresh`
   starts from an empty workspace, `-Workspace <path>` points it at another one.
3. **Your workspace**: the studio keeps its workspace under the working directory
   (`workspace\`). Shipped demos re-seed themselves when the copy in your library lags the
   build, so a demo you open shows the current flow. To force a fresh copy anyway, delete
   `workspace\library\demo\*.flow.zip` and restart the app.
4. **Judge the app**: open the `alumni` demo from the tree — it draws six nodes
   (Importing Data → SR → OLSE → R-square → P-value → STD) and the run reports the
   regression statistics (adjusted R² ≈ 0.5414, R² ≈ 0.5512, slope p ≈ 1.5e-09).

## Troubleshooting

| Symptom | Fix |
|---|---|
| `no Temurin JDK 25 found` | Pass `-JavaHome C:\path\to\jdk-25`, or install Temurin 25. The host `java` may be a different major version — that is why the script pins one. |
| `no Maven found` | Pass `-Maven C:\path\to\maven\bin\mvn.cmd`. |
| `wix : not usable` — MSI skipped | Install the WiX toolset v4+ and its jpackage extension: `wix extension add -g WixToolset.Util.wixext/6.0.0`. The application image does not need WiX. |
| SmartScreen warning on install | The MSI is unsigned by the current ruling (signing deferred, not skipped). Install silently with `msiexec /i <msi> /qn` if the prompt blocks you. |
| `execution of scripts is disabled` | Run through the `.cmd` wrapper, or `powershell -ExecutionPolicy Bypass -File ...`. |
| Smoke leg FAIL | Read the `[smoke] FAIL:` line: it names the missing artifact or the failing step. The leg asserts the packaged app installs, runs, and leaves no process behind. |
| Gate fails at the clean step (`Failed to delete ...\AgenticResearchBuddy.exe`) | The packaged launcher comes out of jpackage with the read-only attribute, and a read-only file cannot be deleted. The script clears that attribute before the clean; if it recurs, the file is also held by a running studio — close it and re-run. |

## What this does not do

The refresh is machine evidence only: it proves the build is green, the installer is
reproducible, and the packaged content is current. Judging the running app against the
target artifacts — and signing the release off — stays with the human owner.
