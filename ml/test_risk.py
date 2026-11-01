import unittest
from offlinepay_risk import assess, baseline, infer, synthetic, FEATURES, VERSION
import numpy as np


class RiskTests(unittest.TestCase):
    def test_java_parity_fixtures_match_python_and_saved_model(self):
        import hashlib
        import json
        from pathlib import Path
        root = Path(__file__).resolve().parent.parent
        model_bytes = (root / "ml/model.json").read_bytes()
        fixtures = json.loads((root / "src/test/resources/risk-parity.json").read_text())
        self.assertEqual(fixtures["model_sha256"], hashlib.sha256(model_bytes).hexdigest())
        for example in fixtures["examples"]:
            with self.subTest(features=example["features"]):
                self.assertAlmostEqual(example["score"], infer(json.loads(model_bytes), example["features"]), places=12)

    def test_malformed_input(self):
        for values in ([], [1, 2], [-1, 1, 1], [1, float("nan"), 1], [1, 1, float("inf")], [True, 1, 1], ["10", 1, 1]):
            with self.subTest(values=values), self.assertRaises(ValueError):
                baseline(values)

    def test_baseline_thresholds(self):
        self.assertEqual(0, baseline([10, 0.1, 0]))
        self.assertEqual(100, baseline([6000, 1, 8]))

    def test_reproducibility(self):
        a, b, c = synthetic(sessions=5)
        x, y, z = synthetic(sessions=5)
        np.testing.assert_array_equal(a, x)
        np.testing.assert_array_equal(b, y)
        np.testing.assert_array_equal(c, z)

    def test_invalid_model_fails(self):
        with self.assertRaises(ValueError):
            infer({}, [10, 0.1, 0])
        with self.assertRaises(ValueError):
            infer(dict(version=VERSION, features=FEATURES, mean=[0]*3,
                       scale=[0]*3, coefficients=[1]*3, intercept=0), [10, 0.1, 0])

    def test_inference_known_logistic(self):
        model = dict(version=VERSION, features=FEATURES, mean=[0]*3,
                     scale=[1]*3, coefficients=[0]*3, intercept=0)
        self.assertEqual(0.5, infer(model, [10, 0.1, 0]))

    def test_model_failures_return_unavailable_not_low_risk(self):
        for model in (None, [], {}, {"version": VERSION, "features": FEATURES, "mean": None}):
            with self.subTest(model=model):
                result = assess(model, [10, 0.1, 0])
                self.assertEqual("unavailable", result["status"])
                self.assertIsNone(result["score"])

    def test_non_numeric_model_parameters_are_rejected(self):
        model = dict(version=VERSION, features=FEATURES, mean=[0]*3,
                     scale=[1]*3, coefficients=["wrong", 0, 0], intercept=0)
        self.assertEqual("unavailable", assess(model, [10, 0.1, 0])["status"])

    def test_assessment_explains_baseline_without_authorizing_payment(self):
        model = dict(version=VERSION, features=FEATURES, mean=[0]*3,
                     scale=[1]*3, coefficients=[0]*3, intercept=0)
        result = assess(model, [6000, 1, 8])
        self.assertEqual(100, result["baseline_score"])
        self.assertEqual(3, len(result["rule_explanations"]))
        self.assertTrue(result["advisory_only"])

    def test_saved_model_matches_recorded_evaluation_example(self):
        import json
        from pathlib import Path
        root = Path(__file__).parent
        model = json.loads((root / "model.json").read_text())
        example = json.loads((root / "evaluation.json").read_text())["parity_example"]
        self.assertAlmostEqual(example["score"], infer(model, example["features"]), places=12)


if __name__ == "__main__":
    unittest.main()
