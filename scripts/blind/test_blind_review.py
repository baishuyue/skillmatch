"""Only fabricated ratings. They exercise the protocol; never count as reviewer evidence."""
import copy
from pathlib import Path
import tempfile
import unittest

import blind_review as br


class BlindReviewTest(unittest.TestCase):
    def setUp(self):
        self.pool = br.read(Path(__file__).with_name("demo.json"))
        self.manifest = {"nonce": "demo", "input": self.pool}
        self.pairs = br.all_pairs(self.manifest)

    def mock(self, role, relevance=("2", "0", "1"), pairs=None):
        rows = br.cards(self.manifest, role, self.pairs if pairs is None else pairs)
        return {"run": br.digest(self.manifest), "role": role, "reviewer": "TEST" + role,
                "attested": True, "ratings": [{"ref": ref, "relevance": relevance[j],
                "constraint": "clear", "action": "unknown", "reason": "合成单测，无真人评审"}
                for ref, (_, j), _ in rows]}

    def test_packet_omits_private_keys_and_renders_text_only(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory) / "pack"
            self.pool["jobs"][0]["tasks"] = "</script><b>demo</b>"
            code = br.freeze(self.pool, folder)
            for role in ("A", "B"):
                page = (folder / (role + ".html")).read_text()
                self.assertIn(code, page)
                for token in ("baseline", "alternative", "ranker_ref", "handcrafted",
                              "nonce", "</script><b>", '"C1"', '"P1"'):
                    self.assertNotIn(token, page)
            self.assertEqual(br.digest(br.read(folder / "private.json")), code)
            with self.assertRaises(FileExistsError):
                br.freeze(self.pool, folder)

    def test_full_pairs_and_distinct_aliases(self):
        a, b = self.mock("A"), self.mock("B")
        self.assertTrue({r["ref"] for r in a["ratings"]}.isdisjoint(r["ref"] for r in b["ratings"]))
        report, pending = br.compare(self.manifest, a, b)
        self.assertFalse(pending)
        self.assertEqual(report["pairs"], 3)
        self.assertEqual(report["same_before_resolution"]["relevance"], 3)
        self.assertEqual(report["rankings"]["alternative"]["Recall@5"], 1)
        self.assertLess(report["rankings"]["baseline"]["nDCG@5"],
                        report["rankings"]["alternative"]["nDCG@5"])

    def test_mixed_or_forged_incomplete_inputs_block_results(self):
        a, b = self.mock("A"), self.mock("B")
        for key, bad in [("attested", False), ("role", "A"), ("reviewer", a["reviewer"]),
                         ("run", "different"), ("ratings", []), ("ratings", b["ratings"] * 2)]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                br.compare(self.manifest, a, {**b, key: bad})
        for key, bad in (("relevance", "9"), ("action", "yes"), ("constraint", "pass"), ("reason", " ")):
            corrupt = copy.deepcopy(b)
            corrupt["ratings"][0][key] = bad
            with self.subTest(key=key), self.assertRaises(ValueError):
                br.compare(self.manifest, a, corrupt)

    def test_disagreement_requires_third_person_only_for_disputed_fields(self):
        a, b = self.mock("A"), self.mock("B", ("2", "2", "1"))
        report, pending = br.compare(self.manifest, a, b)
        self.assertEqual(pending, [(0, 1)])
        self.assertIsNone(report["rankings"])
        self.assertEqual(report["same_before_resolution"]["relevance"], 2)
        c = self.mock("C", pairs=pending)
        c["ratings"][0]["constraint"] = "conflict"
        resolved, rest = br.compare(self.manifest, a, b, c)
        self.assertEqual(resolved["rankings"]["baseline"]["top3_conflict"], 0)
        self.assertFalse(rest)
        with self.assertRaises(ValueError):
            br.compare(self.manifest, a, b, {**c, "reviewer": a["reviewer"]})
        with self.assertRaises(ValueError):
            br.compare(self.manifest, a, b, self.mock("C"))

    def test_declines_are_not_zero(self):
        votes = ("0", "X", "2")
        r, _ = br.compare(self.manifest, self.mock("A", votes), self.mock("B", votes))
        self.assertEqual(r["unknown_final"], 1)
        self.assertIsNone(r["rankings"])

    def test_no_positive_reported_separately(self):
        votes = ("0",) * 3
        r, _ = br.compare(self.manifest, self.mock("A", votes), self.mock("B", votes))
        v = r["rankings"]["baseline"]
        self.assertEqual(v["no_positive"], 1)
        self.assertEqual(v["Recall@5"], 0)
        self.assertIsNone(v["Recall@5_defined"]["mean"])
        self.assertEqual(v["nDCG@5_defined"]["profiles"], 0)

    def test_content_or_candidate_drift_rejected(self):
        a, b = self.mock("A"), self.mock("B")
        self.pool["profiles"][0]["baseline"].reverse()
        with self.assertRaises(ValueError):
            br.compare(self.manifest, a, b)
        self.pool["profiles"][0]["alternative"] = ["C1", "C1", "C2"]
        with self.assertRaises(ValueError):
            br.validate(self.pool)

    def test_authorized_pool_requires_explicit_proof_and_dates(self):
        self.pool["mode"] = "holdout"
        with self.assertRaises(ValueError):
            br.validate(self.pool)
        self.pool.update(job_rights_ref="unit-test", attribution="unit-test", review_until="2100-01-01", as_of="2026-01-01")
        with self.assertRaises(ValueError):
            br.validate(self.pool)
        self.pool["consent_ref"] = "unit-test"
        br.validate(self.pool)
        self.pool["review_until"] = "2026-01-01"
        with self.assertRaises(ValueError):
            br.validate(self.pool)

    def test_precheck_never_produces_rankings(self):
        self.pool["unranked"] = True
        with self.assertRaises(ValueError):
            br.validate(self.pool)
        for key in ("guidance", "alternative", "baseline"):
            self.pool["profiles"][0].pop(key)
        r, _ = br.compare(self.manifest, self.mock("A"), self.mock("B"))
        self.assertEqual(r["status"], "precheck_only")
        self.assertIsNone(r["rankings"])


if __name__ == "__main__":
    unittest.main()
