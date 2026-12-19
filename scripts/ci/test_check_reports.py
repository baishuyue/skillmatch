"""Synthetic only; no real Maven, Java, MySQL, display, credentials or user data."""
import hashlib
import contextlib
import io
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

import check_reports as gate

REPO = Path(__file__).resolve().parents[2]
REVISION = "d" * 40
PRIVATE = "synthetic-private-field"
CATALOG = gate.PREFIX + "server.CatalogMySqlIntegrationTest"


def output(root, profile):
    directory = root / "target/surefire-reports"
    directory.mkdir(parents=True, exist_ok=True)
    expected = gate.inventory(root / "src/test/java", profile)
    for suite, cases in expected.items():
        skip = suite == gate.DPAPI and profile == "linux-full"
        xml = ET.Element("testsuite", name=suite, tests=str(len(cases)), errors="0",
                         failures="0", skipped=str(2 if skip else 0))
        props = ET.SubElement(xml, "properties")
        if not skip:
            for name, value in (("os.name", "Linux" if profile == "linux-full" else "Windows 11"),
                                ("java.specification.version", "21"), ("other", PRIVATE)):
                ET.SubElement(props, "property", name=name, value=value)
        for name in sorted(cases):
            case = ET.SubElement(xml, "testcase", classname=suite,
                                 name=name.replace("[", "(String)["))
            if skip:
                ET.SubElement(case, "skipped", message=gate.LINUX_SKIP)
        ET.SubElement(xml, "system-out").text = PRIVATE
        ET.ElementTree(xml).write(directory / f"TEST-{suite}.xml", encoding="utf-8")


class Reports(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        shutil.copytree(REPO / "src/test/java", self.root / "src/test/java")
        self.marker = self.root / "marker"
        self.marker.touch()
        os.utime(self.marker, (time.time() - 60,) * 2)
        self.directory = self.root / "target/surefire-reports"

    def run_check(self, profile="linux-full", code=None, host=None):
        log = io.StringIO()
        with patch.object(gate.platform, "system", return_value=host or gate.SYSTEMS[profile]), \
                patch.object(gate.Path, "cwd", return_value=self.root), \
                contextlib.redirect_stdout(log), contextlib.redirect_stderr(log):
            status = gate.main([profile, str(self.marker), REVISION])
        self.assertNotIn(PRIVATE, log.getvalue())
        self.assertNotIn(str(self.root), log.getvalue())
        result = json.loads(log.getvalue())
        self.assertEqual(status, int(code is not None))
        if code:
            self.assertEqual(result, {"result": "rejected", "code": code})
        else:
            self.assertEqual(result["release_gate"], "partial")
        return result

    def path(self, suite=CATALOG):
        return self.directory / f"TEST-{suite}.xml"

    def mutations(self, cases, suite=CATALOG, profile="linux-full"):
        output(self.root, profile)
        path = self.path(suite)
        original = path.read_bytes()
        for name, mutate, code in cases:
            with self.subTest(name=name):
                doc = ET.fromstring(original)
                mutate(doc)
                ET.ElementTree(doc).write(path, encoding="utf-8")
                self.run_check(profile, code)

    def test_linux_verified_only_as_partial(self):
        output(self.root, "linux-full")
        result = self.run_check()
        self.assertGreaterEqual(result["suites"], 98)
        self.assertGreaterEqual(result["tests"], 667)
        self.assertEqual(result["passed"], result["tests"] - 2)
        self.assertEqual(result["skipped"], 2)
        self.assertEqual(len(result["critical"]), 10)
        self.assertEqual(self.run_check()["cases_sha256"], result["cases_sha256"])

    def test_adding_new_suite_expands_contract(self):
        tests = self.root / "src/test/java"
        before = gate.inventory(tests, "linux-full")
        output(self.root, "linux-full")
        (tests / "com/dgut/skillmatch/eval/AdditionalTest.java").write_text(
            "class AdditionalTest {\n@Test void addsCoverage() {}\n}\n")
        self.run_check(code="SUITE_SET")
        output(self.root, "linux-full")
        result = self.run_check()
        self.assertEqual(result["suites"], len(before) + 1)
        self.assertEqual(result["tests"], sum(map(len, before.values())) + 1)

    def test_windows_proves_only_vault(self):
        output(self.root, "windows-dpapi")
        result = self.run_check("windows-dpapi")
        self.assertEqual((result["suites"], result["passed"], result["skipped"]), (1, 2, 0))
        self.run_check("windows-dpapi", "PLATFORM", host="Linux")
        self.run_check(code="SUITE_SET")

    def test_vault_must_run_on_windows(self):
        self.mutations([
            ("skip", lambda x: ET.SubElement(x.find("testcase"), "skipped"), "UNEXPECTED_SKIP"),
            ("wrong method", lambda x: x.find("testcase").set("name", "other"), "CASE_ID"),
            ("os", lambda x: x.find("properties/property").set("value", "Linux"), "TEST_RUNTIME"),
        ], gate.DPAPI, "windows-dpapi")

    def test_only_expected_linux_skips(self):
        self.mutations([
            ("reason", lambda x: x.find("testcase/skipped").set("message", PRIVATE), "UNEXPECTED_SKIP"),
            ("case", lambda x: x.find("testcase").set("name", "unknown"), "CASE_ID"),
            ("one", lambda x: x.find("testcase").remove(x.find("testcase/skipped")), "UNEXPECTED_SKIP"),
            ("pretend method", lambda x: x.find("testcase").set("name",
                x.find("testcase").get("name") + "(fake)"), "CASE_ID"),
            ("none", lambda x: x.set("skipped", "0"), "TOTAL_MISMATCH"),
        ], gate.DPAPI)

    def test_counts_and_cases_are_independent(self):
        self.mutations([
            ("missing", lambda x: x.remove(x.find("testcase")), "MISSING_CASE"),
            ("duplicate", lambda x: x.append(x.find("testcase")), "CASE_ID"),
            ("class", lambda x: x.find("testcase").set("classname", "other"), "CLASS_ID"),
            ("suite", lambda x: x.set("name", PRIVATE), "SUITE_ID"),
            ("status", lambda x: x.find("testcase").set("status", "aborted"), "CASE_LAYOUT"),
            ("missing attr", lambda x: x.attrib.pop("failures"), "TOTAL_MISMATCH"),
            ("negative", lambda x: x.set("errors", "-1"), "TOTAL_MISMATCH"),
            ("bad total", lambda x: x.set("tests", "1"), "TOTAL_MISMATCH"),
            ("failed", lambda x: x.set("failures", "1"), "TOTAL_MISMATCH"),
            ("error", lambda x: x.set("errors", "1"), "TOTAL_MISMATCH"),
            ("skipped", lambda x: ET.SubElement(x.find("testcase"), "skipped"), "UNEXPECTED_SKIP"),
            ("jdk", lambda x: x.find("properties/property[2]").set("value", "17"), "TEST_RUNTIME"),
            ("old", lambda x: x.set("timestamp", "2001-01-01T00:00:00Z"), "STALE_XML"),
            ("layout", lambda x: ET.SubElement(x, "testsuite"), "XML_LAYOUT"),
        ] + [(tag, lambda x, t=tag: ET.SubElement(x.find("testcase"), t), "CASE_FAILURE")
             for tag in ("failure", "error", "flakyFailure", "rerunError")])

    def test_catalog_parameter_inventory_matches_current_source(self):
        source = self.root / "src/test/java"
        suite = gate.PREFIX + "catalog.CatalogClientContractTest"
        path = source.joinpath(*suite.split(".")).with_suffix(".java")
        java = path.read_text(encoding="utf-8")
        # Independent count from this reviewed literal Stream.of provider, not the
        # checker registry or its generated XML. A new provider shape needs review.
        body = java.split("static Stream<Arguments> incompatible() {", 1)[1].split(
            "@ParameterizedTest", 1)[0]
        rows = re.findall(r"(?m)^\s*Arguments\.of\(", body)
        self.assertTrue(rows)
        method = "ambiguousPageDoesNotBecomeAJobOrLastPage"
        cases = gate.inventory(source, "linux-full")[suite]
        self.assertEqual({c for c in cases if "[" in c},
                         {f"{method}[{i}]" for i in range(1, len(rows) + 1)})
        # A change of method name is not a count-preserving contract update.
        path.write_text(java.replace("void " + method + "(", "void renamedCase("),
                        encoding="utf-8")
        self.run_check(code="PARAMETER_CONTRACT")

    def test_catalog_report_requires_each_distinct_invocation(self):
        suite = gate.PREFIX + "catalog.CatalogClientContractTest"
        def last_pair(doc):
            cases = [case for case in doc.findall("testcase") if "[" in case.get("name")]
            return sorted(cases, key=lambda c: int(c.get("name").split("[")[-1][:-1]))[-2:]
        def duplicate(doc):
            first, second = last_pair(doc)
            second.set("name", first.get("name"))
        self.mutations([
            ("missing last", lambda doc: doc.remove(last_pair(doc)[-1]), "MISSING_CASE"),
            ("duplicate last", duplicate, "CASE_ID"),
            ("skipped", lambda doc: ET.SubElement(last_pair(doc)[-1], "skipped"), "UNEXPECTED_SKIP"),
            ("failed", lambda doc: ET.SubElement(last_pair(doc)[-1], "failure"), "CASE_FAILURE"),
        ], suite)

    def test_parameter_index(self):
        self.mutations([("bogus index", lambda x: x.find("testcase").set(
            "name", "checkStudentAccessMatrix(String)[99]"), "CASE_ID")],
            gate.PREFIX + "service.AccessServiceMatrixTest")

    def test_empty_extra_missing_and_stale(self):
        self.run_check(code="REPORT_DIRECTORY")
        self.directory.mkdir(parents=True)
        self.run_check(code="SUITE_SET")
        output(self.root, "linux-full")
        stale = time.time() - 120
        os.utime(self.path(), (stale, stale))
        self.run_check(code="STALE_XML")
        self.path().rename(self.directory / "unrelated.xml")
        self.run_check(code="SUITE_SET")
        output(self.root, "linux-full")
        self.run_check(code="SUITE_SET")

    def test_fx_cannot_be_silently_omitted(self):
        output(self.root, "linux-full")
        self.path(gate.PREFIX + "ui.NavigationFxIntegrationTest").unlink()
        self.run_check(code="SUITE_SET")

    def test_marker_and_runtime(self):
        self.marker.unlink()
        self.run_check(code="MARKER")
        self.marker.touch()
        os.utime(self.marker, (time.time() - 24 * 3600,) * 2)
        self.run_check(code="MARKER")
        self.run_check(code="PLATFORM", host="Darwin")

    def test_unsafe_and_corrupt_xml(self):
        output(self.root, "linux-full")
        dtd = '<!DOCTYPE testsuite [<!ENTITY note "synthetic">]><testsuite/>'
        for value, code in [
                (b"broken", "UNREADABLE_REPORT_OR_SOURCE"),
                (dtd.encode(), "XML_DECLARATION"),
                (dtd.encode("utf-16le"), "XML_DECLARATION"),
                (b"<!ENTITY x SYSTEM 'unused'>", "XML_DECLARATION"),
                (b"0" * (gate.MAX_BYTES + 1), "XML_SIZE")]:
            with self.subTest(code=code):
                self.path().write_bytes(value)
                self.run_check(code=code)

    @unittest.skipUnless(sys.platform.startswith("linux"), "POSIX links")
    def test_link_is_not_evidence(self):
        output(self.root, "linux-full")
        self.path().unlink()
        self.path().symlink_to(self.marker)
        self.run_check(code="INVALID_FILE")


@unittest.skipUnless(sys.platform.startswith("linux"), "Linux shell adapter")
class Launcher(unittest.TestCase):
    """Exercise the real check-release.sh control flow with isolated tool doubles."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        home = Path(tmp.name)
        self.app = home / "project with spaces"
        self.app.mkdir()
        shutil.copytree(REPO / "src/test/java", self.app / "src/test/java")
        for name in (
            "pom.xml", ".gitattributes", ".env.example", "mvnw", "mvnw.cmd", "run.sh", "run.bat",
            ".mvn/wrapper/maven-wrapper.properties", "scripts/check-release.sh",
            "scripts/ci/verify-maven.sh", "scripts/ci/check_reports.py", "scripts/ci/test_check_reports.py",
            "scripts/test-launchers.sh", "scripts/load-env.sh", "scripts/sync-sql.sh", "scripts/setup-db.sh",
            "db/schema.sql", "db/seed.sql", "db/catalog-release.sql", "db/catalog-public.sql",
            "db/init/01-schema.sql", "db/init/02-seed.sql",
            "src/main/resources/sql/schema.sql", "src/main/resources/sql/seed.sql",
        ):
            (self.app / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(REPO / name, self.app / name)
        tools = home / "bin"
        tools.mkdir()
        self.calls = home / "calls"
        self.env = dict(HOME=str(home), PATH=f"{tools}:{Path(sys.executable).parent}:/usr/bin:/bin",
                        SM_MVN=str(self.app / "scripts/ci/verify-maven.sh"), JAVA_HOME=str(home),
                        DISPLAY=":99", SKILLMATCH_DB_USER="skillmatch_ci",
                        SKILLMATCH_DB_PASSWORD=PRIVATE, SKILLMATCH_DB_ROOT_PASSWORD="other-synthetic",
                        SKILLMATCH_TEST_DB="skillmatch_test_ci", SKILLMATCH_DB_MODE="demo",
                        SKILLMATCH_DB_URL="jdbc:mysql://127.0.0.1:3307/skillmatch_test_nav"
                                         "?sslMode=REQUIRED&characterEncoding=UTF-8",
                        SKILLMATCH_NAV_DB_TEST="127.0.0.1:3307/skillmatch_test_nav",
                        SM_CI_DISPOSABLE_DB="1", SKILLMATCH_FX_TEST="1",
                        SKILLMATCH_LLM_ENABLED="false", PYTHONDONTWRITEBYTECODE="1")
        for tool, script in {
            "git": f'if [ "$3" = rev-parse ]; then echo {REVISION}; fi',
            "java": 'echo \'openjdk version "21.0.6"\'',
            "javac": 'echo "javac ${FAKE_JDK:-21.0.6}"',
            "xdpyinfo": 'exit "${FAKE_DISPLAY:-0}"',
            "jar": """echo META-INF/MANIFEST.MF
echo com/dgut/skillmatch/Launcher.class
echo META-INF/services/java.sql.Driver
echo sql/schema.sql
echo css/app.css
echo com/dgut/skillmatch/server/CatalogServer.class
echo com/dgut/skillmatch/server/CatalogBrowse.class
echo catalog/index.html
echo catalog/app.css
if [ "${MISSING_CATALOG_JS:-}" != 1 ]; then echo catalog/app.js; fi
if [ "${BAD_PACKAGE:-}" = 1 ]; then echo .env; fi""",
            "mvn": """if [ "$1" = --version ]; then echo "Apache Maven 3.9.9 (stub)"; exit 0; fi
echo "$SKILLMATCH_TEST_DB $*" >> "$HOME/calls"
echo "$SKILLMATCH_DB_PASSWORD" >&2
if [ "$SKILLMATCH_TEST_DB" = skillmatch_test_nav ]; then exit "${SEED_STATUS:-0}"; fi
if [ -n "${MVN_STATUS:-}" ]; then exit "$MVN_STATUS"; fi
if [ -z "${NO_REPORT:-}" ]; then
    python3 -B -c 'import sys;sys.path.insert(0,"scripts/ci");import test_check_reports as t;t.output(t.Path.cwd(),"linux-full")'
fi
mkdir -p target
printf '%s' "${BUILD_ID:-fixture}" > target/skillmatch-shaded.jar
for report in eval-report.md eval-report-v2.md eval-report-v4.md; do
    case "$report" in
        "${MISS_EVALUATION:-}") continue ;;
        "${EMPTY_EVALUATION:-}") : > "docs/pipeline/$report" ;;
        *) printf '%s %s' "${BUILD_ID:-fixture}" "$report" > "docs/pipeline/$report" ;;
    esac
done""",
        }.items():
            path = tools / tool
            path.write_text("#!/bin/sh\nset -eu\n" + script + "\n", encoding="utf-8")
            path.chmod(0o700)

    def launch(self, status=0, **overrides):
        proc = subprocess.run(["bash", "scripts/check-release.sh"], cwd=self.app,
                              env=self.env | overrides, stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, text=True, timeout=40)
        self.assertNotIn(PRIVATE, proc.stdout)
        self.assertEqual(proc.returncode, status, proc.stdout)
        return proc.stdout

    def test_release_and_package_checks(self):
        self.assertIn('"release_gate": "partial"', self.launch())
        run, = (self.app / "target/release").glob("run-*")
        self.assertTrue((run / "skillmatch-shaded.jar").is_file())
        self.assertEqual(self.calls.read_text().splitlines(), [
            "skillmatch_test_nav -o -B -ntp -DfailIfNoTests=true -Dtest=BusinessTimeIntegrationTest clean test",
            "skillmatch_test_ci -o -DfailIfNoTests=true -B -ntp clean verify",
        ])
        self.launch(1, BAD_PACKAGE="1")
        self.assertIn("catalog/app.js", self.launch(1, MISSING_CATALOG_JS="1"))

    def test_release_requires_current_reports_and_never_mixes_prior_runs(self):
        release = self.app / "target/release"
        release.mkdir(parents=True)
        # Previously generated flat releases must not stand in for fresh evidence.
        prior = release / "eval-report-v2.md"
        prior.write_bytes(b"historical only")
        names = ("eval-report.md", "eval-report-v2.md", "eval-report-v4.md")
        for mode, name in (("MISS_EVALUATION", names[1]), ("EMPTY_EVALUATION", names[2])):
            self.assertIn(name, self.launch(1, **{mode: name}))
            self.assertEqual(list(release.iterdir()), [prior])
        snapshots = {}
        for stamp in ("first", "second"):
            log = self.launch(BUILD_ID=stamp)
            matches = {d for d in release.glob("run-*")} - snapshots.keys()
            self.assertEqual(len(matches), 1)
            run = matches.pop()
            self.assertIn(f"target/release/{run.name}/", log)
            files = {p.name: p.read_bytes() for p in run.iterdir()}
            jar = "skillmatch-shaded.jar"
            self.assertEqual(set(files), {jar, "SHA256SUMS", *names})
            self.assertEqual(files[jar], stamp.encode())
            for name in names:
                self.assertEqual(files[name], f"{stamp} {name}".encode())
            sums = dict(line.split("  ", 1)[::-1]
                        for line in files["SHA256SUMS"].decode().splitlines())
            self.assertEqual(sums, {name: hashlib.sha256(files[name]).hexdigest()
                                    for name in (jar, *names)})
            snapshots[run] = files
        # Simulate an output-side failure after staging a good jar and reports.
        hash_cmd = Path(self.env["JAVA_HOME"]) / "bin/sha256sum"
        hash_cmd.write_text("#!/bin/sh\nexit 12\n")
        hash_cmd.chmod(0o700)
        self.launch(12)
        self.assertEqual(set(release.iterdir()), {prior, *snapshots})
        self.assertEqual(prior.read_bytes(), b"historical only")
        for run, files in snapshots.items():
            self.assertEqual({p.name: p.read_bytes() for p in run.iterdir()}, files)

    def test_failure_status_and_missing_report(self):
        self.assertIn("NAV_SEED", self.launch(11, SEED_STATUS="11"))
        self.assertIn("MAVEN_VERIFY", self.launch(17, MVN_STATUS="17"))
        self.assertIn("REPORT_DIRECTORY", self.launch(1, NO_REPORT="1"))
        self.assertFalse((self.app / "target/release").exists())

    def test_preconditions_block_before_maven(self):
        for key, value in [
                ("SM_CI_DISPOSABLE_DB", "0"), ("SKILLMATCH_NAV_DB_TEST", "invalid"),
                ("SKILLMATCH_TEST_DB", "skillmatch"), ("SKILLMATCH_DB_URL", "jdbc:mysql://remote"),
                ("SKILLMATCH_DB_USER", "root"), ("SKILLMATCH_FX_TEST", "0"),
                ("FAKE_DISPLAY", "1"), ("DISPLAY", "remote:0"), ("FAKE_JDK", "17"),
                ("MAVEN_ARGS", "-DskipTests"), ("SKILLMATCH_DB_MODE", "managed")]:
            with self.subTest(key=key):
                self.launch(1, **{key: value})
        self.assertFalse(self.calls.exists())

    def test_reject_partial_command(self):
        proc = subprocess.run([self.env["SM_MVN"], "-B", "-ntp", "clean", "test"],
                              cwd=self.app, env=self.env, stderr=subprocess.PIPE, text=True)
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("ARGUMENTS", proc.stderr)
        self.assertFalse(self.calls.exists())


if __name__ == "__main__":
    unittest.main()
