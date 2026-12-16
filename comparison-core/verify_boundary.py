"""After clean verify: audit the build, then exercise just the JAR from a separate named module."""
import os
from hashlib import sha256
from pathlib import Path
from shutil import copyfile
from subprocess import run
from tempfile import TemporaryDirectory
from xml.etree import ElementTree
from zipfile import ZipFile

BASE = Path(__file__).resolve().parent
TARGET = BASE / "target"
PACKAGE = "com/dgut/skillmatch/"
MAIN = {
    "model/JobMajor": [], "model/JobSkill": [], "model/RequirementType": [], "model/Role": [],
    "recommendation/EvidenceRanker": ["Assessment", "Check", "Opening", "Range", "State", "Term"],
    "recommendation/SelectedMatchPreview": [
        "Access", "Facts", "Frame", "Interval", "Member", "Profile", "Purpose", "Receipt",
        "Request", "RequestBoundSource", "Row", "Scope", "Source",
    ],
}
HELPERS = ["catalog/CatalogPage", "model/EmploymentType", "model/WorkMode"]
TESTS = {"EvidenceRankerTest": 7, "SelectedMatchPreviewTest": 15}
DESCRIPTOR = "module-info.class"
JAVA = {k: v for k, v in os.environ.items() if k not in
        {"CLASSPATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS"}}
JAVAC = ["javac", "--release", "21", "-encoding", "UTF-8", "-proc:none", "-implicit:none", "-g",
         "--class-path", "empty"]


def check(ok, message):
    if not ok:
        raise SystemExit("FAIL: " + message)


def files(root):
    return {p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file()}


def inputs(goal):
    status = TARGET / "maven-status/maven-compiler-plugin" / goal / ("default-" + goal)
    return sorted(Path(p).resolve() for p in (status / "inputFiles.lst").read_text(encoding="utf-8").splitlines())


def verify_build():
    src = BASE.parent / "src"
    main = [src / "main/java" / (PACKAGE + name + ".java") for name in MAIN]
    main.append(BASE / "src/main/java/module-info.java")
    tests = [src / "main/java" / (PACKAGE + name + ".java") for name in HELPERS]
    tests += [src / "test/java" / (PACKAGE + "recommendation/" + name + ".java")
              for name in ["MatchScope", "SyntheticPreviewSource", *TESTS]]
    check(inputs("compile") == sorted(main), "main inputs are not the six canonical sources + descriptor")
    check(inputs("testCompile") == sorted(tests), "wrong test inputs")
    classes = {PACKAGE + top + suffix + ".class" for top, nested in MAIN.items()
               for suffix in [""] + ["$" + name for name in nested]}
    expected = classes | {DESCRIPTOR}
    check(files(TARGET / "classes") == expected, "wrong main output")
    check(expected.isdisjoint(files(TARGET / "test-classes")), "main code duplicated in tests")

    reports = TARGET / "surefire-reports"
    suites = {"com.dgut.skillmatch.recommendation." + name: count for name, count in TESTS.items()}
    check({p.name for p in reports.glob("TEST-*.xml")} == {"TEST-" + n + ".xml" for n in suites},
          "missing or unexpected tests")
    for name, count in suites.items():
        root = ElementTree.parse(reports / ("TEST-" + name + ".xml")).getroot()
        check(root.get("name") == name and int(root.get("tests")) == len(root.findall("testcase")) == count
              and all(root.get(a) == "0" for a in ["errors", "failures", "skipped"])
              and root.get("flakes", "0") == "0", "wrong test results: " + name)
        print(name, count, "passed, none skipped")

    # With no source path specified javac falls back to the explicitly EMPTY class path.
    with TemporaryDirectory() as folder:
        work = Path(folder)
        (work / "empty").mkdir()
        run([*JAVAC, "-d", "out", *main], cwd=work, env=JAVA, check=True)
        check(files(work / "out") == expected, "wrong independent javac output")
        for path in classes:
            check((work / "out" / path).read_bytes() == (TARGET / "classes" / path).read_bytes(),
                  "Maven output differs from explicit-source javac: " + path)
    return expected


def verify_archive(expected):
    artifacts = list(TARGET.glob("*.jar"))
    check(len(artifacts) == 1, "expected one thin JAR")
    manifest = "META-INF/MANIFEST.MF"
    meta = "META-INF/maven/com.dgut.skillmatch/comparison-core/"
    with ZipFile(artifacts[0]) as jar:
        entries = [p.filename for p in jar.infolist() if not p.is_dir()]
        check(len(entries) == len(set(entries)), "duplicate JAR entries")
        check(set(entries) == expected | {manifest, meta + "pom.xml", meta + "pom.properties"},
              "unexpected JAR content")
        check(not any(k in jar.read(manifest).lower() for k in [b"main-class:", b"class-path:"]),
              "launcher or manifest class path")
        for name in expected:
            data = jar.read(name)
            check(data[:8] == bytes.fromhex("cafebabe00000041"), "not Java 21: " + name)
            # The JAR plugin adds package metadata. RankCheck inspects the packaged descriptor.
            if name != DESCRIPTOR:
                check(data == (TARGET / "classes" / name).read_bytes(), "changed class: " + name)
    print("Thin JAR:", len(expected) - 1, "classes + descriptor + 3 metadata files")
    print(sha256(artifacts[0].read_bytes()).hexdigest(), artifacts[0].name)
    return artifacts[0]


def verify_consumer(artifact):
    with TemporaryDirectory() as folder:
        work = Path(folder)
        (work / "empty").mkdir()
        copyfile(artifact, work / "core.jar")
        for path in ["module-info.java", "RankCheck.java"]:
            copyfile(BASE / "consumer" / path, work / path)
        options = {"cwd": work, "env": JAVA}
        deps = run(["jdeps", "--print-module-deps", "core.jar"], **options, check=True, capture_output=True)
        check(deps.stdout.strip() == b"java.base", "unexpected dependencies")
        compiler = [*JAVAC, "--module-path", "core.jar"]
        run([*compiler, "-d", "out", "module-info.java", "RankCheck.java"], **options, check=True)
        run(["java", "--class-path", "empty", "--module-path", os.pathsep.join(["out", "core.jar"]),
             "--module", "comparison.check/check.RankCheck", "core.jar"], **options, check=True)

        private_type = "com.dgut.skillmatch.recommendation.SelectedMatchPreview"
        (work / "Denied.java").write_text("package check; import " + private_type + ";\n", encoding="utf-8")
        result = run([*compiler, "-XDrawDiagnostics", "-d", "denied", "module-info.java", "Denied.java"],
                     **options, capture_output=True, text=True)
        check(result.returncode == 1 and result.stderr.count("compiler.err.") == 1
              and "compiler.err.not.def.public.cant.access: " + private_type in result.stderr,
              "expected only a package-private import error")
        print("jdeps: java.base only. External import of SelectedMatchPreview correctly refused.")


if __name__ == "__main__":
    verify_consumer(verify_archive(verify_build()))
