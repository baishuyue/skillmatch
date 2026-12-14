#!/usr/bin/env python3
"""E2: local opt-in feasibility pilot. Standard library only. See docs/e2-pilot.md."""
import argparse
import csv
from datetime import datetime, timedelta, timezone
import hashlib
import json
from pathlib import Path
import re
import secrets
from statistics import median

DAY = timedelta(days=1)
ARMS = ("control", "candidate")
FIELDS = ("token", "status", "step", "elapsed_ms", "evidence", "submitted_at", "checked_at", "harm")
KEYS = {"mode", "eligible_consented", "start_at", "control_git", "candidate_git",
        "protocol_sha256", "groups"}


class Invalid(ValueError):
    pass


def require(ok, message):
    if not ok:
        raise Invalid(message)


def utc(value):
    require(type(value) is str and re.fullmatch(
        r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{3})?Z", value),
        "时间须为 UTC，如 2025-01-01T00:00:00Z，可带三位毫秒")
    try:
        return datetime.fromisoformat(value[:-1] + "+00:00")
    except ValueError:
        raise Invalid("日期或时间不存在") from None


def object_unique(pairs):
    data = dict(pairs)
    require(len(data) == len(pairs), "JSON 字段重复")
    return data


def is_hex(value, size):
    return type(value) is str and re.fullmatch("[a-f0-9]{%d}" % size, value)


def validate(plan):
    require(type(plan) is dict and plan.keys() == KEYS, "方案字段不匹配")
    require(plan["mode"] in ("demo", "pilot"), "仅支持 demo / pilot")
    require(plan["eligible_consented"] is True, "只允许已核实资格、目标及自愿授权的样本")
    require(all(is_hex(plan[a + "_git"], 40) for a in ARMS)
            and plan["control_git"] != plan["candidate_git"]
            and is_hex(plan["protocol_sha256"], 64), "请锁定不同版本和方案摘要")
    start = utc(plan["start_at"])
    require(start.year < 9999, "时间超出支持范围")
    groups = plan["groups"]
    require(type(groups) is list and 1 <= len(groups) <= 9, "检查分层数量")
    seen = set()
    for group in groups:
        require(type(group) is dict and group.keys() == {"industry", "skills", "count"},
                "分层只允许行业、技能数量档和人数")
        key = group["industry"], group["skills"]
        require(key[0] in ("internet", "robotics", "manufacturing")
                and key[1] in ("zero", "one_two", "three_plus") and key not in seen,
                "行业或技能分层无效、重复")
        seen.add(key)
        require(type(group["count"]) is int and group["count"] > 0, "人数必须为正整数")
    require(2 <= sum(g["count"] for g in groups) <= 10000, "试点人数应为 2–10000")
    return start


def random_arms(groups):
    rng = secrets.SystemRandom()
    counts = [g["count"] for g in groups]
    odd = [i for i, n in enumerate(counts) if n % 2]
    rng.shuffle(odd)
    offset = rng.randrange(2)
    extras = {index: ARMS[(i + offset) % 2] for i, index in enumerate(odd)}
    for i, n in enumerate(counts):
        arms = list(ARMS) * (n // 2)
        if n % 2:
            arms.append(extras[i])
        rng.shuffle(arms)
        yield from arms


def freeze(source, folder):
    plan = json.loads(source.read_text(encoding="utf-8"), object_pairs_hook=object_unique)
    start = validate(plan)
    require(plan["mode"] == "demo" or start > datetime.now(timezone.utc),
            "真实试点须在展示前冻结")
    allocation = [{"token": secrets.token_hex(16), "arm": arm}
                  for arm in random_arms(plan["groups"])]
    require(len({row["token"] for row in allocation}) == len(allocation), "随机码重复")
    data = json.dumps({"plan": plan, "allocation": allocation}, indent=2).encode()
    folder.mkdir(mode=0o700, exist_ok=False)
    with (folder / "allocation.json").open("xb") as stream:
        stream.write(data)
    with (folder / "observations.csv").open("x", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows({"token": row["token"]} for row in allocation)
    return hashlib.sha256(data).hexdigest()


def read_allocation(folder, pin):
    raw = (folder / "allocation.json").read_bytes()
    require(hashlib.sha256(raw).hexdigest() == pin, "冻结摘要不符")
    obj = json.loads(raw, object_pairs_hook=object_unique)
    require(type(obj) is dict and obj.keys() == {"plan", "allocation"}, "分配表格式错误")
    plan, rows = obj["plan"], obj["allocation"]
    start = validate(plan)
    require(datetime.now(timezone.utc) >= start + 14 * DAY, "未到核验截止时间，禁止中途试算")
    require(type(rows) is list and len(rows) == sum(g["count"] for g in plan["groups"]),
            "分配人数不符")
    assignments = {}
    offset = 0
    for group in plan["groups"]:
        n = group["count"]
        controls = 0
        for row in rows[offset:offset + n]:
            require(type(row) is dict and row.keys() == {"arm", "token"}
                    and row["arm"] in ARMS and is_hex(row["token"], 32)
                    and row["token"] not in assignments, "分配码或分组异常")
            assignments[row["token"]] = row["arm"]
            controls += row["arm"] == "control"
        require(abs(n - 2 * controls) <= 1, "分层不平衡")
        offset += n
    require(abs(len(rows) - 2 * list(assignments.values()).count("control")) <= 1,
            "两臂分配不平衡")
    return plan, start, assignments


def classify(row, start):
    _, status, step, ms, evidence, submitted, checked, harm = row
    if status in ("", "withdrawn"):
        require(not any(row[2:]), "未回报或撤权行不应保留结果")
        state = "withdrawn" if status else "missing"
        return state, state, state, None
    require(status == "active" and harm in ("yes", "no", ""), "状态或误导判断错误")
    require(step in ("correct", "incorrect", "timeout", "pending", ""), "首步判断错误")
    elapsed = None
    if step in ("correct", "incorrect", "pending"):
        require(re.fullmatch(r"0|[1-9][0-9]{0,8}", ms) and int(ms) <= 604800000,
                "回答耗时须为七日内的整数毫秒")
        elapsed = int(ms)
        if elapsed > 120000:
            step = "timeout"
    else:
        require(not ms, "无回答时不能填耗时")

    require(evidence in ("accepted", "rejected", "pending", "not_submitted", ""), "凭据状态错误")
    if evidence in ("accepted", "rejected", "pending"):
        received = utc(submitted)
        require(start <= received <= start + 14 * DAY, "提交时间不在观察期")
        if evidence == "pending":
            require(not checked, "未决时不应有核验时间")
        else:
            require(received <= utc(checked) <= start + 14 * DAY, "核验时间早于提交或已过截止")
        if received > start + 7 * DAY:
            evidence = "late"
    else:
        require(not submitted and not checked, "未交或缺测不应有提交、核验时间")
    require(step or evidence or harm, "没有观察记录时请仅保留编号")
    return step or "missing", evidence or "missing", harm or "missing", elapsed


def summarize(observations):
    n = len(observations)
    steps, evidence, harms, times = zip(*observations)
    return {
        "allocated": n, "no_report": observations.count(("missing", "missing", "missing", None)),
        "withdrawn": steps.count("withdrawn"),
        "step": {s: steps.count(s) for s in ("correct", "incorrect", "timeout", "pending",
                                             "missing", "withdrawn")},
        "step_verified_per_allocated": steps.count("correct") / n,
        "timed_answers": len(times) - times.count(None),
        "median_ms": median(t for t in times if t is not None) if any(t is not None for t in times) else None,
        "evidence": {s: evidence.count(s) for s in ("accepted", "rejected", "not_submitted",
                                                    "late", "pending", "missing", "withdrawn")},
        "evidence_verified_per_allocated": evidence.count("accepted") / n,
        "harm": {s: harms.count(s) for s in ("yes", "no", "missing", "withdrawn")},
    }


def report(folder, pin):
    plan, start, assignments = read_allocation(folder, pin)
    seen = {}
    with (folder / "observations.csv").open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.reader(stream, strict=True)
        require(next(reader, None) == list(FIELDS), "观察表列名不符，不接收额外字段")
        for row in reader:
            require(len(row) == len(FIELDS) and row[0] in assignments and row[0] not in seen,
                    f"第 {reader.line_num} 行列数异常、编号未知或重复")
            try:
                seen[row[0]] = classify(row, start)
            except Invalid as error:
                raise Invalid(f"第 {reader.line_num} 行：{error}") from None
    by_arm = {a: [] for a in ARMS}
    for token, arm in assignments.items():
        by_arm[arm].append(seen.get(token, ("missing", "missing", "missing", None)))
    return {
        "mode": plan["mode"],
        "scope": "synthetic_only" if plan["mode"] == "demo" else "unverified_feasibility_only",
        "start_at": plan["start_at"], "submit_hours": 168, "lock_hours": 336,
        "eligible_allocated": len(assignments), "absent_rows": len(assignments) - len(seen),
        "arms": {a: summarize(by_arm[a]) for a in ARMS},
    }


def main():
    parser = argparse.ArgumentParser(description="E2 自愿试点离线统计；只接受无身份的预设字段")
    commands = parser.add_subparsers(required=True, dest="cmd")
    register = commands.add_parser("freeze")
    register.add_argument("plan", type=Path)
    register.add_argument("folder", type=Path)
    score = commands.add_parser("report")
    score.add_argument("folder", type=Path)
    score.add_argument("pin")
    args = parser.parse_args()
    try:
        if args.cmd == "freeze":
            print(freeze(args.plan, args.folder))
        else:
            print(json.dumps(report(args.folder, args.pin), indent=2))
    except Invalid as error:
        parser.error(str(error))
    except (ValueError, OSError, csv.Error, RecursionError):
        parser.error("读写失败：请检查新目录、编码、文件权限或数据格式")


if __name__ == "__main__":
    main()
