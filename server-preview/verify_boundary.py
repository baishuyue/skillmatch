"""Run after clean verify. Uses only Python 3 standard library; never loads the JAR."""
from hashlib import sha256
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

BASE = Path(__file__).resolve().parent
TARGET = BASE / "target"
PACKAGE = "com/dgut/skillmatch/"
BRIDGE = {
    "main": [
        "catalog/CatalogPage", "model/EmploymentType", "model/WorkMode", "model/Role",
        "model/RequirementType", "model/JobMajor", "model/JobSkill",
        "recommendation/SelectedMatchPreview", "recommendation/EvidenceRanker",
    ],
    "test": ["recommendation/MatchScope", "recommendation/SyntheticPreviewSource"],
}
OWN_CLASSES = {
    "ResourceSubjectGate": ["Verified"],
    "ScopeReader": ["Approval", "Authority", "Binding", "Flow", "Mapping", "Permission",
                    "Profile", "Purpose", "Ratings", "Registration", "Role", "SelfAuthorization",
                    "Snapshot", "Subject", "TokenRef", "Use"],
    "SelfScopeGuard": ["Bound", "Comparison", "Frame", "Source", "Window"],
}
TESTS = {
    "com.dgut.skillmatch.server.identity.ResourceSubjectGateTest": 35,
    "com.dgut.skillmatch.server.identity.PinnedProofProfileTest": 10,
    "com.dgut.skillmatch.recommendation.SyntheticAuthenticatedPreviewTest": 59,
}


def check(ok, message):
    if not ok:
        raise SystemExit("FAIL: " + message)


def files(root):
    return {p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file()}


def verify_bridge():
    copy_root = TARGET / "preview-test-src"
    expected = {PACKAGE + path + ".java": kind for kind, paths in BRIDGE.items() for path in paths}
    check(files(copy_root) == set(expected), "unexpected or missing bridge source")
    for path, kind in sorted(expected.items()):
        original = BASE.parent / "src" / kind / "java" / path
        copied = (copy_root / path).read_bytes()
        check(copied == original.read_bytes(), "not a byte copy: " + path)
        check((TARGET / "test-classes" / Path(path).with_suffix(".class")).is_file(),
              "missing test compilation: " + path)
        print(sha256(copied).hexdigest(), path)
    print("Bridge:", len(expected), "identical sources, test classes present")


def verify_tests():
    reports = TARGET / "surefire-reports"
    check({p.name for p in reports.glob("TEST-*.xml")} == {"TEST-" + name + ".xml" for name in TESTS},
          "missing or unexpected test suite")
    for name, count in TESTS.items():
        root = ElementTree.parse(reports / ("TEST-" + name + ".xml")).getroot()
        check(root.get("name") == name and int(root.get("tests")) == len(root.findall("testcase")) == count,
              "test count changed: " + name)
        check(all(root.get(attr) == "0" for attr in ("errors", "failures", "skipped"))
              and root.get("flakes", "0") == "0", "unsuccessful tests: " + name)
        print(name, count, "passed, none skipped")


def verify_jar():
    expected = {PACKAGE + "server/identity/" + top + suffix + ".class"
                for top, nested in OWN_CLASSES.items() for suffix in [""] + ["$" + n for n in nested]}
    check(files(TARGET / "classes") == expected, "unexpected main output")
    artifacts = list(TARGET.glob("*.jar"))
    check(len(artifacts) == 1, "expected one thin JAR")
    manifest = "META-INF/MANIFEST.MF"
    metadata = "META-INF/maven/com.dgut.skillmatch/server-preview/"
    with ZipFile(artifacts[0]) as jar:
        entries = [p.filename for p in jar.infolist() if not p.is_dir()]
        check(len(set(entries)) == len(entries), "duplicate JAR entries")
        check(set(entries) == expected | {manifest, metadata + "pom.xml", metadata + "pom.properties"},
              "unexpected JAR content")
        check(b"main-class:" not in jar.read(manifest).lower(), "executable manifest")
        for name in expected:
            data = jar.read(name)
            check(data == (TARGET / "classes" / name).read_bytes() and data[:8] == bytes.fromhex("cafebabe00000041"),
                  "class mismatch or not Java 21: " + name)
    print("Thin JAR:", len(expected), "identity classes and 3 metadata files only")
    print(sha256(artifacts[0].read_bytes()).hexdigest(), artifacts[0].name)


if __name__ == "__main__":
    verify_bridge()
    verify_tests()
    verify_jar()
