"""Reduce one manually obtained Karriere.NRW page. No network, grant or approval side effects."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re

DATASET = "https://ckan.open.nrw.de/dataset/stellenangebote_des_stellenmarkt_nrw_1568013545"
TERMS = "https://www.govdata.de/dl-de/by-2-0"
PREFIX = "https://karriere.nrw/stellenausschreibung/"
CREDIT = ("Quelle: Karriere.NRW — Landesamt für Finanzen NRW, Ministerium der Finanzen des Landes NRW "
          "/ Open.NRW. Stellenangebote des Arbeitgeberportals des Landes – Karriere.NRW. "
          "Bearbeitet durch SkillMatch: gefilterte Auswahl, Feldreduktion und Umbenennung, Datenformat "
          "angepasst. Ort bezeichnet den Behördenort, nicht notwendigerweise den Arbeitsort.")


def reject_duplicates(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON key")
        result[key] = value
    return result


def serialize(obj):
    return (json.dumps(obj, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def source_day(value, name):
    # Keep the source's calendar date; do not guess a time or convert an unknown deadline.
    if not isinstance(value, str) or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", value):
        raise ValueError(f"{name} must be YYYY-MM-DD")
    try:
        return datetime.date.fromisoformat(value)
    except ValueError:
        raise ValueError(f"{name} is not a calendar date") from None


def main():
    os.umask(0o077)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("search", type=Path)
    p.add_argument("out", type=Path)
    p.add_argument("--observed-at", required=True, help="actual UTC retrieval time YYYY-MM-DDTHH:MM:SSZ")
    p.add_argument("--through", required=True, help="operator's internal stop date YYYY-MM-DD")
    p.add_argument("--ids", nargs="+", required=True, help="reviewed UUIDs in the desired order")
    a = p.parse_args()
    if a.search.is_symlink() or not a.search.is_file() or a.search.stat().st_size > 4 * 1024 * 1024:
        p.error("expected a local search page under 4 MiB")
    captured = datetime.datetime.strptime(a.observed_at, "%Y-%m-%dT%H:%M:%SZ").date()
    expires = datetime.date.fromisoformat(a.through)
    if not captured <= expires <= captured + datetime.timedelta(days=90):
        p.error("internal review period outside 0–90 days")
    if not 1 <= len(a.ids) <= 10 or len(set(a.ids)) != len(a.ids):
        p.error("select one to ten distinct reviewed UUIDs")
    raw = a.search.read_bytes()
    rows = json.loads(raw, object_pairs_hook=reject_duplicates)["items"]
    if not isinstance(rows, list) or len(rows) > 100:
        p.error("not a single search page")
    jobs = []
    for uuid in a.ids:
        matched = [row for row in rows if row["uuid"] == uuid]
        if not re.fullmatch("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", uuid) or len(matched) != 1:
            p.error("UUID missing, invalid or duplicated on the page")
        row = matched[0]
        for key in ("title", "contracting_authority", "location"):
            field = row[key]
            if not isinstance(field, str) or not 1 <= len(field) <= 120 or not field.isprintable() or "@" in field:
                p.error("missing or suspect metadata")
        if "deadline" not in row:
            p.error("deadline field missing; explicit null means unknown")
        try:
            published = source_day(row.get("published"), "published")
            deadline = row["deadline"]
            closes = None if deadline is None else source_day(deadline, "deadline")
        except ValueError as exc:
            p.error(str(exc))
        if closes is not None and closes < published:
            p.error("deadline precedes publication")
        jobs.append(dict(id=uuid, title=row["title"], employer=row["contracting_authority"],
                         location=row["location"], reportedAt=row["published"],
                         closesAt=row["deadline"], url=PREFIX + uuid))
    body = serialize(dict(observedAt=a.observed_at, jobs=jobs))
    manifest = dict(sourceId="karriere-nrw", approvalRef="DL-DE-BY-2.0-NRW-" + captured.strftime("%Y%m%d"),
                    scope="PRIVATE_RESEARCH_ONLY", approvedThrough=a.through, datasetUrl=DATASET,
                    licenseId="dl-de/by-2-0", licenseUrl=TERMS, itemPrefix=PREFIX,
                    sourceZone="Europe/Berlin", attribution=CREDIT,
                    payloadSha256=hashlib.sha256(body).hexdigest())
    a.out.mkdir(mode=0o700, exist_ok=False)
    (a.out / "attribution.txt").write_text(f"{CREDIT}\n{DATASET}\ndl-de/by-2-0: {TERMS}\n", encoding="utf-8")
    (a.out / "manifest.json").write_bytes(serialize(manifest))
    (a.out / "jobs.json").write_bytes(body)
    print("Recheck employer, dates, source, rights and contents before independent approval.")
    print("searchSha256:", hashlib.sha256(raw).hexdigest(), "selected:", len(jobs))


if __name__ == "__main__":
    main()
