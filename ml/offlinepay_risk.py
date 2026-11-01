"""Reproducible synthetic risk experiment; never authorizes payments."""
import argparse
import json
import math
from pathlib import Path
import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (precision_score, recall_score, f1_score,
                             confusion_matrix, roc_auc_score)
from sklearn.model_selection import GroupShuffleSplit
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler
import joblib

FEATURES = ["amount", "balance_ratio", "recent_count"]
VERSION = "synthetic-logistic-v1"


def validate(values):
    if not isinstance(values, (list, tuple)) or len(values) != 3:
        raise ValueError("Expected amount, balance_ratio, recent_count")
    if any(isinstance(x, bool) or not isinstance(x, (int, float))
           or not math.isfinite(x) or x < 0 for x in values):
        raise ValueError("Features must be finite nonnegative numbers")
    if values[0] <= 0 or values[0] > 1_000_000 or values[1] > 1_000_000 or values[2] > 1_000_000:
        raise ValueError("Features outside simulator range")
    return values


def baseline(values):
    amount, ratio, count = validate(values)
    return min(100, 30 * (amount >= 5000) + 40 * (ratio >= 0.8) + 30 * (count >= 5))


def infer(model, values):
    values = validate(values)
    if not isinstance(model, dict) or model.get("features") != FEATURES or model.get("version") != VERSION:
        raise ValueError("Unsupported model schema")
    if any(not isinstance(model.get(key), list) or len(model[key]) != 3 for key in ("mean", "scale", "coefficients")):
        raise ValueError("Invalid preprocessing shape")
    parameters = [x for key in ("mean", "scale", "coefficients") for x in model[key]] + [model.get("intercept")]
    if any(isinstance(x, bool) or not isinstance(x, (int, float)) or not math.isfinite(x) for x in parameters):
        raise ValueError("Invalid model values")
    if any(x <= 0 for x in model["scale"]):
        raise ValueError("Invalid model parameters")
    logit = model["intercept"] + sum((x - mean) / scale * coef for x, mean, scale, coef in
                                    zip(values, model["mean"], model["scale"], model["coefficients"]))
    if not math.isfinite(logit):
        raise ValueError("Non-finite inference result")
    return 1 / (1 + math.exp(-max(-700, min(700, logit))))


def assess(model, values):
    """Advisory interface: unavailable models never produce a success score."""
    values = validate(values)
    try:
        score = infer(model, values)
    except ValueError:
        return {"status": "unavailable", "score": None, "reason": "invalid_model", "advisory_only": True}
    reasons = []
    if values[0] >= 5000:
        reasons.append("Amount is at least 5000 simulated units")
    if values[1] >= 0.8:
        reasons.append("Amount is at least 80% of the available simulated balance")
    if values[2] >= 5:
        reasons.append("At least five prior simulated sends in the recent window")
    contributions = {name: (x - mean) / scale * coef for name, x, mean, scale, coef in
                     zip(FEATURES, values, model["mean"], model["scale"], model["coefficients"])}
    return {"status": "available", "model_version": VERSION, "score": score,
            "baseline_score": baseline(values), "rule_explanations": reasons,
            "logit_contributions": contributions, "advisory_only": True}


def synthetic(seed=20261016, sessions=800):
    rng = np.random.default_rng(seed)
    groups = np.repeat(np.arange(sessions), 8)
    balance = np.repeat(rng.uniform(500, 20000, sessions), 8)
    amount = np.clip(rng.lognormal(6.8, 1.2, len(groups)), 1, 50000)
    ratio = amount / balance
    count = rng.poisson(3, len(groups)).astype(float)
    x = np.column_stack([amount, ratio, count])
    # Stochastic synthetic labels, not settlement decisions or real fraud labels.
    latent = -3.8 + amount / 9000 + 1.8 * ratio + 0.32 * count
    probability = 1 / (1 + np.exp(-np.clip(latent, -30, 30)))
    y = (rng.random(len(groups)) < probability).astype(int)
    return x, y, groups


def metrics(y, scores):
    predicted = np.asarray(scores) >= 0.5
    return {"precision": precision_score(y, predicted, zero_division=0),
            "recall": recall_score(y, predicted, zero_division=0),
            "f1": f1_score(y, predicted, zero_division=0),
            "confusion_matrix": confusion_matrix(y, predicted, labels=[0, 1]).tolist(),
            "roc_auc": roc_auc_score(y, scores) if len(set(y)) == 2 else None}


def train(output, model_path):
    x, y, groups = synthetic()
    train_ids, test_ids = next(GroupShuffleSplit(n_splits=1, test_size=0.25,
                                                random_state=20261016).split(x, y, groups))
    assert not set(groups[train_ids]) & set(groups[test_ids])
    pipeline = make_pipeline(StandardScaler(), LogisticRegression(max_iter=500, random_state=20261016))
    pipeline.fit(x[train_ids], y[train_ids])
    scaler, classifier = pipeline.steps[0][1], pipeline.steps[1][1]
    model = {"version": VERSION, "features": FEATURES, "threshold": 0.5,
             "mean": scaler.mean_.tolist(), "scale": scaler.scale_.tolist(),
             "coefficients": classifier.coef_[0].tolist(), "intercept": float(classifier.intercept_[0])}
    scores = pipeline.predict_proba(x[test_ids])[:, 1]
    exported_scores = [infer(model, row.tolist()) for row in x[test_ids]]
    assert np.allclose(scores, exported_scores, atol=1e-12)
    report = {"model_version": VERSION, "seed": 20261016, "synthetic_only": True,
              "train_rows": len(train_ids), "test_rows": len(test_ids),
              "train_sessions": len(set(groups[train_ids])), "test_sessions": len(set(groups[test_ids])),
              "positive_test_rows": int(y[test_ids].sum()),
              "classifier": metrics(y[test_ids], scores),
              "baseline": metrics(y[test_ids], [baseline(row.tolist()) / 100 for row in x[test_ids]]),
              "parity_example": {"features": x[test_ids[0]].tolist(), "score": float(scores[0])}}
    output.mkdir(parents=True, exist_ok=True)
    model_path.parent.mkdir(parents=True, exist_ok=True)
    model_path.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8")
    (output / "evaluation.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    joblib.dump(pipeline, output / "pipeline.joblib")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path("ml/artifacts"))
    parser.add_argument("--model", type=Path, default=Path("ml/model.json"))
    parser.add_argument("--predict", nargs=3, type=float, metavar=("AMOUNT", "BALANCE_RATIO", "RECENT_COUNT"))
    args = parser.parse_args()
    if args.predict is None:
        train(args.output, args.model)
    else:
        try:
            model = json.loads(args.model.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            model = None
        try:
            print(json.dumps(assess(model, args.predict), indent=2))
        except ValueError as error:
            parser.error(str(error))
