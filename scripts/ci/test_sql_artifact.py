"""Offline release entry-point tests. Built archives contain only repository SQL or synthetic bytes."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import warnings
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]


class SqlArtifact(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory(prefix="sm artifact cli ")
        cls.root = Path(cls.tmp.name) / "verified checkout"
        cls.cli = cls.root / "scripts/check-release.sh"
        cls.source = cls.root / "src/main/resources/sql"
        cls.cli.parent.mkdir(parents=True)
        (cls.cli.parent / "ci").mkdir()
        shutil.copy2(ROOT / "scripts/check-release.sh", cls.cli)
        shutil.copy2(ROOT / "scripts/ci/SqlArtifactCheck.java", cls.cli.parent / "ci")
        shutil.copytree(ROOT / "src/main/resources/sql", cls.source)
        cls.entries = {"sql/" + f.name: f.read_bytes() for f in cls.source.iterdir()}
        cls.jar = Path(cls.tmp.name) / "sample only.jar"
        (cls.root / ".env").write_text("not a valid project config\n", encoding="utf-8")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def archive(self, entries):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with ZipFile(self.jar, "w") as out:
                for name, data in entries:
                    out.writestr(name, data)

    def run_gate(self, expected, *args):
        # Managed mode must not be read by this SQL-only check (normal releases reject it).
        result = subprocess.run(["bash", str(self.cli), "--check-sql-artifact", *args],
                                cwd=self.jar.parent, env={**os.environ, "SKILLMATCH_DB_MODE": "managed"},
                                text=True, capture_output=True)
        self.assertEqual(result.returncode, 0 if expected == "SQL_ARTIFACT_PASS files=12" else 1,
                         (result.stdout, result.stderr))
        self.assertEqual((result.stdout + result.stderr).strip(), expected)

    def test_exact_resources_no_env_or_db(self):
        self.archive(self.entries.items())
        self.run_gate("SQL_ARTIFACT_PASS files=12", self.jar.name)

    def test_missing_journal(self):
        self.archive((k, v) for k, v in self.entries.items() if k != "sql/application_events.sql")
        self.run_gate("SQL_ARTIFACT_HOLD MISSING_SQL", self.jar.name)

    def test_same_size_stale_journal(self):
        data = self.entries["sql/application_events.sql"]
        entries = {**self.entries, "sql/application_events.sql": data[:-1] + bytes([data[-1] ^ 1])}
        self.archive(entries.items())
        self.run_gate("SQL_ARTIFACT_HOLD SQL_CONTENT", self.jar.name)

    def test_duplicate(self):
        self.archive([*self.entries.items(), ("sql/schema.sql", self.entries["sql/schema.sql"])])
        self.run_gate("SQL_ARTIFACT_HOLD DUPLICATE_SQL", self.jar.name)

    def test_unreviewed_extra(self):
        self.archive([*self.entries.items(), ("sql/unreviewed.sql", b"select 1")])
        self.run_gate("SQL_ARTIFACT_HOLD UNEXPECTED_SQL", self.jar.name)

    def test_version_override(self):
        self.archive([*self.entries.items(), ("META-INF/versions/21/sql/seed.sql", b"select 1")])
        self.run_gate("SQL_ARTIFACT_HOLD VERSIONED_SQL", self.jar.name)

    def test_source_and_jar_both_missing(self):
        p = self.source / "application_events.sql"
        data = p.read_bytes()
        p.unlink()
        try:
            self.archive((k, v) for k, v in self.entries.items() if k != "sql/application_events.sql")
            self.run_gate("SQL_ARTIFACT_HOLD SOURCE_INVENTORY", self.jar.name)
        finally:
            p.write_bytes(data)

    def test_invalid_archive(self):
        self.jar.write_bytes(b"not a ZIP")
        self.run_gate("SQL_ARTIFACT_HOLD UNREADABLE", self.jar.name)


if __name__ == "__main__":
    unittest.main()
