-- Install manually in the dedicated skillmatch_sources database only.
-- A link is not a job, a verified employer, a license, or permission to publish.
CREATE TABLE IF NOT EXISTS source_observation (
  link_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  checked_utc DATETIME(6) NOT NULL,
  evidence_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  source_url VARCHAR(768) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  publisher VARCHAR(100) NOT NULL,
  reference_label VARCHAR(120) NOT NULL,
  reference_kind ENUM('POSITION','CAMPAIGN','CHANNEL') NOT NULL,
  sector ENUM('INTERNET','ROBOTICS','MANUFACTURING','MULTI') NOT NULL,
  observed_status ENUM('OPEN','UNKNOWN','CLOSED','RESTRICTED') NOT NULL,
  location_hint VARCHAR(100) NULL,
  deadline_cn DATE NULL,
  check_note VARCHAR(120) NULL,
  PRIMARY KEY (link_sha256,checked_utc),
  CONSTRAINT chk_link_open CHECK (observed_status <> 'OPEN' OR
    (reference_kind <> 'CHANNEL' AND deadline_cn IS NOT NULL AND check_note IS NOT NULL
     AND deadline_cn > DATE(checked_utc + INTERVAL 8 HOUR)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Superseding observations can close a source. Never fall back to an old open row.
CREATE OR REPLACE SQL SECURITY DEFINER VIEW source_index AS
SELECT 'REFERENCE_ONLY' AS scope, source_url, publisher, reference_label, reference_kind,
       sector, location_hint, checked_utc, observed_status, deadline_cn, check_note,
       CASE WHEN observed_status IN ('CLOSED','RESTRICTED') THEN observed_status
            WHEN checked_utc > UTC_TIMESTAMP(6) THEN 'RECHECK'
            WHEN deadline_cn <= DATE(UTC_TIMESTAMP(6) + INTERVAL 8 HOUR) THEN 'DUE_OR_PAST'
            WHEN checked_utc < UTC_TIMESTAMP(6) - INTERVAL 72 HOUR THEN 'RECHECK'
            WHEN observed_status='OPEN' THEN 'WINDOW_LISTED'
            ELSE 'UNKNOWN' END AS timing
FROM source_observation o WHERE NOT EXISTS (
  SELECT 1 FROM source_observation n
  WHERE n.link_sha256=o.link_sha256 AND n.checked_utc>o.checked_utc
);
