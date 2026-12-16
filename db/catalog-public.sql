-- Run as the dedicated, least-privileged view owner. Lock that account and
-- revoke CREATE VIEW before granting the service SELECT on this view only.
-- UTC_TIMESTAMP(6) is stable within one statement. jobs.published_at alone
-- uses the existing business wall clock (UTC+08), converted in catalog_versions_v1.
-- Drive keyset reads from the release PK. Starting with a source or exposing
-- j.id here can hash/sort every match before LIMIT on sparse synthetic data.
CREATE ALGORITHM=MERGE SQL SECURITY DEFINER VIEW catalog_public_jobs_v1 AS
SELECT r.job_id AS id, j.title, j.company_name, j.city, j.employment_type, j.work_mode
FROM catalog_job_releases_v1 AS r
STRAIGHT_JOIN catalog_source_rights_v1 AS s
  ON s.source_key = r.source_key AND s.grant_version = r.grant_version
STRAIGHT_JOIN catalog_versions_v1 AS j
  ON j.id = r.job_id AND j.source_key = r.source_key AND j.content_sha256 = r.content_sha256
WHERE j.status = 'PUBLISHED'
  AND j.published_at_utc IS NOT NULL
  AND REGEXP_LIKE(s.source_key, '^[a-z]', 'c')
  AND NOT REGEXP_LIKE(s.source_key, '[^a-z0-9_.-]', 'c')
  AND s.source_key NOT IN ('seed', 'unknown', 'demo', 'sample', 'test', 'null', 'none')
  AND s.state = 'ACTIVE' AND s.allow_public = 1
  AND REGEXP_LIKE(s.rights_ref, '[^[:space:]]')
  AND s.revoked_at_utc IS NULL
  AND s.valid_from_utc <= r.verified_at_utc
  AND r.state = 'APPROVED' AND r.revoked_at_utc IS NULL
  AND REGEXP_LIKE(r.review_ref, '[^[:space:]]')
  AND j.published_at_utc <= r.verified_at_utc
  AND r.verified_at_utc <= r.approved_at_utc
  AND r.approved_at_utc <= UTC_TIMESTAMP(6)
  AND UTC_TIMESTAMP(6) < s.rights_until_utc
  AND UTC_TIMESTAMP(6) < r.fresh_until_utc;
