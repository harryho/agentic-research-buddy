# Demo data provenance

All datasets in this directory come from the human's own **rml-studio** project
(`rml-studio/demo/data`), carried into this repository as shipped demo content by the
human's scope decision "Build it into v0.1" (decisions register, 2026-11-29). That row
amends **B2 ruling 3** (synthetic-only data): the human's own legacy-corpus datasets may
ship with this provenance record.

| File | Origin flow | Format | Notes |
|---|---|---|---|
| `alumni1.txt` | alumni.rmls | tab-separated | 48 US schools: School, StudentFacultyRatio, AlumniGivingRate |
| `Audit.txt` | Audit.rmls | tab-separated | audit cases: Delay, Industry, Public, Quality, Finished (numeric; Industry is a 0/1 flag) |
| `Enquirer.txt` | Enquirer.rmls | tab-separated | school districts: Rank, School District, County, % Passed, % on ADC, % Free Lunch, Median Income |
| `X4capital.txt` | X4capital.rmls | comma-separated, quoted headers | P, MC, IC, SoC, SpC (all numeric) |
| `GradRate1.txt` | (reference for gradrate-ols) | tab-separated | graduation-rate table; the gradrate-ols demo reads `gradrate.csv` |
| `iris.csv` | iris-knn (the v1 archetype) | comma-separated | Fisher's iris with renamed lowercase columns; shipped for the iris-knn demo |
| `colon.csv` | colon-svm (the v1 archetype) | comma-separated | gene-expression table; shipped for the colon-svm demo |
| `bigmart-train.csv` | xgb-bigmart.rmls | comma-separated | BigMart sales: 8523 rows, 12 columns, target Item_Outlet_Sales (the corpus file `BigMart/Train.csv`, byte-for-byte) |
| `iris-rmls.csv` | mlr3-iris.rmls | comma-separated | Fisher's iris with the quoted R-style header (the corpus `iris.csv`, byte-for-byte; named apart from `iris.csv` because the two copies differ) |
| `NFLX.csv`, `abalone.data`, `synth4.csv` | other rml-studio experiments | various | present in the corpus, not used by v1 demos |

No dataset was invented or altered; values are byte-for-byte copies of the human's files.
