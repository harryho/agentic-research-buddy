# Corpus provenance (legacy corpus copy)

All files in this directory are **byte-for-byte copies** from the human's own
**rml-studio** project (`rml-studio/demo/flows` and `rml-studio/demo/data`), copied
2026-11-30 under the human's directive "can you copy other demo flows from rml-studio to
this repo" and the recorded scope ruling **"Corpus copy now"** (decisions register,
2026-11-30): importable legacy corpus, runnable demos untouched, v0.3 makes them run.
The 2026-11-29 amendment to **B2 ruling 3** covers carrying the human's real corpus data
with this provenance record.

## Flows (`flows/`)

Every one of these needs node kinds OUTSIDE the shipped 11-kind registry — they import
through `core.persist.RmlsImportAdapter` today (unmapped kinds arrive as inert
`legacy-note` placeholders with named warnings, never silently dropped), and become
runnable demos at **v0.3** (node-registry completion; version-plan G3 family).

| Flow | Node kinds needed (registry status) | Dataset | Notes |
|---|---|---|---|
| `nflx-forecast.rmls` | timeseries-build (`ATTR_TSBUILD_*`), ARIMA, forecast (`ATTR_FCAST_*`), evaluation-RMSE — all unmapped | `data/NFLX.csv` | time-series forecasting pipeline |
| `xgb-bigmart.rmls` | prepare (`ATTR_PREPARE_*`), gradient-boosting/XGB (`ATTR_XGB_*`), evaluation-XGB — all unmapped | `data/BigMart/Train.csv` | gradient-boosting sales regression |
| `mlr3-iris.rmls` | mlr3 learner (`ATTR_MLR3_*`), evaluation — unmapped | `data/iris.csv` | external-learner classification |
| `nnet-iris.rmls` | split (`ATTR_SPLIT_*`), neural-net (`NN`), predict, evaluation — unmapped | `data/iris.csv` | NOTE: differs from the trimmed test fixture at `src/test/resources/legacy/nnet-iris.rmls` (that fixture is a cut-down variant for `RmlsImportTest`) |
| `neuralnet-iris.rmls` | split, neuralnet (`ATTR_NN_*`), evaluation — unmapped | `data/iris.csv` | neural-net classification |

## Data (`data/`)

Descriptions read from the files themselves; ultimate origins where not self-evident are
labelled **Inferred**. Nothing was invented or altered.

| File | Description (from headers) | Origin |
|---|---|---|
| `NFLX.csv` | `Date,Open,High,Low,Close,Adj Close,Volume` — daily prices from 2002-05-23 | historical Netflix (NFLX) price series (Inferred); byte-for-byte from rml-studio |
| `iris.csv` | `"Sepal.Length","Sepal.Width","Petal.Length","Petal.Width","Species"` | Fisher's iris (Inferred); byte-for-byte from rml-studio. Distinct from the reformatted copy shipped in `src/main/resources/demo/data/` |
| `abalone.data` | headerless: sex, 7 measurements, rings | UCI abalone (Inferred); byte-for-byte from rml-studio. No flow in `demo/flows` references it — carried per the human's "include loose datasets" ruling |
| `synth4.csv` | `"x1","x2","x3","x4","label"` | synthetic (Inferred — added to rml-studio `demo/data` on 2026-11-30). No flow references it — carried per the same ruling |
| `BigMart/Train.csv` | `Item_*` / `Outlet_*` features + sales target | BigMart sales-prediction dataset (Inferred); byte-for-byte from rml-studio |
