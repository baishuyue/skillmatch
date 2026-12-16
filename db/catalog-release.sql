-- MySQL 8.4. Install once into an explicitly selected, isolated Catalog schema
-- with its existing jobs table. No defaults grant access. Do not auto-run at startup.
-- This is a current-state read model, NOT the evidence/audit system of record.
CREATE TABLE catalog_source_rights_v1 (
  source_key       VARCHAR(50) NOT NULL PRIMARY KEY,
  grant_version    BINARY(16) NOT NULL,
  rights_ref       VARCHAR(160) NOT NULL,
  state            ENUM('PENDING','ACTIVE','REVOKED') NOT NULL DEFAULT 'PENDING',
  allow_public     TINYINT UNSIGNED NOT NULL DEFAULT 0,
  valid_from_utc   DATETIME(6) NOT NULL,
  rights_until_utc DATETIME(6) NOT NULL,
  revoked_at_utc   DATETIME(6) NULL,
  CHECK (allow_public IN (0,1)),
  CHECK (valid_from_utc < rights_until_utc),
  CHECK (grant_version <> X'00000000000000000000000000000000')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_job_releases_v1 (
  job_id           BIGINT UNSIGNED NOT NULL PRIMARY KEY,
  source_key       VARCHAR(50) NOT NULL,
  grant_version    BINARY(16) NOT NULL,
  content_sha256   BINARY(32) NOT NULL,
  review_ref       VARCHAR(160) NOT NULL,
  state            ENUM('PENDING','APPROVED','REVOKED') NOT NULL DEFAULT 'PENDING',
  verified_at_utc  DATETIME(6) NOT NULL,
  approved_at_utc  DATETIME(6) NULL,
  fresh_until_utc  DATETIME(6) NOT NULL,
  revoked_at_utc   DATETIME(6) NULL,
  KEY idx_catalog_source (source_key, grant_version, job_id),
  FOREIGN KEY (job_id) REFERENCES jobs(id) ON DELETE CASCADE,
  CHECK (verified_at_utc < fresh_until_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- Internal only. One definition for review and read-time comparison. The digest
-- covers the entire jobs row, including nulls, byte-sensitive text, publication
-- and provenance. It cannot be inferred from a second-resolution updated_at.
CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW catalog_versions_v1 AS
SELECT j.id, j.title, j.company_name, j.city, j.employment_type, j.work_mode,
       j.source COLLATE utf8mb4_0900_bin AS source_key, j.status,
       j.published_at - INTERVAL 8 HOUR AS published_at_utc,
       UNHEX(SHA2(CAST(JSON_ARRAY(
         'catalog-v1', j.id, j.title, j.category_id, j.company_name, j.city,
         j.salary_min, j.salary_max, j.education_requirement, j.graduation_year_min,
         j.graduation_year_max, j.description, j.responsibilities, j.employment_type,
         j.work_mode, j.status, j.source, j.published_at, j.created_at, j.updated_at
       ) AS CHAR CHARACTER SET utf8mb4), 256)) AS content_sha256
FROM jobs AS j;
