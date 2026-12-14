-- Apply once to an empty, isolated skillmatch_snapshot schema AFTER intake-v1.sql.
-- No grants on the job catalog. Do not apply intake-review-v1.sql or seed data here.
CREATE TABLE IF NOT EXISTS snapshot_rights (
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    manifest_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id VARCHAR(18) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    approval_ref VARCHAR(80) CHARACTER SET ascii NOT NULL,
    approved_through DATE NOT NULL,
    source_observed_at DATETIME(6) NOT NULL,
    source_zone VARCHAR(64) CHARACTER SET ascii NOT NULL,
    source_dataset VARCHAR(384) CHARACTER SET ascii NOT NULL,
    license_url VARCHAR(384) CHARACTER SET ascii NOT NULL,
    license_id VARCHAR(64) CHARACTER SET ascii NOT NULL,
    attribution VARCHAR(512) NOT NULL,
    scope ENUM('PRIVATE_RESEARCH_ONLY') NOT NULL,
    received_count INT UNSIGNED NOT NULL,
    CHECK (received_count BETWEEN 1 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS snapshot_dates (
    run_id BIGINT NOT NULL,
    external_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_report_date DATE NOT NULL,
    source_close_date DATE NULL,
    close_day_start_utc DATETIME(6) NULL,
    PRIMARY KEY (run_id, external_id),
    UNIQUE KEY uq_snapshot_id (payload_sha256,external_id),
    FOREIGN KEY (run_id,external_id) REFERENCES intake_job(run_id,external_id),
    FOREIGN KEY (payload_sha256) REFERENCES snapshot_rights(payload_sha256),
    CHECK ((source_close_date IS NULL) = (close_day_start_utc IS NULL)),
    CHECK (source_close_date IS NULL OR source_close_date >= source_report_date)
) ENGINE=InnoDB;

-- Reviewer-managed exclusion, not editable by the loader or research consumer.
CREATE TABLE IF NOT EXISTS snapshot_hold (
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    external_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reason ENUM('LOCATION_CONFLICT','WITHDRAWN','INCOMPLETE','OTHER') NOT NULL,
    PRIMARY KEY (payload_sha256, external_id),
    FOREIGN KEY (payload_sha256,external_id) REFERENCES snapshot_dates(payload_sha256,external_id)
) ENGINE=InnoDB;

-- Never implies that a source still accepts applications; a missing or elapsed
-- deadline is visible as a warning to a researcher, not a publishable vacancy.
CREATE OR REPLACE SQL SECURITY DEFINER VIEW snapshot_research AS
SELECT a.source_id, a.source_dataset, a.license_id, a.license_url, a.attribution,
       a.source_observed_at, a.source_zone, a.scope, a.approval_ref, a.approved_through,
       a.payload_sha256, a.manifest_sha256, d.source_report_date, d.source_close_date,
       j.external_id, r.employer, j.title, j.location, j.source_url, j.fingerprint,
       CASE WHEN d.source_close_date IS NULL THEN 'DEADLINE_UNKNOWN'
            WHEN d.close_day_start_utc <= UTC_TIMESTAMP(6) THEN 'DEADLINE_DAY_OR_PAST'
            WHEN a.source_observed_at < UTC_TIMESTAMP(6) - INTERVAL 36 HOUR THEN 'SNAPSHOT_OLD'
            ELSE 'STILL_UNVERIFIED' END AS timing
FROM snapshot_rights a JOIN snapshot_dates d USING (payload_sha256)
JOIN intake_job j ON j.run_id=d.run_id AND j.external_id=d.external_id
JOIN intake_run r ON r.id=j.run_id
WHERE r.status='READY' AND r.payload_sha256 = a.payload_sha256
  AND r.approved_through >= UTC_DATE() AND a.approved_through >= UTC_DATE()
  AND a.scope='PRIVATE_RESEARCH_ONLY' AND r.source_key LIKE 'SNAPSHOT:%'
  AND NOT EXISTS (SELECT 1 FROM snapshot_hold h
                  WHERE h.payload_sha256=a.payload_sha256 AND h.external_id=d.external_id);
