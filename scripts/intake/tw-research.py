"""Emit MySQL 8 SQL for one reviewed private 44062 snapshot, never the app database."""
import hashlib
import json
import sys
from pathlib import Path

# Pin both reviewed files, including attribution, scope and field semantics.
MANIFEST = "97d2c6631d4788b7efa532e079868b49b45dba3397b78662d9e91f9b8cef682e"


def checked(path, digest):
    data = Path(path).read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise SystemExit("Unreviewed file: SHA-256 mismatch")
    return json.loads(data)


def literal(value):
    return "CONVERT(X'" + value.encode("utf-8").hex() + "' USING utf8mb4)"


def render(manifest, payload):
    meta = checked(manifest, MANIFEST)
    batch = checked(payload, meta["payloadSha256"])
    # reportedAt is TRANDATE (last update), NOT publication or observation.
    keys = ("id", "title", "employer", "location", "reportedAt", "closesAt", "url")
    rows = [tuple(job[k] for k in keys) for job in batch["jobs"]]
    values = ",\n".join("(" + ",".join(map(literal, row)) + ",@digest)" for row in rows)
    return f"""CREATE DATABASE IF NOT EXISTS skillmatch_tw_research CHARACTER SET utf8mb4;
USE skillmatch_tw_research;
CREATE TABLE IF NOT EXISTS source_batch (
  sha256 CHAR(64) PRIMARY KEY, observed_utc DATETIME NOT NULL, metadata JSON NOT NULL
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS observations (
  hire_id VARCHAR(24) PRIMARY KEY, title VARCHAR(255) NOT NULL,
  employer VARCHAR(255) NOT NULL, location VARCHAR(120) NOT NULL,
  provider_updated DATE NOT NULL, closes_on DATE NOT NULL,
  detail_url VARCHAR(512) NOT NULL UNIQUE,
  batch_sha256 CHAR(64) NOT NULL, FOREIGN KEY (batch_sha256) REFERENCES source_batch(sha256),
  CHECK(provider_updated <= closes_on)
) ENGINE=InnoDB;
START TRANSACTION;
SET @digest={literal(meta['payloadSha256'])};
SET @observed={literal(batch['observedAt'].replace('T', ' ').rstrip('Z'))};
SET @metadata={literal(json.dumps(meta, ensure_ascii=False))};
INSERT INTO source_batch VALUES (@digest,@observed,@metadata)
 ON DUPLICATE KEY UPDATE sha256=sha256;
CREATE TEMPORARY TABLE reviewed LIKE observations;
INSERT INTO reviewed (hire_id,title,employer,location,provider_updated,closes_on,detail_url,batch_sha256)
 VALUES {values};
INSERT INTO observations SELECT * FROM reviewed WHERE TRUE
 ON DUPLICATE KEY UPDATE hire_id=observations.hire_id;
SELECT ROW_COUNT() AS inserted;
CREATE TEMPORARY TABLE verify_import (exact_count INT CHECK(exact_count=13));
INSERT INTO verify_import SELECT COUNT(*) FROM observations o JOIN reviewed r USING(hire_id)
 JOIN source_batch s ON s.sha256=o.batch_sha256
 WHERE s.observed_utc=@observed AND s.metadata=CAST(@metadata AS JSON)
 AND BINARY o.title=BINARY r.title AND BINARY o.employer=BINARY r.employer
 AND BINARY o.location=BINARY r.location AND o.provider_updated=r.provider_updated
 AND o.closes_on=r.closes_on AND BINARY o.detail_url=BINARY r.detail_url AND o.batch_sha256=r.batch_sha256;
DROP TEMPORARY TABLE reviewed,verify_import;
COMMIT;
SELECT COUNT(*) AS rows_tw, COUNT(DISTINCT employer) AS employers,
 COUNT(DISTINCT detail_url) AS urls, MIN(provider_updated), MAX(provider_updated),
 MIN(closes_on), MAX(closes_on) FROM observations WHERE batch_sha256=@digest;
SELECT observed_utc,metadata->>'$.region',metadata->>'$.reviewState',metadata->>'$.licenseId'
 FROM source_batch WHERE sha256=@digest;
"""


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("Usage: tw-research.py tw-metadata.json tw-jobs.json")
    print(render(*sys.argv[1:]))
