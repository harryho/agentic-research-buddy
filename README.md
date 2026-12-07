# Agentic Research Buddy (WIP)

> **Work in progress.** This repository is an experiment, not a released product. Parts of it
> are unfinished, the interface is still being built, and things will move. Pull it if you
> want to watch the work — not because it is ready to use.

Chat with an AI agent about your local CSV data. With a provider configured, the agent
proposes an analysis flow, you confirm it, an embedded engine runs it, and a run log shows
every step. Local-first, single-process desktop app: no account, no server, no telemetry.
The only network call is the LLM provider you configure — and none is configured out of the
box, so the app ships in its offline mode until you point it at an endpoint. A local model
(LM Studio or Ollama) works the same way and keeps every call on this machine.

The [v0.5 walkthrough](#v05-walkthrough) below follows the whole loop: provider setup, an
agent-built flow, the confirm, and a completed run.

## The target UI

![Target interface: agent chat, flow canvas, run log, and research flow library](screenshots/ui-sketch.png)

`ui-sketch.png` is the expectation, not the shipped state. The picture shows the four
regions the app is being built around:

1. **Agent chat** — the agent clarifies the request and hands back a requirements card that
   the human confirms. Nothing runs before that confirmation.
2. **Flow canvas** — the flow the agent built, laid out as a graph and editable by hand
   afterwards.
3. **Run log** — the live output of a run, `info` / `warn` / `error`, clickable to diagnose a
   failing node.
4. **Research flows** — demo flows, your projects, saved canvas maps, and the flow selected
   right now.

The shipped v0.5 carries the four regions, the gated run controls, the completed right
pane, and the chat as the front door: a tab per flow plus a scratch conversation, attached
datasets and flows, explain actions with citations, and a model catalog for real providers.
The agent can assemble a flow from the conversation and manage the library, but every write
stays a staged proposal until the human confirms it. Treat the sketch as the direction of
travel rather than a pixel-perfect screenshot.

## v0.5 walkthrough

Four screenshots, in order, from the shipped v0.5 build — the whole loop from provider setup
to a completed run.

### 1. Configure the model (prerequisite)

![Model setup: choose a provider, enter the API base URL and key, test the connection](screenshots/v0.5-model-setup.png)

The agent needs a model before it can do anything. Open **model setup** and pick one of the
shipped providers — Claude (Anthropic), OpenAI, Z.ai (Zhipu), DeepSeek, Kimi (Moonshot),
Mimo (Xiaomi), MiniMax, OpenRouter (the full model catalog), OpenCode Zen, Kilo Gateway,
LM Studio or Ollama (local), or a custom OpenAI-compatible endpoint. You supply only the
**API base URL** and the **API key**; the models, context windows, output budget and retry
policy come with the preset. **Test connection** makes a real probe against the endpoint
and proves URL, key and model in one go — a reasoning model that answers with thinking only
still counts as connected, and a refusal or an unreachable endpoint is reported honestly.
Local models are first-class too: the **LM Studio** preset (`http://localhost:1234/v1`) and
the **Ollama** preset (`http://localhost:11434/v1`) need no key, so model setup accepts a
model running on this machine and every call stays local; any other local OpenAI-compatible
server works through the custom endpoint. The key stays local in
`config/model-setup.json` and is masked in the UI.

### 2. Ask the agent to build the flow

![Agent chat: a valid prompt asks for a flow; the agent stages a proposal](screenshots/v0.5-agent-create-flow-step-1.png)

Describe the analysis you want — the dataset, the target and the flow you have in mind. The
agent grounds the answer in the attached data and the node registry, names the model it used,
and returns a **staged proposal**. Nothing is built or run yet.

### 3. Confirm and apply the research flow

![The confirmed flow on the canvas: six wired nodes, with the run gate ready](screenshots/v0.5-agent-create-flow-step-2.png)

Review the proposal and **confirm** it. The confirm gate is a structural invariant in the
engine core, not a UI convention: the flow only reaches the canvas and the library after an
explicit human confirm, and a stale proposal is refused rather than landing partially.

### 4. Run the flow to completion

![Run completed: the run log shows each step and the artifacts are rendered](screenshots/v0.5-agent-create-flow-run-completed.png)

Run the confirmed flow. The run log streams every step (`info` / `warn` / `error`, clickable
to diagnose a failing node) and the artifact panel renders the outputs — here the run
finishes and the results are in hand.

## What is in the repo today (v0.5)

![The shipped app v0.5](screenshots/v0.5-library.png)

- **Flow engine** (`core.engine`) — typed node executors, a scheduler, and a confirm gate
  that is a structural invariant in the engine core, not a UI convention. The v0.5 registry
  ships sixteen node types: import, cleaning and preparation, OLS, k-NN, random forest,
  boosted regression, SVM, prediction tables, residual and scatter plots, evaluation
  (classification and regression), equations, and standard/explanation-model reports.
- **Node registry** (`core.registry`) — node types with typed parameter descriptors, so new
  nodes can be added without touching the engine.
- **Agent loop** (`agent`) — provider adapters for a deterministic offline double, the
  shipped demo reply, any OpenAI-compatible endpoint, and Anthropic's Messages API. A model
  catalog stores providers, models, retry policy and output budget: Claude (Anthropic) and
  OpenAI ship first-class, alongside presets for Z.ai, DeepSeek, Kimi, Mimo, MiniMax,
  OpenRouter, OpenCode Zen, Kilo Gateway, LM Studio, Ollama and a custom endpoint, and a new
  preset folds into an existing saved catalog. Responses are grounded and citable; the
  chat keeps a tab per flow plus a scratch conversation, attaches datasets and flows, and
  explains a node or a result. The agent can assemble or extend a flow from the
  conversation (the confirmed card delivers the flow document) and can propose library
  operations. Every write is a staged proposal; nothing touches disk or runs before the
  human confirms.
- **Desktop UI** (`ui`) — Swing shell on FlatLaf: tabbed chat, canvas with gesture editing,
  run-log dock, library tree, a model-catalog dialog, and an artifact panel for rendered
  output.
- **Workspace persistence** (`core.persist`) — flows as JSON, run logs as JSONL, datasets as
  CSV.
- **Library** (`core.persist`, `ui.library`) — a folder tree over your projects and the
  read-only demos, the flow operations (rename, move, duplicate, delete), a metadata card
  carrying origin, version, last-run state and the thread link, and a recently-run list
  across flows. Delete asks for the human's confirmation, and every operation refuses a
  shipped demo. The agent proposes library operations through the same confirm cards; a
  stale proposal is refused rather than landing partially, and every landed mutation —
  human or agent — writes one row to `library/audit.jsonl`.
- **Research maps** (`core.persist`) — canvas views (nodes, wires, parameters) save as
  storyboards and reopen identically, so a layout survives across sessions.
- **Demos** — nine shipped read-only flows: grad-rate OLS plus a seeded forest, boosted
  regression on BigMart, k-NN on iris, a learner chain on the legacy iris table, SVM on the
  colon dataset, and alumni/audit/enquirer/x4capital analyses imported from the legacy
  corpus. Three case-study projects seed on first launch. Their data is in
  `src/main/resources/demo/data/`; the app resolves a dataset by file name inside the run
  directory, so copy the file you want into your workspace before running that demo.
- **Legacy `.rmls` import and export** — imports legacy flows whose nodes map to registry
  equivalents as buildable flows; unknown legacy nodes import as inert placeholders with
  warnings, so nothing is silently dropped. Export writes the same adapter shape, and the
  ancestor's own `alumni.rmls` survives import → export → import. The test fixtures under
  `src/test/resources/legacy/` are inert XML — the importer reads their structure and never
  executes them. A small legacy corpus under `src/test/resources/legacy/corpus/` exercises
  the importer against the real flow files, and six of its flows now ship as runnable demos.
- **Packaging** — a per-user Windows installer and an application image, both bundling the
  runtime. The installer profile trims unused platform natives and the DuckDB driver.

## Build

Requires Temurin JDK 25 and Maven 3.10. The one command that compiles, runs the test
suites, checks formatting, and writes the coverage report:

```powershell
scripts\verify.ps1
```

or, directly:

```bash
mvn -B clean verify
```

## Run

Build the packaged app (the runtime is bundled, so no JDK is needed on the machine that
runs it):

```bash
mvn -B -Pinstaller -Dinstaller.cfg=scripts/installer-appimage.cfg clean package
target/installer/AgenticResearchBuddy/AgenticResearchBuddy.exe workspace
```

Drop the `-Dinstaller.cfg` flag to build the per-user MSI instead — that leg needs the WiX
toolset extension on the build machine (`wix extension add -g WixToolset.Util.wixext`) and
is the less travelled path. The packaged launcher also runs a headless smoke pass —
`AgenticResearchBuddy.exe smoke <workspace-dir>` — and `scripts/install-smoke.ps1` walks
install, launch, demo run, artifacts, uninstall, and asserts no surviving process.

Or launch it with the run script — it prefers the packaged app image and falls back to the
built classes:

```powershell
scripts\run.ps1
scripts\run.ps1 -Fresh     # a clean workspace
```

`scripts\package-refresh.cmd` does the whole refresh in one command: gate, package,
application image, packaged-content check, and both smoke legs. See
[package-refresh.md](package-refresh.md) for the flags and exit codes.

## Agent providers are configuration

`fake` (deterministic offline double), `demo` (the shipped honest canned reply), any
OpenAI-compatible chat endpoint, or Anthropic's Messages API — same loop, same grounding,
byte for byte. The model catalog manages providers and their models, retry policy and output
budget: Claude (Anthropic) and OpenAI ship first-class, with presets for Z.ai (Zhipu),
DeepSeek, Kimi (Moonshot), Mimo (Xiaomi), MiniMax, OpenRouter (the full model catalog),
OpenCode Zen, Kilo Gateway, LM Studio and Ollama (local), and a custom endpoint; you supply
only the base URL and the key. Local models are providers like any other: the **LM Studio**
and **Ollama** presets point at `localhost`, need no key, and keep every call on the machine
— model setup accepts them exactly like a cloud provider. **Test connection** is a
real probe against the endpoint — a reasoning model that answers with thinking only still
counts as connected, and a refusal or an unreachable endpoint is reported honestly. Refusals
are never retried, and an unreachable provider disables the agent input while every other
capability keeps working.

What leaves the machine: with the shipped `demo` provider, nothing. With a configured
provider, the request carries the conversation, the registry digest, and the first rows of
each dataset — that is the one thing that goes over the wire. The API key is stored only in
the workspace's local model-setup file (`config/model-setup.json`), masked in the UI, and
never written to a flow, a run log, or a requirement thread.

## How this repository was made

This project is also an experiment in a **create harness**: a multi-agent loop with typed
roles, human decision gates, and review/verification passes, used to take the project from
intent to a working first milestone. The harness and its working notes are not part of this
public repository — only the code it produced is. The point of sharing it here is the
code, and the picture of where it is going.

## Status

v0.5 is in place and released (tag `v0.5.0`): engine and gate, canvas, library (folders,
flow operations, metadata card, recently-run, audit trail), the chat front door (tabs,
attached context, explain actions, agent-built flows, library proposals), a model catalog
with Claude and OpenAI first-class plus presets for Z.ai, DeepSeek, Kimi, Mimo, MiniMax,
OpenRouter, OpenCode Zen, Kilo Gateway, LM Studio and Ollama, an honest test-connection
probe, per-provider retry policy, a sixteen-node registry, nine demos plus case studies,
`.rmls` import and export, research-map storyboards, artifact rendering, and packaging. The
walkthrough above is the shipped loop; the test suite and formatting gate are green (248
tests, of which the six live provider legs skip without a key). Work continues towards v0.6
(corpus completion) and
the target UI above, so expect rough edges, missing pieces, and changing APIs.

## Licence

This project's own code is MIT — see [LICENSE](LICENSE).

Demo datasets are included for the shipped examples: the author's legacy research corpus
(alumni, audit, enquirer, x4capital, colon, grad-rate) plus publicly available reference
sets (Fisher's iris, UCI abalone, historical NFLX prices, and the BigMart sales data). The
third-party datasets keep their own terms; check the source before redistributing them.

One dependency is not: the SVM node uses [Smile](https://github.com/haifengl/smile) 4.3.0,
which is GPL-3.0, and it pulls in native maths libraries (OpenBLAS, ARPACK — BSD-3) that
are GPL-family or permissive. This repository publishes **source and demo data**, not built
binaries. If you build the installer and distribute the result, those licence terms apply
to the bundle. See [THIRD-PARTY-LICENSES.txt](THIRD-PARTY-LICENSES.txt) for the dependency
list.
