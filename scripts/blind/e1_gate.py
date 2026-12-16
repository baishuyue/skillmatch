"""Offline E1 holdout audit. No database, network, identity lookup or promotion.

Digest pins must come from independent custody, not from the bundle being checked.
See docs/e1-gate.md for the trust boundary and field definitions.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
from pathlib import Path
import random
import re
import statistics

import blind_review as br

SEED, DRAWS = 20261213, 10_000
SECTORS = ("internet", "robotics", "manufacturing")
MINIMUM = {"all": 200, "sparse": 50, **dict.fromkeys(SECTORS, 40)}
ARMS = {"baseline": "v3", "alternative": "E1"}
VERIFICATIONS = {
    "job_rights", "consent", "deidentified", "development_isolated",
    "independent_human_reviewers", "unseen_before_freeze", "no_label_leakage",
    "complete_visible_snapshot", "actual_ranker_outputs",
}


class Blocked(ValueError):
    """Only fixed, non-identifying codes are safe to emit."""


def require(ok, code):
    if not ok:
        raise Blocked(code)


def sha(value):
    return isinstance(value, str) and re.fullmatch("[a-f0-9]{64}", value) is not None


def utc(text):
    require(re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", text),
            "INVALID_TIME")
    return datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


def receipt(path, pin, *, now):
    raw = path.read_bytes()
    require(sha(pin) and hashlib.sha256(raw).hexdigest() == pin, "UNTRUSTED_RECEIPT")
    doc = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=br.unique)
    require(doc["scope"] == "E1-human-holdout-v1" and isinstance(doc["verified"], dict)
            and set(doc["verified"]) == VERIFICATIONS
            and all(v is True for v in doc["verified"].values()), "APPROVAL_INCOMPLETE")
    require(type(doc["withdrawals"]) is int and doc["withdrawals"] == 0, "WITHDRAWN")
    reviewed = utc(doc["reviewed_at"])
    require(reviewed <= now, "FUTURE_RECEIPT")
    require(reviewed.date() == now.date(), "STALE_RECEIPT")
    return doc


def snapshot_digest(data):
    # Not a digest of the ranks: each arm must have consumed the same inputs.
    return br.digest({
        "snapshot_at": data["e1"]["snapshot_at"],
        "jobs": data["jobs"],
        "profiles": {p["id"]: p["levels"] for p in data["profiles"]},
    })


def output_digest(data, name):
    return br.digest({p["id"]: p[name] for p in data["profiles"]})


def validate_holdout(obj, frozen_run, approval, *, today=None):
    require(set(obj) == {"version", "nonce", "input"}
            and type(obj["version"]) is int and obj["version"] == 1
            and re.fullmatch("[a-f0-9]{32}", obj["nonce"])
            and sha(frozen_run) and br.digest(obj) == frozen_run == approval["run"],
            "FREEZE_MISMATCH")
    data = obj["input"]
    require(data["mode"] == "holdout" and not data.get("unranked"), "NOT_RANKED_HOLDOUT")
    require(set(data) - {"unranked"} == {"mode", "as_of", "ranker_ref", "attribution",
                                        "job_rights_ref", "consent_ref", "review_until",
                                        "jobs", "profiles", "e1"}, "INVALID_HOLDOUT_FIELDS")
    br.validate(data, today=today)  # Rights window, full permutations, unique rows, all guidance.
    meta = data["e1"]
    require(meta["origin"] == "human_holdout", "NOT_HUMAN_HOLDOUT")
    require(set(meta) == {"origin", "parameters_frozen_at", "snapshot_at", "sealed_at", *ARMS},
            "INVALID_FREEZE_FIELDS")
    frozen, observed = utc(meta["parameters_frozen_at"]), utc(meta["snapshot_at"])
    require(frozen < observed <= utc(meta["sealed_at"]) <= utc(approval["reviewed_at"])
            and observed.date().isoformat() == data["as_of"], "INVALID_CHRONOLOGY")

    published = []
    for job in data["jobs"]:
        require(set(job) == {"id", "title", "tasks", "credit", "published_at", "requirements_sha256"}
                and sha(job["requirements_sha256"]), "INVALID_JOB")
        published.append(utc(job["published_at"]))
    require(frozen < max(published) <= observed, "NO_NEW_JOB_OR_FUTURE_JOB")

    dev = approval["development_ids"]
    require(isinstance(dev, list) and dev and all(map(sha, dev)) and len(set(dev)) == len(dev),
            "INVALID_DEVELOPMENT_ROSTER")
    dev = set(dev)
    for person in data["profiles"]:
        require(set(person) == {"id", "summary", "levels", "sector", "guidance", *ARMS}
                and sha(person["id"]) and person["sector"] in SECTORS, "INVALID_PROFILE")
        require(person["id"] not in dev, "DEVELOPMENT_OVERLAP")
        levels = person["levels"]
        require(isinstance(levels, dict)
                and all(re.fullmatch("[1-9][0-9]*", key) and type(v) is int and 1 <= v <= 5
                        for key, v in levels.items()), "INVALID_SELF_RATINGS")

    snapshot = snapshot_digest(data)
    require(snapshot == approval["snapshot_sha256"], "SNAPSHOT_MISMATCH")
    for name, algorithm in ARMS.items():
        arm = meta[name]
        require(set(arm) == {"algorithm", "artifact_sha256", "snapshot_sha256", "output_sha256"}
                and arm["algorithm"] == algorithm and sha(arm["artifact_sha256"])
                and arm["artifact_sha256"] == approval["artifacts"][name], "RANKER_MISMATCH")
        require(arm["snapshot_sha256"] == snapshot, "SNAPSHOT_MISMATCH")
        require(arm["output_sha256"] == output_digest(data, name), "OUTPUT_MISMATCH")
    require(meta["baseline"]["artifact_sha256"] != meta["alternative"]["artifact_sha256"],
            "RANKER_MISMATCH")


def groups(people):
    result = {k: [] for k in (*MINIMUM, "cold", "non_sparse")}
    # Avoid Monte Carlo variation from a changed iteration order.
    for i in sorted(range(len(people)), key=lambda i: people[i]["id"]):
        person = people[i]
        result["all"].append(i)
        result[person["sector"]].append(i)
        result["sparse" if len(person["levels"]) <= 2 else "non_sparse"].append(i)
        if not person["levels"]:
            result["cold"].append(i)
    return result


def paired_interval(deltas):
    """Resample paired person-level differences, never jobs or separate arms."""
    rng = random.Random(SEED)
    n = len(deltas)
    estimates = [math.fsum(rng.choices(deltas, k=n)) / n for _ in range(DRAWS)]
    cuts = statistics.quantiles(estimates, n=40, method="inclusive")
    return {"seed": SEED, "draws": DRAWS, "participants": n,
            "mean": statistics.mean(deltas), "ci95": [cuts[0], cuts[-1]]}


def analyze(data, final, cohorts):
    metrics = {name: br.profile_metrics(data, final, name) for name in ARMS}
    by_group = {
        key: {name: br.summarize([rows[i] for i in indices])
              for name, rows in metrics.items()} if indices else None
        for key, indices in cohorts.items()
    }
    interval = paired_interval([metrics["alternative"][i]["nDCG@5"]
                                - metrics["baseline"][i]["nDCG@5"] for i in cohorts["all"]])
    checks = {"nDCG_lower_positive": interval["ci95"][0] > 0}
    for key in ("all", "sparse"):
        group = by_group[key]
        checks["recall_not_lower_" + key] = (
            group is not None and group["alternative"]["Recall@5"] >= group["baseline"]["Recall@5"])
    return {"groups": by_group, "delta_nDCG@5": interval, "checks": checks}


def result(status, reasons, **fields):
    return {"status": status, "auto_promote": False, "reasons": reasons,
            "minimum": MINIMUM, "rankings": None, **fields}


def _assess(obj, ballots, approval, *, today=None):
    data = obj["input"]
    require(approval["ballots"] == {k: br.digest(v) for k, v in ballots.items()},
            "BALLOT_MISMATCH")
    summary, pending, final = br.resolve(obj, ballots["A"], ballots["B"], ballots.get("C"), today=today)
    cohorts = groups(data["profiles"])
    counts = {k: len(v) for k, v in cohorts.items()}
    evidence = {k: summary[k] for k in ("jobs", "pairs", "reviews", "disputed_pairs",
                                        "same_before_resolution", "declined_before_resolution")}
    evidence["participants"] = counts
    evidence["unknown_final"] = summary.get("unknown_final")
    evidence["decline_rate"] = summary["declined_before_resolution"] / summary["reviews"]
    evidence["retention"] = {k: sum(len(p[k]) for p in data["profiles"]) / summary["pairs"]
                             for k in ARMS}
    missing = ["MIN_" + key.upper() for key, n in MINIMUM.items() if counts[key] < n]
    if pending:
        missing.append("AWAITING_THIRD_REVIEW")
    elif final is None:
        missing.append("INCOMPLETE_RELEVANCE")
    if summary["jobs"] <= 5:
        evidence["recall_warning"] = "ALL_CANDIDATES_IN_TOP_FIVE"
    return {"reasons": missing, "evidence": evidence,
            "rankings": None if missing else analyze(data, final, cohorts)}


def evaluate(args, *, now=None):
    if not all((args.private, args.A, args.B, args.frozen_run, args.approval, args.approval_sha256)):
        return result("INSUFFICIENT_EVIDENCE", ["MISSING_REQUIRED_EVIDENCE"])
    try:
        # Capture one UTC clock reading, including across midnight or DST.
        now = datetime.now(timezone.utc) if now is None else now.astimezone(timezone.utc)
        approval = receipt(args.approval, args.approval_sha256, now=now)
        obj = br.read(args.private)
        validate_holdout(obj, args.frozen_run, approval, today=now.date())
        ballots = {k: br.read(getattr(args, k)) for k in "ABC" if getattr(args, k)}
        audit = _assess(obj, ballots, approval, today=now.date())
        if audit["reasons"]:
            return result("INSUFFICIENT_EVIDENCE", **audit)
        audit["reasons"] = [key for key, ok in audit["rankings"]["checks"].items() if not ok]
        status = "CRITERIA_NOT_MET" if audit["reasons"] else "MANUAL_REVIEW_ONLY"
        return result(status, **audit)
    except Blocked as exc:
        return result("INSUFFICIENT_EVIDENCE", [str(exc)])
    except (OSError, ValueError, KeyError, AttributeError, IndexError, TypeError,
            OverflowError, RecursionError):
        # No exception text: invalid keys, filenames and values may be identifying.
        return result("INSUFFICIENT_EVIDENCE", ["INVALID_OR_INACCESSIBLE_INPUT"])


class GateParser(argparse.ArgumentParser):
    def error(self, message):
        # argparse normally echoes unexpected input, which can include paths.
        print(br.canonical(result("INSUFFICIENT_EVIDENCE", ["INVALID_ARGUMENTS"])))
        self.exit(2)


def main(argv=None, *, now=None):
    cli = GateParser(description=__doc__, allow_abbrev=False)
    for key in ("private", "A", "B"):
        cli.add_argument(key, type=Path, nargs="?")
    cli.add_argument("--C", type=Path)
    cli.add_argument("--frozen-run")
    cli.add_argument("--approval", type=Path)
    cli.add_argument("--approval-sha256")
    report = evaluate(cli.parse_args(argv), now=now)
    print(br.canonical(report))
    return 0 if report["status"] == "MANUAL_REVIEW_ONLY" else 2


if __name__ == "__main__":
    raise SystemExit(main())
