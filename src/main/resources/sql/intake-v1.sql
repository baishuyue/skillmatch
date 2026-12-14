-- Explicit migration for a dedicated staging schema, NOT desktop startup.
-- Timestamps are UTC. Grant the daily worker SELECT/INSERT/UPDATE on intake_run
-- and SELECT/INSERT on intake_job only. The worker cannot write to jobs.
CREATE TABLE IF NOT EXISTS intake_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_key VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    business_day DATE NOT NULL,
    fetched_at DATETIME(6) NOT NULL,
    employer VARCHAR(120) NOT NULL,
    approval_ref VARCHAR(80) CHARACTER SET ascii NOT NULL,
    approved_through DATE NOT NULL,
    status ENUM('RUNNING','READY','FAILED') NOT NULL,
    failure_code VARCHAR(48) CHARACTER SET ascii NULL,
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    received_count INT UNSIGNED NULL,
    accepted_count INT UNSIGNED NULL,
    rejected_counts JSON NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_source_day (source_key, business_day),
    KEY ix_latest (status, source_key, business_day),
    CONSTRAINT chk_intake_counts CHECK (accepted_count <= received_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS intake_job (
    run_id BIGINT NOT NULL,
    external_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title VARCHAR(120) NOT NULL,
    location VARCHAR(120) NOT NULL,
    source_url VARCHAR(384) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reported_at DATETIME(6) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (run_id, external_id),
    KEY ix_fingerprint (fingerprint),
    CONSTRAINT fk_intake_run FOREIGN KEY (run_id) REFERENCES intake_run(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Dedup is only a review aid. Keep every origin in intake_job, never merge into jobs.
CREATE OR REPLACE SQL SECURITY INVOKER VIEW intake_review_queue AS
SELECT run_id, source_key, business_day, fetched_at, employer, approval_ref,
       approved_through, payload_sha256, external_id, title, location,
       source_url, reported_at, fingerprint, duplicate_count
FROM (
    SELECT r.id AS run_id, r.source_key, r.business_day, r.fetched_at, r.employer,
           r.approval_ref, r.approved_through, r.payload_sha256, j.external_id,
           j.title, j.location, j.source_url, j.reported_at, j.fingerprint,
           COUNT(*) OVER (PARTITION BY j.fingerprint) AS duplicate_count,
           ROW_NUMBER() OVER (PARTITION BY j.fingerprint ORDER BY
                j.reported_at DESC, r.fetched_at DESC, r.source_key, j.external_id) AS display_rank
    FROM intake_run r JOIN intake_job j ON j.run_id = r.id
    WHERE r.source_key NOT LIKE 'SNAPSHOT:%' AND r.status = 'READY' AND r.approved_through >= UTC_DATE()
      AND r.fetched_at BETWEEN UTC_TIMESTAMP(6) - INTERVAL 36 HOUR AND UTC_TIMESTAMP(6)
      AND j.reported_at BETWEEN UTC_TIMESTAMP(6) - INTERVAL 90 DAY AND UTC_TIMESTAMP(6)
      AND NOT EXISTS (SELECT 1 FROM intake_run newer
                      WHERE newer.source_key = r.source_key AND newer.status = 'READY'
                        AND newer.business_day > r.business_day)
) ranked
WHERE display_rank = 1;
