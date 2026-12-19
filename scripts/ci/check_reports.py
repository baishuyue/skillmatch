#!/usr/bin/env python3
"""Validate this project's Surefire reports. Print only non-sensitive evidence."""
import hashlib
import json
import platform
import re
import sys
import time
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

PREFIX = "com.dgut.skillmatch."
DPAPI = PREFIX + "llm.WindowsDpapiVaultTest"
VAULT_CASES = {
    "roundTripPersistenceReplacementIsolationAndClear",
    "sealedStateCanBeOpenedAfterWriterJvmExits",
}
LINUX_SKIP = "Disabled on operating system: Linux"
CRITICAL = {
    "server.CatalogMySqlIntegrationTest": 8, "server.CatalogCapacityTest": 3,
    "server.CatalogServerTest": 4, "eval.DecisionContractTest": 3,
    "review.IntakeReviewIntegrationTest": 3, "database.SchemaBootstrapIntegrationTest": 6,
    "service.DatabaseMonitorIntegrationTest": 4, "database.BusinessTimeIntegrationTest": 2,
    "ui.WindowLayoutFxTest": 1, "ui.NavigationFxIntegrationTest": 1,
}
# Number of individual invocations, not just methods. Review new providers explicitly.
PARAMETERS = {
    "catalog.CatalogClientContractTest": {"ambiguousPageDoesNotBecomeAJobOrLastPage": 20},
    "service.AccessServiceMatrixTest": {"checkStudentAccessMatrix": 18},
    "service.InterestPublicationBoundaryTest": {
        "rejectsLatestNonPublishedOrMissing": 6,
        "publishedWritesOnceAfterBoundReadOnSameTransaction": 2,
    },
    "ui.JobDetailSalaryEvidenceFxTest": {"compareOnlyWhatThePostingStates": 8},
    "recommendation.EvidenceRankingTest": {
        "internshipRanksMentionAboveSubstringOrUnrelatedJob": 9,
    },
    "util.ValidationUtilsTest": {
        "usernameValidPasses": 4, "usernameInvalidRejected": 6,
        "passwordValidPasses": 4, "passwordInvalidRejected": 4,
        "passwordWithLeadingTrailingSpaceRejected": 3,
        "passwordWithoutLetterOrDigitRejected": 5,
        "studentNoValidPasses": 3, "studentNoInvalidRejected": 6,
        "levelValidPasses": 3, "levelInvalidRejected": 4,
        "salaryValidPasses": 7, "salaryInvalidRejected": 5,
        "graduationYearValidPasses": 3, "graduationYearInvalidRejected": 3,
        "sortFieldWhitelistPasses": 6,
    },
}
SYSTEMS = {"linux-full": "Linux", "windows-dpapi": "Windows"}
MAX_BYTES = 4 * 1024 * 1024


class Rejected(Exception):
    """Messages are fixed error codes, never data from files or arguments."""


def require(ok, code):
    if not ok:
        raise Rejected(code)


def inventory(source, profile):
    """Project convention: one *Test.java per suite, plain @Test void methods."""
    if profile == "windows-dpapi":
        return {DPAPI: VAULT_CASES}
    expected = {}
    for path in source.rglob("*Test.java"):
        suite = ".".join(path.relative_to(source).with_suffix("").parts)
        require(suite.startswith(PREFIX) and not path.is_symlink(), "SOURCE_LAYOUT")
        java = path.read_text(encoding="utf-8-sig")
        methods = set(re.findall(
            r"(?m)^\s*@Test\b(?:\s+@[^\n]+\n)*\s*(?:public\s+)?void\s+(\w+)\s*\(", java))
        require(len(methods) == len(re.findall(r"(?m)^\s*@Test\b", java)), "SOURCE_LAYOUT")
        providers = PARAMETERS.get(suite.removeprefix(PREFIX), {})
        # A provider count alone cannot distinguish a renamed parameterized method.
        # Pair each annotation with the next test method, never with its XML result.
        declared = []
        for annotation in re.finditer(r"(?m)^\s*@ParameterizedTest\b", java):
            following = re.search(
                r"(?m)^\s*(?:(?:public\s+)?void\s+(\w+)\s*\(|@(?:Test|ParameterizedTest)\b)",
                java[annotation.end():])
            require(following and following[1], "PARAMETER_CONTRACT")
            declared.append(following[1])
        require(len(declared) == len(providers) and set(declared) == set(providers),
                "PARAMETER_CONTRACT")
        for name, count in providers.items():
            methods.update(f"{name}[{index}]" for index in range(1, count + 1))
        require(methods, "EMPTY_SUITE")
        expected[suite] = methods
    require(len(expected) >= 98 and sum(map(len, expected.values())) >= 667, "SOURCE_COVERAGE")
    require(expected.get(DPAPI) == VAULT_CASES, "DPAPI_CONTRACT")
    for suite, minimum in CRITICAL.items():
        require(len(expected.get(PREFIX + suite, ())) >= minimum, "CRITICAL_COVERAGE")
    return expected


def read_suite(path, started, now):
    require(not path.is_symlink() and path.is_file(), "INVALID_FILE")
    require(started < path.stat().st_mtime_ns <= now, "STALE_XML")
    with path.open("rb") as stream:
        raw = stream.read(MAX_BYTES + 1)
    require(0 < len(raw) <= MAX_BYTES, "XML_SIZE")
    text = raw.decode("utf-8-sig")
    # Decode before checking declarations; reject UTF-16/32 and embedded NULs.
    require("\0" not in text and not re.search(r"<!\s*(DOCTYPE|ENTITY)\b", text, re.I),
            "XML_DECLARATION")
    root = ET.fromstring(text)
    require(root.tag == "testsuite" and
            all(c.tag in {"testcase", "properties", "system-out", "system-err"} for c in root),
            "XML_LAYOUT")
    require(all(not len(c) for c in root if c.tag in {"system-out", "system-err"}), "XML_LAYOUT")
    if "timestamp" in root.attrib:  # Surefire 3.5.2 normally omits this.
        stamp = datetime.fromisoformat(root.attrib["timestamp"].replace("Z", "+00:00"))
        require(started // 10**9 <= stamp.timestamp() <= now / 10**9, "STALE_XML")
    return root


def check_suite(root, suite, cases, profile):
    require(root.get("name") == suite, "SUITE_ID")
    skip = profile == "linux-full" and suite == DPAPI
    props = root.findall("properties")
    require(len(props) == 1 and all(p.tag == "property" and not len(p) for p in props[0]),
            "PROPERTIES")
    # A class skipped by @EnabledOnOs emits an empty properties block in Surefire.
    if not skip or len(props[0]):
        for key, pattern in (("os.name", "Linux" if profile == "linux-full" else r"Windows .+"),
                             ("java.specification.version", "21")):
            values = [p.get("value", "") for p in props[0] if p.get("name") == key]
            require(len(values) == 1 and re.fullmatch(pattern, values[0]), "TEST_RUNTIME")
    for field, count in (("tests", len(cases)), ("skipped", len(cases) if skip else 0),
                         ("failures", 0), ("errors", 0)):
        require(root.get(field) == str(count), "TOTAL_MISMATCH")
    seen = set()
    for case in root.findall("testcase"):
        require(case.get("classname") == suite, "CLASS_ID")
        require(set(case.attrib) <= {"name", "classname", "time", "group"}, "CASE_LAYOUT")
        # Surefire uses name, name(Path) for JUnit injection, or name(types)[index].
        match = re.fullmatch(r"(\w+)(?:\([^()]*\))?(\[\d+\])?", case.get("name", ""))
        require(match, "CASE_ID")
        if not match[2] and "(" in case.get("name"):
            require(case.get("name") in {
                "previewIsOfflineAndStageRequiresPin(Path)",
                "offlineEntrypointRequiresNoCredentialsAndSyncDefaultsOff(Path)",
                "offlinePreviewNeedsNoDbAndStageRequiresIndependentPin(Path)",
            }, "CASE_ID")
        name = match[1] + (match[2] or "")
        require(name in cases and name not in seen, "CASE_ID")
        seen.add(name)
        require(all(child.tag in {"skipped", "system-out", "system-err"} and not len(child)
                    for child in case), "CASE_FAILURE")
        skipped = case.findall("skipped")
        require(len(skipped) == int(skip), "UNEXPECTED_SKIP")
        if skip:
            require(skipped[0].attrib == {"message": LINUX_SKIP}, "UNEXPECTED_SKIP")
    require(seen == cases, "MISSING_CASE")


def verify(root, profile, marker, revision, system):
    require(profile in SYSTEMS and SYSTEMS[profile] == system, "PLATFORM")
    require(re.fullmatch("[0-9a-f]{40}", revision), "REVISION")
    require(not marker.is_symlink() and marker.is_file(), "MARKER")
    started, now = marker.stat().st_mtime_ns, time.time_ns()
    require(0 < now - started < 4 * 3600 * 10**9, "MARKER")
    expected = inventory(root / "src/test/java", profile)
    reports = root / "target/surefire-reports"
    require(not reports.parent.is_symlink() and not reports.is_symlink()
            and reports.is_dir(), "REPORT_DIRECTORY")
    files = {p.name for p in reports.iterdir() if p.suffix.lower() == ".xml"}
    require(files == {f"TEST-{name}.xml" for name in expected}, "SUITE_SET")
    for suite, cases in sorted(expected.items()):
        xml = read_suite(reports / f"TEST-{suite}.xml", started, now)
        check_suite(xml, suite, cases, profile)
    total = sum(map(len, expected.values()))
    skipped = 2 if profile == "linux-full" else 0
    # Hash the verified case identities, never properties, test output or secrets.
    contract = sorted((k, sorted(v)) for k, v in expected.items())
    return {"result": "reports_verified", "release_gate": "partial", "profile": profile,
            "revision": revision, "jdk": 21, "suites": len(expected), "tests": total,
            "passed": total - skipped, "skipped": skipped, "failures": 0, "errors": 0,
            "critical": {k: len(expected[PREFIX + k]) for k in CRITICAL} if profile == "linux-full"
            else {"llm.WindowsDpapiVaultTest": 2},
            "cases_sha256": hashlib.sha256(json.dumps(contract).encode()).hexdigest()}


def main(args):
    try:
        require(len(args) == 3, "ARGUMENTS")
        result = verify(Path.cwd(), args[0], Path(args[1]), args[2], platform.system())
    except Rejected as exc:
        result = {"result": "rejected", "code": str(exc)}
    except (OSError, ValueError, OverflowError, ET.ParseError):
        result = {"result": "rejected", "code": "UNREADABLE_REPORT_OR_SOURCE"}
    print(json.dumps(result, sort_keys=True))
    return int(result["result"] != "reports_verified")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
