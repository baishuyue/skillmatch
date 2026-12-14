"""Synthetic-only E2 tests; no fixtures contain names, work or device data."""
import csv
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import pilot


HERE = Path(__file__).resolve().parent
START = "2025-01-01T00:00:00Z"
SUBMIT = "2025-01-08T00:00:00Z"
LOCK = "2025-01-15T00:00:00Z"
PASS = ["active", "correct", "120000", "accepted", SUBMIT, LOCK, "no"]


class PilotTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.plan = json.loads((HERE / "demo.json").read_text(encoding="utf-8"))
        self.folder = self.root / "round"
        self.pin = pilot.freeze(HERE / "demo.json", self.folder)
        self.sheet = self.folder / "observations.csv"
        self.allocation = self.folder / "allocation.json"
        self.assigned = json.loads(self.allocation.read_bytes())["allocation"]
        self.tokens = [r["token"] for r in self.assigned]
        self.first_arm = self.assigned[0]["arm"]

    def record(self, *rows):
        with self.sheet.open("w", newline="", encoding="utf-8") as stream:
            writer = csv.writer(stream)
            writer.writerow(pilot.FIELDS)
            writer.writerows(rows)

    def report(self):
        return pilot.report(self.folder, self.pin)

    def group(self, *values):
        self.record([self.tokens[0], *values])
        return self.report()["arms"][self.first_arm]

    def freeze_other(self):
        source = self.root / "custom.json"
        source.write_text(json.dumps(self.plan), encoding="utf-8")
        return pilot.freeze(source, self.root / "other")

    def test_command_line_and_redaction(self):
        def run(*args):
            return subprocess.run([sys.executable, "-B", str(HERE / "pilot.py"), *args],
                                  capture_output=True, text=True)
        new = self.root / "cli"
        result = run("freeze", HERE / "demo.json", new)
        self.assertEqual(result.returncode, 0)
        pin = result.stdout.strip()
        self.assertRegex(pin, "^[0-9a-f]{64}$")
        result = run("report", new, pin)
        self.assertEqual(result.returncode, 0)
        self.assertEqual(json.loads(result.stdout)["scope"], "synthetic_only")
        with (new / "observations.csv").open(encoding="utf-8") as stream:
            self.assertNotIn("arm", next(csv.reader(stream)))
        for code in self.tokens:
            self.assertRegex(code, "^[0-9a-f]{32}$")
            self.assertNotIn(code, json.dumps(self.report()))
        self.record(["not_a_personal_identifier"] + PASS)
        invalid = run("report", self.folder, self.pin)
        self.assertNotEqual(invalid.returncode, 0)
        self.assertEqual(invalid.stdout, "")
        self.assertNotIn("not_a_personal_identifier", invalid.stderr)

    def test_explicit_consent_not_truthy(self):
        for consent in (False, 1, "true", None):
            self.plan["eligible_consented"] = consent
            with self.assertRaises(pilot.Invalid):
                self.freeze_other()
        self.assertFalse((self.root / "other").exists())

    def test_no_extra_columns_or_free_text(self):
        self.plan["groups"][0]["name"] = "prohibited"
        with self.assertRaises(pilot.Invalid):
            self.freeze_other()
        self.sheet.write_text(",".join(pilot.FIELDS) + ",work\n", encoding="utf-8")
        with self.assertRaises(pilot.Invalid):
            self.report()
        with self.assertRaises(pilot.Invalid):
            self.group(*PASS[:-1], "prohibited")

    def test_duplicate_or_unknown_identifier(self):
        row = [self.tokens[0], *PASS]
        for rows in ([row, row], [["unknown", *PASS]], [["x" * 32, *PASS]]):
            self.record(*rows)
            with self.assertRaises(pilot.Invalid):
                self.report()

    def test_missing_rows_and_missing_outcomes_keep_denominator(self):
        self.record([self.tokens[0]] + PASS)
        data = self.report()
        self.assertEqual(data["eligible_allocated"], 6)
        self.assertEqual(data["absent_rows"], 5)
        self.assertEqual(sum(a["no_report"] for a in data["arms"].values()), 5)
        first = data["arms"][self.first_arm]
        self.assertEqual(first["evidence_verified_per_allocated"], 1 / 3)
        self.assertEqual(first["evidence"]["missing"], 2)
        self.assertEqual(first["evidence"]["not_submitted"], 0)
        self.assertEqual(first["step"]["missing"], 2)
        self.assertEqual(first["step"]["timeout"], 0)

    def test_no_report_is_not_failure(self):
        for arm in self.report()["arms"].values():
            self.assertEqual(arm["allocated"], 3)
            self.assertEqual(arm["no_report"], 3)
            self.assertIsNone(arm["median_ms"])
            self.assertEqual(arm["evidence"]["rejected"], 0)
            self.assertEqual(arm["step"]["incorrect"], 0)
        one = self.group("active", "incorrect", "7", "", "", "", "")
        self.assertEqual(one["step"]["incorrect"], 1)
        self.assertEqual(one["evidence"]["missing"], 3)
        self.assertEqual(one["no_report"], 2)

    def test_withdrawal_erases_results_not_denominator(self):
        arm = self.group("withdrawn", "", "", "", "", "", "")
        self.assertEqual(arm["withdrawn"], 1)
        self.assertEqual(arm["allocated"], 3)
        self.assertEqual(arm["no_report"], 2)
        with self.assertRaises(pilot.Invalid):
            self.group("withdrawn", *PASS[1:])

    def test_inclusive_boundaries_and_one_millisecond_late(self):
        first = self.group(*PASS)
        self.assertEqual(first["step"]["correct"], 1)
        self.assertEqual(first["evidence"]["accepted"], 1)
        late = self.group("active", "correct", "120001", "accepted",
                          "2025-01-08T00:00:00.001Z", LOCK, "yes")
        self.assertEqual(late["step"]["timeout"], 1)
        self.assertEqual(late["evidence"]["late"], 1)
        self.assertEqual(late["median_ms"], 120001)
        self.assertEqual(late["harm"]["yes"], 1)
        self.assertEqual(late["step_verified_per_allocated"], 0)
        self.assertEqual(late["evidence_verified_per_allocated"], 0)

    def test_observed_non_completion_and_pending_separate(self):
        same = [r["token"] for r in self.assigned if r["arm"] == self.first_arm]
        self.record([same[0], "active", "incorrect", "5", "rejected", START, SUBMIT, "no"],
                    [same[1], "active", "timeout", "", "not_submitted", "", "", ""],
                    [same[2], "active", "pending", "10", "pending", START, "", ""])
        arm = self.report()["arms"][self.first_arm]
        self.assertEqual(arm["median_ms"], 7.5)
        for key in ("step", "evidence", "harm"):
            self.assertEqual(sum(arm[key].values()), arm["allocated"])
        for key in ("rejected", "not_submitted", "pending"):
            self.assertEqual(arm["evidence"][key], 1)
        self.assertEqual(arm["evidence"]["accepted"], 0)

    def test_chronology_utc_and_valid_calendar(self):
        for received, checked in (("2024-12-31T23:59:59Z", SUBMIT),
                                  (SUBMIT, START), (SUBMIT, "2025-01-15T00:00:00.001Z"),
                                  (START, "2025-02-31T09:00:00Z"), (START, LOCK[:-1]),
                                  (START, ""), ("", LOCK)):
            with self.assertRaises(pilot.Invalid):
                self.group("active", "correct", "1", "accepted", received, checked, "no")

    def test_invalid_status_shapes(self):
        for step, ms, evidence, submitted, checked in (
                ("correct", "-1", "", "", ""), ("correct", "1.5", "", "", ""),
                ("correct", "", "", "", ""), ("", "1", "", "", ""),
                ("timeout", "120000", "", "", ""), ("", "", "self_checked", START, LOCK),
                ("", "", "not_submitted", START, ""), ("", "", "pending", START, LOCK)):
            with self.assertRaises(pilot.Invalid):
                self.group("active", step, ms, evidence, submitted, checked, "no")

    def test_future_round_locked_and_past_registration_refused(self):
        self.plan["mode"] = "pilot"
        with self.assertRaises(pilot.Invalid):
            self.freeze_other()
        start = datetime.now(timezone.utc) + timedelta(hours=1)
        self.plan["start_at"] = start.strftime("%Y-%m-%dT%H:%M:%SZ")
        pin = self.freeze_other()
        with self.assertRaisesRegex(pilot.Invalid, "截止"):
            pilot.report(self.root / "other", pin)

    def test_version_and_strata_constraints(self):
        candidate = self.plan["candidate_git"]
        self.plan["candidate_git"] = self.plan["control_git"]
        with self.assertRaises(pilot.Invalid):
            self.freeze_other()
        self.plan["candidate_git"] = candidate
        self.plan["groups"].append(self.plan["groups"][0])
        with self.assertRaises(pilot.Invalid):
            self.freeze_other()
        self.plan["groups"].pop()
        self.plan["groups"][0]["count"] = True
        with self.assertRaises(pilot.Invalid):
            self.freeze_other()

    def test_pin_and_non_overwrite(self):
        with self.assertRaises(FileExistsError):
            pilot.freeze(HERE / "demo.json", self.folder)
        self.allocation.write_bytes(self.allocation.read_bytes() + b" ")
        with self.assertRaisesRegex(pilot.Invalid, "摘要"):
            self.report()

    def test_balance_with_many_odd_strata(self):
        groups = [{"count": n} for n in (3, 5, 9, 1, 4, 3)]
        for _ in range(30):
            arms = list(pilot.random_arms(groups))
            self.assertEqual(len(arms), 25)
            self.assertEqual(abs(arms.count("control") - arms.count("candidate")), 1)
            for group in groups:
                segment, arms = arms[:group["count"]], arms[group["count"]:]
                self.assertLessEqual(abs(segment.count("control") - segment.count("candidate")), 1)


if __name__ == "__main__":
    unittest.main()
