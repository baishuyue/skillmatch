"""Generate offline double-blind rating packets and compare two frozen rankings.
No database, network requests, third-party packages or automatic judgements.
"""
import argparse
from datetime import date, datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import secrets
import statistics

DEMO = "demo"
MODES = {DEMO: "全合成演练", "licensed_jobs": "真实授权岗位 × 合成画像",
         "holdout": "经授权的去标识留出集（须另验授权及独立性）"}
CHOICES = {"relevance": {"0", "1", "2", "X"}, "constraint": {"clear", "conflict", "unknown"},
           "action": {"useful", "partial", "unsupported", "unknown"}}


def check(ok, msg):
    if not ok:
        raise ValueError(msg)


def unique(items):
    out = {}
    for k, v in items:
        check(k not in out, "JSON 有重复键")
        out[k] = v
    return out


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"), object_pairs_hook=unique)


def canonical(obj):
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(",", ":"), allow_nan=False)


def digest(obj):
    return hashlib.sha256(canonical(obj).encode()).hexdigest()


def save(path, obj):
    with path.open("x", encoding="utf-8") as out:
        json.dump(obj, out, indent=2, ensure_ascii=False, allow_nan=False)
        out.write("\n")


def check_text(obj, key, maximum=1000):
    value = obj.get(key)
    check(isinstance(value, str) and 1 <= len(value.strip()) <= maximum, "缺少或超长字段: " + key)


def validate(data, *, today=None):
    mode = data["mode"]
    check(mode in MODES, "未知样本类型")
    snapshot = date.fromisoformat(data["as_of"])
    check_text(data, "ranker_ref")
    if mode != DEMO:
        check_text(data, "attribution", 3000)
        check_text(data, "job_rights_ref")
        if mode == "holdout":
            check_text(data, "consent_ref")
        day = datetime.now(timezone.utc).date() if today is None else today
        check(snapshot <= day <= date.fromisoformat(data["review_until"]), "评审授权窗口外")
    check(type(data.get("unranked", False)) is bool, "预审模式需用布尔值")
    jobs, people = data["jobs"], data["profiles"]
    check(jobs and people, "缺岗位或画像")
    for rows in (jobs, people):
        for row in rows:
            check_text(row, "id", 100)
        check(len(rows) == len({row["id"] for row in rows}), "重复岗位或画像编号")
    for job in jobs:
        for key in ("title", "tasks", "credit"):
            check_text(job, key, 2000)
    ids = {j["id"] for j in jobs}
    for person in people:
        check_text(person, "summary")
        if data.get("unranked"):
            check(not {"baseline", "alternative", "guidance"} & set(person), "预审不接受模型输出")
            continue
        for key in ("baseline", "alternative"):
            order = person[key]
            check(isinstance(order, list) and len(order) == len(ids) and set(order) == ids,
                  "两序列必须都是同一完整岗位集的排列")
        check(isinstance(person["guidance"], dict) and set(person["guidance"]) == ids,
              "每行应提供待评建议；没有建议请注明")
        for job_id in ids:
            check_text(person["guidance"], job_id)


def cards(manifest, role, pairs):
    data = manifest["input"]
    salt = manifest["nonce"] + role
    work = []
    for i, j in pairs:
        person, job = data["profiles"][i], data["jobs"][j]
        ref = digest([salt, i, j])[:24]
        work.append((ref, (i, j), {"ref": ref, "profile": person["summary"],
                    "title": job["title"], "tasks": job["tasks"], "credit": job["credit"],
                    "action": None if data.get("unranked") else person["guidance"][job["id"]]}))
    work.sort(key=lambda row: row[0])
    return work


def render(base, obj, role, pairs):
    bundle = {"run": digest(obj), "role": role, "kind": MODES[obj["input"]["mode"]],
              "credit": obj["input"].get("attribution", ""),
              "asOf": obj["input"]["as_of"], "unranked": obj["input"].get("unranked", False), "until": obj["input"].get("review_until"),
              "rows": [row for _, _, row in cards(obj, role, pairs)]}
    html = Path(__file__).with_name("review.html").read_text(encoding="utf-8")
    # The embedded JSON is inert. Display fields reach the DOM through textContent only.
    page = html.replace("__BUNDLE__", canonical(bundle).replace("<", r"\u003c"))
    with (base / (role + ".html")).open("x", encoding="utf-8") as stream:
        stream.write(page)


def all_pairs(obj):
    rows = obj["input"]
    return [(i, j) for i in range(len(rows["profiles"])) for j in range(len(rows["jobs"]))]


def freeze(data, out):
    validate(data)
    obj = {"input": data, "version": 1, "nonce": secrets.token_hex(16)}
    out.mkdir(mode=0o700, parents=True, exist_ok=False)
    save(out / "private.json", obj)
    for role in ("A", "B"):
        render(out, obj, role, all_pairs(obj))
    return digest(obj)


def ballot(manifest, role, pairs, obj):
    check(obj["role"] == role and obj["run"] == digest(manifest), "错误轮次或错误评审角色")
    check(obj["attested"] is True, "缺少独立性自声明")
    check(re.fullmatch("[A-Z0-9]{4,16}", obj["reviewer"]), "匿名评审码格式错误")
    expected = {ref: pair for ref, pair, _ in cards(manifest, role, pairs)}
    values = {}
    for record in obj["ratings"]:
        key = record["ref"]
        check(key in expected, "重复行、未分配行或越界仲裁")
        pair = expected.pop(key)
        for field, options in CHOICES.items():
            check(record[field] in options, "缺少有效判断：" + field)
        if manifest["input"].get("unranked"):
            check(record["action"] == "unknown", "预审无建议，不能评价行动")
        check_text(record, "reason", 400)
        values[pair] = {field: record[field] for field in CHOICES}
    check(not expected, "每个分配项都要判断；不足以判断请选相应未知项")
    return values


def profile_metrics(data, final, name):
    """One row per participant in frozen input order; do not export these rows."""
    idx = {j["id"]: i for i, j in enumerate(data["jobs"])}
    values = []
    for i, person in enumerate(data["profiles"]):
        rows = [final[i, idx[k]] for k in person[name]]
        grades = [int(r["relevance"]) for r in rows]
        positives = grades.count(2)
        def dcg(ordered):
            return sum((2**v-1) / math.log2(n+2) for n, v in enumerate(ordered[:5]))
        ideal = dcg(sorted(grades, reverse=True))
        top = rows[:3]
        values.append({"nDCG@5": dcg(grades) / ideal if ideal else 0,
                       "Recall@5": grades[:5].count(2) / positives if positives else 0,
                       "no_positive": positives == 0, "no_gain": ideal == 0,
                       "top3_slots": len(top),
                       "top3_conflict": sum(r["constraint"] == "conflict" for r in top),
                       "top3_unknown": sum(r["constraint"] == "unknown" for r in top),
                       "top3_useful": sum(r["action"] == "useful" for r in top),
                       "top3_action_unknown": sum(r["action"] == "unknown" for r in top)})
    return values


def summarize(values):
    # Preserve the project's E1 protocol; separately report valid-only denominators.
    result = {k: (statistics.mean(row[k] for row in values) if "@" in k else
                  sum(row[k] for row in values)) for k in values[0]}
    for metric, exclusion in (("nDCG@5", "no_gain"), ("Recall@5", "no_positive")):
        valid = [row[metric] for row in values if not row[exclusion]]
        result[metric + "_defined"] = {"profiles": len(valid), "mean": statistics.mean(valid) if valid else None}
    return result


def ranking(data, final, name):
    return summarize(profile_metrics(data, final, name))


def resolve(obj, a, b, c=None, *, today=None):
    """Validate ballots and adjudicate once for both comparison and offline checks."""
    data = obj["input"]
    validate(data, today=today)
    pairs = all_pairs(obj)
    check(a["reviewer"] != b["reviewer"], "两份表不能由同一匿名码提交")
    va, vb = ballot(obj, "A", pairs, a), ballot(obj, "B", pairs, b)
    disagreements = [pair for pair in pairs if va[pair] != vb[pair]]
    report = {"kind": MODES[data["mode"]], "run": digest(obj), "ranker_ref": data["ranker_ref"],
              "claim": "仅离线配对试点，不验证真人身份、岗位授权或上线条件",
              "profiles": len(data["profiles"]), "jobs": len(data["jobs"]), "pairs": len(pairs),
              "same_before_resolution": {f: sum(va[k][f] == vb[k][f] for k in pairs) for f in CHOICES},
              "declined_before_resolution": sum(v["relevance"] == "X" for v in [*va.values(), *vb.values()]),
              "reviews": 2 * len(pairs), "disputed_pairs": len(disagreements), "rankings": None}
    if data.get("unranked"):
        report["same_before_resolution"].pop("action")
    if disagreements and c is None:
        report["status"] = "awaiting_third_review"
        return report, disagreements, None
    final = {p: dict(va[p]) for p in pairs}
    if c is not None:
        check(disagreements and c["reviewer"] not in (a["reviewer"], b["reviewer"]), "无需仲裁或仲裁码重复")
        third = ballot(obj, "C", disagreements, c)
        for pair in disagreements:
            for field in CHOICES:
                if va[pair][field] != vb[pair][field]:
                    final[pair][field] = third[pair][field]
    unknown = sum(r["relevance"] == "X" for r in final.values())
    report["unknown_final"] = unknown
    if data.get("unranked"):
        report["status"] = "precheck_only"
    elif unknown:
        report["status"] = "insufficient_evidence"
    else:
        report["status"] = "descriptive_only"
        return report, [], final
    return report, [], None


def compare(obj, a, b, c=None):
    report, pending, final = resolve(obj, a, b, c)
    if final is not None:
        report["rankings"] = {name: ranking(obj["input"], final, name)
                              for name in ("baseline", "alternative")}
    return report, pending


def main():
    os.umask(0o077)
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest="cmd", required=True)
    f = commands.add_parser("freeze")
    f.add_argument("pool", type=Path)
    score = commands.add_parser("compare")
    for key in ("private", "A", "B"):
        score.add_argument(key, type=Path)
    score.add_argument("--C", type=Path)
    for sub in (f, score):
        sub.add_argument("out", type=Path)
    args = cli.parse_args()
    try:
        if args.cmd == "freeze":
            print("冻结摘要（请另行留存）:", freeze(read(args.pool), args.out))
            return
        obj = read(args.private)
        report, pending = compare(obj, read(args.A), read(args.B), read(args.C) if args.C else None)
        args.out.mkdir(mode=0o700, parents=True, exist_ok=False)
        save(args.out / "report.json", report)
        if pending:
            render(args.out, obj, "C", pending)
        print(report["status"], "；分歧条数:", report["disputed_pairs"])
    except (ValueError, TypeError, KeyError, OSError) as exc:
        cli.error("校验失败，未出评分：" + (str(exc) if type(exc) == ValueError else type(exc).__name__))


if __name__ == "__main__":
    main()
