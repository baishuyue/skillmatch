"""Offline contract tests for the operator's NRW preparation command; synthetic metadata only."""
import datetime
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

CLI = Path(__file__).resolve().with_name("prepare-nrw.py")
ONE = "00000000-0000-4000-8000-000000000001"
TWO = "00000000-0000-4000-8000-000000000002"
DAY = datetime.date(2024, 3, 1)


def entry(uid=ONE, deadline=None):
    return {"uuid": uid, "title": "Synthetic analyst", "contracting_authority": "Test lab",
            "location": "Bonn", "published": "2024-02-28", "deadline": deadline}


class PrepareNrwTest(unittest.TestCase):
    def prepare(self, rows, *ids):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        raw, out = root / "input.json", root / "result"
        raw.write_text(json.dumps({"items": rows}), encoding="utf-8")
        run = subprocess.run([sys.executable, str(CLI), str(raw), str(out), "--observed-at",
                              f"{DAY}T08:05:01Z", "--through", DAY.isoformat(), "--ids", *ids],
                             capture_output=True, text=True, check=False)
        return run, out

    def rejected(self, *rows):
        run, out = self.prepare(rows, *(r["uuid"] for r in rows))
        self.assertEqual(run.returncode, 2, run.stderr)
        self.assertNotIn("Traceback", run.stderr)
        self.assertFalse(out.exists())

    def test_preserves_null_and_known_dates_review_order_and_receipt(self):
        p, out = self.prepare([entry(), entry(TWO, "2024-02-29")], TWO, ONE)
        self.assertEqual(p.returncode, 0, p.stderr)
        payload = (out / "jobs.json").read_bytes()
        manifest = json.loads((out / "manifest.json").read_bytes())
        self.assertEqual([r["id"] for r in json.loads(payload)["jobs"]], [TWO, ONE])
        self.assertEqual([r["closesAt"] for r in json.loads(payload)["jobs"]], ["2024-02-29", None])
        self.assertEqual(manifest["payloadSha256"], hashlib.sha256(payload).hexdigest())
        self.assertEqual(manifest["scope"], "PRIVATE_RESEARCH_ONLY")
        self.assertTrue((out / "attribution.txt").is_file())

    def test_accepts_same_day_deadline_without_treating_it_as_unknown(self):
        p, out = self.prepare([entry(deadline="2024-02-28")], ONE)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(json.loads((out / "jobs.json").read_bytes())["jobs"][0]["closesAt"], "2024-02-28")

    def test_missing_key_is_not_explicit_unknown(self):
        r = entry()
        del r["deadline"]
        self.rejected(r)

    def test_only_null_represents_unknown(self):
        for value in ("", "unknown", False, 0, []):
            with self.subTest(value=value):
                self.rejected(entry(deadline=value))

    def test_invalid_or_noncanonical_dates_rejected_for_either_field(self):
        for key in ("published", "deadline"):
            for value in ("2023-02-29", "2024-02-30", "20240228", "2024-W09-3", "2024-2-28", "２０２４-02-28"):
                with self.subTest(key=key, value=value):
                    r = entry()
                    r[key] = value
                    self.rejected(r)

    def test_publication_still_required(self):
        for drop in (True, False):
            with self.subTest(missing=drop):
                r = entry()
                if drop:
                    del r["published"]
                else:
                    r["published"] = None
                self.rejected(r)

    def test_inverted_dates_reject_whole_batch_without_partial_output(self):
        self.rejected(entry(), entry(TWO, "2024-02-27"))


if __name__ == "__main__":
    unittest.main()
