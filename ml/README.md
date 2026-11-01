# Synthetic fraud-risk baseline

This is an offline experiment using synthetic data only. Its exported JSON model powers the dashboard's advisory risk preview through Java inference; it is not connected to settlement and cannot authorize payments. No real accounts, transaction data or credentials are used.

## Windows commands

From the repository root (Python 3.12):

```powershell
python -m venv .venv-ml
.\.venv-ml\Scripts\python.exe -m pip install -r ml/requirements.txt
.\.venv-ml\Scripts\python.exe -m unittest discover -s ml -p 'test_*.py' -v
.\.venv-ml\Scripts\python.exe ml/offlinepay_risk.py
.\.venv-ml\Scripts\python.exe ml/offlinepay_risk.py --predict 500 0.1 2
```

The environment already exists in this workspace. Do not recreate it to resume normal work. Global Anaconda packages were left unchanged after an existing NumPy/SciPy incompatibility was observed.

Training writes versioned preprocessing/coefficients to `ml/model.json`, a locally generated scikit-learn pipeline to ignored `ml/artifacts/pipeline.joblib`, and evaluation to `ml/artifacts/evaluation.json`. The checked-in candidate `ml/evaluation.json` records the verified run; compare it after retraining before replacing it. Load only your own trusted joblib artifacts. JSON inference does not deserialize Python objects.

## Features, labels and split

Version `synthetic-logistic-v1`, random seed `20261016`, 800 synthetic sessions with 8 rows each. Features are simulated amount, amount divided by simulated available balance, and prior-send count in a recent window. When integrated, the balance must be sampled before settlement, and recent count must exclude the candidate payment.

Amounts are clipped log-normal samples; balances are sampled per session; counts are Poisson samples. Labels are Bernoulli draws from:

`sigmoid(-3.8 + amount / 9000 + 1.8 * balance_ratio + 0.32 * recent_count)`.

These are invented risk labels with noise, not observed fraud. They deliberately favor a logistic model and overlap with the baseline's assumptions. Good performance here measures fit to this synthetic process, not financial effectiveness.

The fixed group split assigns 600 complete sessions (4800 rows) to training and 200 (1600 rows) to held-out evaluation. No session crosses the split. StandardScaler is fitted only on training rows. Logistic regression uses a fixed configuration and threshold 0.5; no threshold or model tuning on held-out data was performed. There are 224 positives in the held-out set. No settlement status or target label is an input feature.

The rule baseline adds 30 points for amount >= 5000, 40 for balance ratio >= 0.8, and 30 for count >= 5. At evaluation, >= 50 points is positive. Its score is an ordinal heuristic, not a calibrated probability.

## Verified evaluation (2026-10-17)

| Method | Precision | Recall | F1 | ROC-AUC |
| --- | ---: | ---: | ---: | ---: |
| Rule baseline | 0.7500 | 0.2813 | 0.4091 | 0.7531 |
| Logistic classifier | 0.7901 | 0.2857 | 0.4197 | 0.8213 |

Confusion matrices are `[[TN, FP], [FN, TP]]`: baseline `[[1355, 21], [161, 63]]`; classifier `[[1359, 17], [160, 64]]`. Recall is low: the classifier misses 160 of 224 synthetic positives at the fixed threshold. Do not describe this as a validated real-world fraud detector.

The exported JSON inference matches scikit-learn probabilities across all 1600 held-out samples within `1e-12`. Ten unit tests cover malformed input, baseline thresholds, reproducible generation, invalid/missing model handling, known logistic output, explanations, saved-model parity and shared Java/Python fixtures.

## Inference contract and remaining work

`assess(model, [amount, balance_ratio, recent_count])` returns `status`, advisory score, version, baseline score, rule explanations and per-feature contributions to the logistic score. Invalid features raise ValueError. Invalid or missing model returns `status: unavailable` and `score: null`; it never fabricates a low-risk score. The CLI supports `--model PATH --predict AMOUNT BALANCE_RATIO RECENT_COUNT`.

The dashboard now calls `POST /api/risk/preview`. Java evaluates this same exported JSON model with the same feature order, scaler and coefficients; no Python process or additional model artifact is required at runtime. The configured resource defaults to `file:ml/model.json` relative to the working directory; override with `--offlinepay.risk.model=file:C:/path/to/model.json`. The small model is read on each request, and missing, malformed, unsupported or nonfinite model data produces unavailable, never a fallback score.

Features come from the draft amount, current sender balance and simulator journal's prior sends in the last 60 seconds, excluding the candidate. Zero/nonpositive balance produces unavailable rather than an invented ratio. Inputs beyond the existing schema's 0–1,000,000 bounds are unavailable. The category uses the exported 0.5 threshold; below threshold does not establish safety. Previews do not alter payment state, and mandatory signature/replay/balance controls remain independent.

Ten Python unit tests now include six shared Java/Python parity fixtures tied to the model SHA-256. The dashboard shows advisory score, category, snapshot inputs and synthetic limitations, with loading/validation/unavailable/error states. Dashboard rendering and risk states were checked in one connected browser; see ../docs/UI_VALIDATION.md for coverage and remaining cross-browser/screen-reader checks. Delivery/replay patterns, validation outcomes, alerts and richer time-sequence features remain deferred; avoid post-outcome leakage in any future model version.
