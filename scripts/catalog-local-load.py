"""Fixed, closed-loop functional load check of a child JVM and synthetic MySQL only."""
import concurrent.futures
import hashlib
import http.client
import json
import math
import os
from pathlib import Path
import socket
import subprocess
import sys
import threading
import time

JAR = Path(__file__).resolve().parents[1] / "target" / "skillmatch-1.0.0-shaded.jar"
HOST = "127.0.0.1"
DATABASE = "skillmatch_test_catalog_load"
USER = "skillmatch_catalog_load"
# width, attempts per client. No retries, no arbitrary URL or workload arguments.
PHASES = [("warmup", 4, 50), ("steady", 8, 125), ("surge", 32, 75),
          ("burst", 64, 50), ("recovery", 4, 125)]


def expected(after):
    rows = [{"id": idx, "title": f"fixture-{idx}", "companyName": "SkillMatch test",
             "city": "test-only", "employmentType": "BOTH", "workMode": "ONSITE"}
            for idx in range(after + 5, after + 101, 5)]
    return {"items": rows, "nextAfter": after + 100 if after < 9900 else None}


def one(conn, after):
    start = time.perf_counter_ns()
    try:
        conn.request("GET", f"/v1/jobs?after={after}&limit=20")
        response = conn.getresponse()
        data = json.loads(response.read(131073))
        elapsed = time.perf_counter_ns() - start
        if response.status == 200 and data == expected(after):
            return "valid", elapsed
        if response.status == 503:
            if data == {"error": "CATALOG_BUSY"} and response.getheader("Retry-After") == "1":
                return "busy", elapsed
            if data == {"error": "CATALOG_UNAVAILABLE"}:
                return "unavailable", elapsed
    except TimeoutError:
        conn.close()
        return "timeout", time.perf_counter_ns() - start
    except (OSError, http.client.HTTPException, ValueError):
        conn.close()
    return "other", time.perf_counter_ns() - start


def phase(port, name, width, rounds):
    def mark():
        nonlocal start
        start = time.perf_counter()

    start = 0
    gate = threading.Barrier(width, action=mark, timeout=15)

    def run(worker):
        conn = http.client.HTTPConnection(HOST, port, timeout=5)
        try:
            gate.wait()
            return [one(conn, 100 * ((worker * 13 + i) % 100)) for i in range(rounds)]
        finally:
            conn.close()

    with concurrent.futures.ThreadPoolExecutor(max_workers=width) as pool:
        results = [item for batch in pool.map(run, range(width)) for item in batch]
        seconds = time.perf_counter() - start
    success = sorted(t for outcome, t in results if outcome == "valid")
    counts = {key: sum(outcome == key for outcome, _ in results)
              for key in ("valid", "busy", "unavailable", "timeout", "other")}
    if sum(counts.values()) != width * rounds:
        raise RuntimeError("lost attempts")
    ms = {f"p{p}": round(success[math.ceil(p * len(success) / 100) - 1] / 1e6, 3)
          if success else None for p in (50, 95, 99)}
    row = {"phase": name, "clients": width, "attempts": width * rounds, **counts,
           "valid_pct": round(100 * len(success) / len(results), 2),
           "elapsed_s": round(seconds, 6), "valid_per_s": round(len(success) / seconds, 2),
           "valid_ms": ms}
    print(json.dumps(row), flush=True)
    return bool(success) and not (counts["other"] or counts["timeout"] or counts["unavailable"]
                                  or name != "burst" and counts["busy"])


def main():
    if len(sys.argv) != 1:
        raise SystemExit("No arguments. Use only the documented local fixture.")
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG", "SKILLMATCH_CATALOG_DB_PORT",
                                      "SKILLMATCH_CATALOG_DB_PASSWORD") if k in os.environ}
    with socket.socket() as reserved:
        reserved.bind((HOST, 0))
        port = reserved.getsockname()[1]
    # The Windows JDK needs the OS paths even in a minimal child environment.
    if os.name == "nt":
        env.update({k: os.environ[k] for k in ("SYSTEMROOT", "WINDIR", "TEMP", "TMP") if k in os.environ})
    env.update(SKILLMATCH_CATALOG_DB_NAME=DATABASE, SKILLMATCH_CATALOG_DB_USER=USER,
               SKILLMATCH_CATALOG_PORT=str(port))
    print(json.dumps({"jar_sha256": hashlib.sha256(JAR.read_bytes()).hexdigest()}), flush=True)
    process = subprocess.Popen(["java", "-Xms64m", "-Xmx256m", "-cp", str(JAR),
                                "com.dgut.skillmatch.server.CatalogServer"],
                               env=env, stdout=subprocess.PIPE, text=True, errors="replace")
    try:
        if f"http://{HOST}:{port}" not in process.stdout.readline():
            raise RuntimeError("child catalog did not start")
        probe = http.client.HTTPConnection(HOST, port, timeout=5)
        try:
            for path, status in (("/healthz", "UP"), ("/readyz", "READY")):
                probe.request("GET", path)
                response = probe.getresponse()
                if response.status != 200 or json.loads(response.read(1024)) != {"status": status}:
                    raise RuntimeError(f"child catalog failed {path}; verify DB, grant views and TLS")
            if one(probe, 0)[0] != "valid":
                raise RuntimeError("expected the isolated synthetic catalog; verify DB, grants and TLS")
        finally:
            probe.close()
        results = []
        for conf in PHASES:
            if process.poll() is not None:
                raise RuntimeError("child process exited")
            results.append(phase(port, *conf))
    finally:
        process.terminate()
        try:
            logs, _ = process.communicate(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()
            raise
        for line in logs.splitlines():
            if line.startswith("[catalog-reads]"):
                print(line, file=sys.stderr)
    if not all(results):
        raise SystemExit("unexpected response, steady/recovery saturation, or no valid result")


if __name__ == "__main__":
    main()
