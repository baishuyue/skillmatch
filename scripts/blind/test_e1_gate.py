"""Fabricated protocol fixtures only. No models, learner data or reviewer evidence."""
import copy
from contextlib import redirect_stdout
from datetime import timedelta, timezone
import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import blind_review as br
import e1_gate as gate

NOW = gate.utc("2026-12-16T00:00:00Z")


def fixture(n=200):
    # Some negative tests simulate claimed metadata. Never send a winning
    # fixture through the trusted path or write an approval to the repository.
    data = {"mode": "holdout", "as_of": "2021-01-02", "review_until": "2099-01-01",
            "job_rights_ref": "fixture", "consent_ref": "fixture",
            "attribution": "fixture", "ranker_ref": "DO-NOT-EXPORT",
            "e1": {"origin": "human_holdout", "parameters_frozen_at": "2021-01-01T00:00:00Z",
                   "snapshot_at": "2021-01-02T00:00:00Z", "sealed_at": "2021-01-02T00:01:00Z"}}
    data["jobs"] = [{"id": str(i), "title": "example", "tasks": "task", "credit": "fixture",
                     "published_at": "2021-01-01T23:59:00Z", "requirements_sha256": br.digest(i)}
                    for i in range(6)]
    ids = [j["id"] for j in data["jobs"]]
    data["profiles"] = [
        {"id": br.digest(["fixture", i]), "summary": "fabricated",
         "levels": {} if i < 10 else {"1": 1, "2": 2} if i < 50 else {"1": 1, "2": 2, "3": 5},
         "sector": gate.SECTORS[min(i // 40, 2)],
         "baseline": ids[1:] + ids[:1], "alternative": ids.copy(),
         "guidance": dict.fromkeys(ids, "none")} for i in range(n)]
    for name, algorithm in gate.ARMS.items():
        data["e1"][name] = {"algorithm": algorithm, "artifact_sha256": br.digest(algorithm),
                            "snapshot_sha256": gate.snapshot_digest(data),
                            "output_sha256": gate.output_digest(data, name)}
    return {"version": 1, "nonce": "f" * 32, "input": data}


def grade(value):
    return {"relevance": value, "constraint": "clear", "action": "unknown"}


def ballot(obj, role, pairs, value="2"):
    return {"role": role, "reviewer": "MOCK" + role, "attested": True,
            "run": br.digest(obj), "ratings": [
                {"ref": ref, **grade(value if j == 0 else "0"), "reason": "fabricated"}
                for ref, (_, j), _ in br.cards(obj, role, pairs)]}


def approval(obj, votes):
    data = obj["input"]
    return {"scope": "E1-human-holdout-v1", "verified": dict.fromkeys(gate.VERIFICATIONS, True),
            "reviewed_at": "2026-12-16T00:00:00Z", "withdrawals": 0,
            "run": br.digest(obj), "snapshot_sha256": gate.snapshot_digest(data),
            "development_ids": [br.digest("development fixture")],
            "artifacts": {k: data["e1"][k]["artifact_sha256"] for k in gate.ARMS},
            "ballots": {k: br.digest(v) for k, v in votes.items()}}


def invoke(*args):
    cmd = [sys.executable, "-B", str(Path(__file__).with_name("e1_gate.py")), *args]
    proc = subprocess.run(cmd, capture_output=True, check=False)
    if proc.returncode != 2 or proc.stderr:
        raise AssertionError("gate must fail closed without exception details")
    result = json.loads(proc.stdout)
    assert not result["auto_promote"]
    return result


def invoke_at(*args, now=NOW):
    """Exercise CLI argument processing with a deterministic internal clock."""
    sink = io.StringIO()
    with redirect_stdout(sink):
        code = gate.main([str(arg) for arg in args], now=now)
    result = json.loads(sink.getvalue())
    if code != 2 or result["auto_promote"]:
        raise AssertionError("synthetic inputs may never be promoted")
    return result


class HoldoutChecks(unittest.TestCase):
    def setUp(self):
        self.obj = fixture(3)
        self.data = self.obj["input"]

    def validate(self, obj, **updates):
        doc = {**approval(obj, {}), **updates}
        gate.validate_holdout(obj, br.digest(obj), doc, today=NOW.date())

    def test_binding_and_overlap(self):
        self.validate(self.obj)
        for patch in ({"run": br.digest("other")}, {"snapshot_sha256": br.digest("other")},
                      {"development_ids": []}, {"development_ids": [self.data["profiles"][0]["id"]]},
                      {"reviewed_at": "2021-01-02T00:00:00Z"},
                      {"artifacts": dict.fromkeys(gate.ARMS, br.digest("wrong artifact"))}):
            with self.subTest(field=list(patch)), self.assertRaises(ValueError):
                self.validate(self.obj, **patch)

    def test_changed_snapshot_and_time(self):
        for key, value in (("mode", "demo"), ("mode", "licensed_jobs"), ("unranked", True),
                           ("review_until", "2021-01-03"), ("consent_ref", ""),
                           ("job_rights_ref", ""), ("as_of", "2021-01-01")):
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.validate({**self.obj, "input": {**self.data, key: value}})
        for path, value in (
            (("e1", "origin"), "synthetic"), (("e1", "parameters_frozen_at"), "2021-01-01T23:59:00Z"),
            (("e1", "snapshot_at"), "2021-01-03T00:00:00Z"),
            (("e1", "alternative", "snapshot_sha256"), br.digest("other")),
            (("e1", "baseline", "algorithm"), "E1"),
            (("jobs", 0, "published_at"), "2021-01-03T00:00:00Z"),
            (("jobs", 0, "tasks"), "later change"),
            (("profiles", 0, "alternative"), ["0"] * 6),
            (("profiles", 0, "baseline"), [str(i) for i in range(6)]),
            (("profiles", 0, "id"), self.data["profiles"][1]["id"]),
            (("profiles", 0, "sector"), "other"),
            (("profiles", 0, "actual_label"), 2),
            (("profiles", 0, "levels"), {"1": True}),
            (("profiles", 0, "levels"), {"1": 0}),
            (("profiles", 0, "levels"), {"01": 1})):
            changed = copy.deepcopy(self.obj)
            row = changed["input"]
            for k in path[:-1]:
                row = row[k]
            row[path[-1]] = value
            with self.subTest(path=path), self.assertRaises(ValueError):
                self.validate(changed)

    def test_synthetic_full_size_is_not_evidence(self):
        obj = fixture()
        obj["input"]["e1"]["origin"] = "synthetic"
        pairs = br.all_pairs(obj)
        votes = {k: ballot(obj, k, pairs) for k in "AB"}
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            for k, v in {"private": obj, "receipt": approval(obj, votes), **votes}.items():
                br.save(folder / k, v)
            pin = hashlib.sha256((folder / "receipt").read_bytes()).hexdigest()
            report = invoke_at(folder / "private", folder / "A", folder / "B",
                            "--approval", folder / "receipt", "--approval-sha256", pin,
                            "--frozen-run", br.digest(obj))
            self.assertEqual(report["reasons"], ["NOT_HUMAN_HOLDOUT"])
            self.assertIsNone(report["rankings"])

    def test_evidence_pins_are_external_and_output_is_redacted(self):
        self.assertEqual(invoke()["status"], "INSUFFICIENT_EVIDENCE")
        self.assertEqual(invoke("--invalid=PRIVATE")["reasons"], ["INVALID_ARGUMENTS"])
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            votes = {role: ballot(self.obj, role, br.all_pairs(self.obj)) for role in "AB"}
            doc = approval(self.obj, votes)
            for k, v in {"private": self.obj, **votes}.items():
                br.save(folder / k, v)
            receipt = folder / "receipt"
            args = [folder / "private", folder / "A", folder / "B", "--approval", receipt,
                    "--frozen-run", br.digest(self.obj), "--approval-sha256"]

            def call(approval_doc, custom_pin=None):
                receipt.write_text(br.canonical(approval_doc), encoding="utf-8")
                return invoke_at(*args, custom_pin or hashlib.sha256(receipt.read_bytes()).hexdigest())

            report = call(doc)
            self.assertIsNone(report["rankings"])
            self.assertIn("MIN_ALL", report["reasons"])
            for token in (directory, "DO-NOT-EXPORT", "MOCKA", self.data["profiles"][0]["id"]):
                self.assertNotIn(token, br.canonical(report))
            self.assertEqual(call(doc, "0" * 64)["reasons"], ["UNTRUSTED_RECEIPT"])
            for bad in ({"verified": {}}, {"verified": {**doc["verified"], "consent": 1}},
                        {"scope": "demo"}, {"withdrawals": 1}, {"ballots": {}}):
                self.assertIsNone(call({**doc, **bad})["rankings"])
            (folder / "A").write_text('{"run": "a", "run": "b"}')
            self.assertEqual(call(doc)["reasons"], ["INVALID_OR_INACCESSIBLE_INPUT"])

    def test_utc_receipt_freshness_before_private_reads(self):
        # Authorization remains valid that day; the receipt date is a separate gate.
        self.data["review_until"] = NOW.date().isoformat()
        votes = {r: ballot(self.obj, r, br.all_pairs(self.obj)) for r in "AB"}
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            receipt = folder / "approval"
            for k, v in {"private": self.obj, **votes}.items():
                br.save(folder / k, v)
            args = [folder / "private", folder / "A", folder / "B", "--approval", receipt,
                    "--frozen-run", br.digest(self.obj), "--approval-sha256"]
            for timestamp, reason, private_reads in (
                ("2021-01-03T00:00:00Z", "STALE_RECEIPT", 0),
                ("2026-12-15T23:59:59Z", "STALE_RECEIPT", 0),
                ("2026-12-16T00:00:00Z", "MIN_ALL", 3),
                ("2026-12-16T00:00:01Z", "FUTURE_RECEIPT", 0),
            ):
                with self.subTest(timestamp=timestamp):
                    doc = {**approval(self.obj, votes), "reviewed_at": timestamp}
                    raw = br.canonical(doc).encode("utf-8")
                    receipt.write_bytes(raw)
                    pin = hashlib.sha256(raw).hexdigest()
                    # The supplied clock has a previous-day local date; policy uses UTC.
                    clock = NOW.astimezone(timezone(timedelta(hours=-8)))
                    with patch.object(br, "read", wraps=br.read) as read:
                        report = invoke_at(*args, pin, now=clock)
                    self.assertIn(reason, report["reasons"])
                    self.assertEqual(read.call_count, private_reads)
                    self.assertEqual(report["status"], "INSUFFICIENT_EVIDENCE")
                    self.assertIsNone(report["rankings"])


class PairedStatistics(unittest.TestCase):
    def test_percentiles_reproducible_and_zero_is_not_gain(self):
        vector = [-.1, -.05, .01, .1, .15, .4]
        interval = gate.paired_interval(vector)
        self.assertEqual(interval, gate.paired_interval(vector))
        self.assertEqual((interval["draws"], interval["seed"]), (10000, 20261213))
        self.assertAlmostEqual(interval["ci95"][0], -.03)
        self.assertAlmostEqual(interval["ci95"][1], .225)
        obj = fixture(3)
        final = {pair: grade("0") for pair in br.all_pairs(obj)}
        data = obj["input"]
        stats = gate.analyze(data, final, gate.groups(data["profiles"]))
        self.assertFalse(stats["checks"]["nDCG_lower_positive"])
        row = stats["groups"]["all"]["alternative"]
        self.assertEqual(row["no_positive"], 3)
        self.assertEqual(row["no_gain"], 3)
        self.assertEqual(row["Recall@5"], 0)
        self.assertIsNone(row["nDCG@5_defined"]["mean"])
        self.assertIsNone(stats["groups"]["manufacturing"])

    def test_threshold_counts_and_recall_guards(self):
        obj = fixture()
        data = obj["input"]
        people = data["profiles"]
        groups = gate.groups(people)
        self.assertEqual({k: len(v) for k, v in groups.items()},
                         {"all": 200, "cold": 10, "sparse": 50, "non_sparse": 150,
                          "internet": 40, "robotics": 40, "manufacturing": 120})
        final = {(i, j): grade("2" if j == 0 else "0") for i, j in br.all_pairs(obj)}
        stats = gate.analyze(data, final, groups)
        self.assertTrue(all(stats["checks"].values()))
        self.assertEqual(stats["delta_nDCG@5"]["ci95"], [1.0, 1.0])
        self.assertEqual(stats["delta_nDCG@5"]["participants"], 200)
        self.assertEqual(stats["groups"]["all"]["alternative"], br.ranking(data, final, "alternative"))
        # Hide one sparse positive, tie 49 others and improve 150 non-sparse.
        # Overall recall rises; sparse recall must block.
        for p in people[:50]:
            p["baseline"] = p["alternative"].copy()
        people[0]["alternative"].reverse()
        checks = gate.analyze(data, final, groups)["checks"]
        self.assertTrue(checks["nDCG_lower_positive"])
        self.assertTrue(checks["recall_not_lower_all"])
        self.assertFalse(checks["recall_not_lower_sparse"])
        # An overall decline is a separate veto, even with sparse recall tied.
        people[0]["alternative"].reverse()
        for p in people[50:]:
            p["baseline"], p["alternative"] = p["alternative"], p["baseline"]
        checks = gate.analyze(data, final, groups)["checks"]
        self.assertFalse(checks["recall_not_lower_all"])
        self.assertTrue(checks["recall_not_lower_sparse"])

    def test_unknown_dispute_and_person_thresholds(self):
        obj = fixture()
        pairs = br.all_pairs(obj)
        a, b = ballot(obj, "A", pairs), ballot(obj, "B", pairs, "X")
        votes = {"A": a, "B": b}
        blocked = gate._assess(obj, votes, approval(obj, votes), today=NOW.date())
        self.assertEqual(blocked["reasons"], ["AWAITING_THIRD_REVIEW"])
        self.assertIsNone(blocked["rankings"])
        pending = [(i, j) for i, j in pairs if j == 0]
        votes["C"] = ballot(obj, "C", pending, "X")
        unknown = gate._assess(obj, votes, approval(obj, votes), today=NOW.date())
        self.assertIsNone(unknown["rankings"])
        self.assertEqual(unknown["reasons"], ["INCOMPLETE_RELEVANCE"])
        self.assertEqual(unknown["evidence"]["unknown_final"], 200)
        self.assertAlmostEqual(unknown["evidence"]["decline_rate"], 1 / 12)
        for change, reason in (("levels", "MIN_SPARSE"), ("sector", "MIN_INTERNET")):
            under = copy.deepcopy(obj)
            under["input"]["profiles"][0][change] = (
                {"1": 1, "2": 2, "3": 3} if change == "levels" else "robotics")
            votes = {r: ballot(under, r, pairs) for r in "AB"}
            report = gate._assess(under, votes, approval(under, votes), today=NOW.date())
            self.assertEqual(report["reasons"], [reason])
            self.assertIsNone(report["rankings"])


if __name__ == "__main__":
    unittest.main()
