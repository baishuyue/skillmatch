-- Synthetic-only companion, once after catalog-load.sql and db/catalog-release.sql.
-- A fixed schema name prevents accidental writes in the caller's default database.
USE skillmatch_test_catalog_load;
SET @t = UTC_TIMESTAMP(6);
SET @grant_id = UUID_TO_BIN(UUID());
INSERT INTO catalog_source_rights_v1
  (source_key, grant_version, rights_ref, state, allow_public, valid_from_utc, rights_until_utc)
VALUES ('fixture-load', @grant_id, 'synthetic-load-only', 'ACTIVE', 1,
        @t - INTERVAL 2 HOUR, @t + INTERVAL 2 DAY);
INSERT INTO catalog_job_releases_v1
  (job_id, source_key, grant_version, content_sha256, review_ref, state,
   verified_at_utc, approved_at_utc, fresh_until_utc)
SELECT id, source_key, @grant_id, content_sha256, 'synthetic-load-only', 'APPROVED',
       @t, @t, @t + INTERVAL 1 DAY
FROM catalog_versions_v1
WHERE status='PUBLISHED' AND source_key='fixture-load'
  AND title=CONCAT('fixture-',id) AND city='test-only' AND company_name='SkillMatch test';
ANALYZE TABLE catalog_job_releases_v1;
SELECT COUNT(*) synthetic_releases FROM catalog_job_releases_v1;
