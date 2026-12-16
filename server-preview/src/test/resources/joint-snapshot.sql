-- TEST ONLY. The verifier creates an empty, disposable m1d_case database
-- (utf8mb4_0900_bin), TLS-only principals and a separate observer view first.
-- No application table, migration, password, DROP or reset operation.
USE m1d_case;

CREATE TABLE m1d_batch (
  case_id INT PRIMARY KEY, auth_epoch BIGINT NOT NULL, expected_count INT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE m1d_registration (
  case_id INT PRIMARY KEY, issuer VARCHAR(100) NOT NULL, token_ref VARCHAR(80) NOT NULL,
  external_subject VARCHAR(80) NOT NULL, client_ref VARCHAR(80) NOT NULL,
  issued_utc DATETIME(6) NOT NULL, nbf_utc DATETIME(6) NOT NULL, expires_utc DATETIME(6) NOT NULL,
  session_ref VARCHAR(80) NOT NULL, owner_id BIGINT NOT NULL, tenant_id BIGINT NOT NULL,
  member_gen BIGINT NOT NULL, auth_gen BIGINT NOT NULL, profile_id BIGINT NOT NULL,
  consent_rev BIGINT NOT NULL, policy_rev BIGINT NOT NULL,
  flow_kind VARCHAR(40) NOT NULL, purpose_kind VARCHAR(40) NOT NULL,
  active_flag BOOLEAN NOT NULL CHECK (active_flag IN (0,1)),
  from_utc DATETIME(6) NOT NULL, until_utc DATETIME(6) NOT NULL,
  UNIQUE(issuer,token_ref)
) ENGINE=InnoDB;

CREATE TABLE m1d_current (
  case_id INT PRIMARY KEY, issuer VARCHAR(100) NOT NULL, external_subject VARCHAR(80) NOT NULL,
  owner_id BIGINT NOT NULL, tenant_id BIGINT NOT NULL, member_gen BIGINT NOT NULL,
  auth_gen BIGINT NOT NULL, profile_id BIGINT NOT NULL,
  consent_rev BIGINT NOT NULL, policy_rev BIGINT NOT NULL,
  role_kind VARCHAR(40) NOT NULL, enabled_flag BOOLEAN NOT NULL CHECK (enabled_flag IN (0,1)),
  member_flag BOOLEAN NOT NULL CHECK (member_flag IN (0,1)),
  consent_kind VARCHAR(40) NOT NULL, consent_ok BOOLEAN NOT NULL CHECK (consent_ok IN (0,1)),
  consent_from DATETIME(6) NOT NULL, consent_until DATETIME(6) NOT NULL,
  policy_kind VARCHAR(40) NOT NULL, policy_ok BOOLEAN NOT NULL CHECK (policy_ok IN (0,1)),
  policy_from DATETIME(6) NOT NULL, policy_until DATETIME(6) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE m1d_profile (
  case_id INT NOT NULL, profile_id BIGINT NOT NULL, owner_id BIGINT NOT NULL, tenant_id BIGINT NOT NULL,
  profile_rev BIGINT NOT NULL, readable_flag BOOLEAN NOT NULL CHECK (readable_flag IN (0,1)),
  PRIMARY KEY(case_id,profile_id)
) ENGINE=InnoDB;

CREATE TABLE m1d_rating (
  case_id INT NOT NULL, owner_id BIGINT NOT NULL, tenant_id BIGINT NOT NULL, profile_id BIGINT NOT NULL,
  profile_rev BIGINT NOT NULL, skill_id BIGINT NOT NULL, skill_level INT NOT NULL,
  PRIMARY KEY(case_id,profile_id,profile_rev,skill_id)
) ENGINE=InnoDB;

-- Independent authority fixture: literal approvals. The reader cannot read this
-- table; it must compare the observed grant with the preselected Java fixture.
CREATE TABLE m1d_approved (
  job_id BIGINT PRIMARY KEY, source_ref VARCHAR(80) NOT NULL, grant_ref VARCHAR(32) NOT NULL,
  content_hash VARCHAR(64) NOT NULL, release_ref VARCHAR(80) NOT NULL, released_utc DATETIME(6) NOT NULL,
  match_rights VARCHAR(80) NOT NULL, review_ref VARCHAR(80) NOT NULL, approved_utc DATETIME(6) NOT NULL,
  requirements_hash VARCHAR(64) NOT NULL
) ENGINE=InnoDB;
INSERT INTO m1d_approved VALUES
 (101,'fixture-m1a','0102030405060708090A0B0C0D0E0F10','79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e',
  'public-A','2026-01-03','matching-only','match-A','2026-01-04','b7852bd46a26e53a763010d2ffcd38cce97a56b962a6261dfa6805b69d6c2678'),
 (102,'fixture-m1a','0102030405060708090A0B0C0D0E0F10','127bd55e89adf821ee61bc9a90445cdb0025a3da72c54f7fea9098729f66ee77',
  'public-B','2026-01-03','matching-only','match-B','2026-01-04','89c781e5043f07cd2d97ccd1a172d11ca277fc697a542b4b2d2e78113c3a6059'),
 (104,'fixture-m1a','0102030405060708090A0B0C0D0E0F10','1e8bba0caf5d4a26ee982357af55bd2fbdca264264768d5f85fc4261076b0234',
  'public-D','2026-01-03','matching-only','match-D','2026-01-04','5f932f58220fd904f9bd652a89873d0f1703187eb015c1bee02d107e0c8d875a'),
 (105,'fixture-m1a','0102030405060708090A0B0C0D0E0F10','5e3c38b9cf841ff6d8fcac52859765b36ebf70973cfa0e30eccfcc20670ca901',
  'public-E','2026-01-03','matching-only','match-E','2026-01-04','06bafef2d7e811e3ccdc10b53491097f47e6d79ff58fa1048144dbee9aa7678b');

CREATE TABLE m1d_use (
  case_id INT NOT NULL, tenant_id BIGINT NOT NULL,
  job_id BIGINT NOT NULL, source_ref VARCHAR(80) NOT NULL, grant_ref VARCHAR(32) NOT NULL,
  content_hash VARCHAR(64) NOT NULL, release_ref VARCHAR(80) NOT NULL, released_utc DATETIME(6) NOT NULL,
  match_rights VARCHAR(80) NOT NULL, review_ref VARCHAR(80) NOT NULL, approved_utc DATETIME(6) NOT NULL,
  requirements_hash VARCHAR(64) NOT NULL,
  source_from DATETIME(6) NOT NULL, source_until DATETIME(6) NOT NULL, release_until DATETIME(6) NOT NULL,
  match_from DATETIME(6) NOT NULL, match_until DATETIME(6) NOT NULL, review_until DATETIME(6) NOT NULL,
  aggregate_kind VARCHAR(40) NOT NULL, aggregate_ok BOOLEAN NOT NULL CHECK (aggregate_ok IN (0,1)),
  aggregate_rev BIGINT NOT NULL, aggregate_from DATETIME(6) NOT NULL, aggregate_until DATETIME(6) NOT NULL,
  display_kind VARCHAR(40) NOT NULL, display_ok BOOLEAN NOT NULL CHECK (display_ok IN (0,1)),
  display_rev BIGINT NOT NULL, display_from DATETIME(6) NOT NULL, display_until DATETIME(6) NOT NULL,
  PRIMARY KEY(case_id,job_id)
) ENGINE=InnoDB;

-- Every fixture column in these six tables participates in a predicate or projection.
GRANT SELECT(case_id,auth_epoch,expected_count) ON m1d_case.m1d_batch TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(case_id,issuer,token_ref,external_subject,client_ref,issued_utc,
  nbf_utc,expires_utc,session_ref,owner_id,tenant_id,member_gen,
  auth_gen,profile_id,consent_rev,policy_rev,flow_kind,purpose_kind,
  active_flag,from_utc,until_utc) ON m1d_case.m1d_registration TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(case_id,issuer,external_subject,owner_id,tenant_id,member_gen,
  auth_gen,profile_id,consent_rev,policy_rev,role_kind,enabled_flag,
  member_flag,consent_kind,consent_ok,consent_from,consent_until,policy_kind,
  policy_ok,policy_from,policy_until) ON m1d_case.m1d_current TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(case_id,profile_id,owner_id,tenant_id,profile_rev,readable_flag) ON m1d_case.m1d_profile TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(case_id,owner_id,tenant_id,profile_id,profile_rev,skill_id,
  skill_level) ON m1d_case.m1d_rating TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(case_id,tenant_id,job_id,source_ref,grant_ref,content_hash,
  release_ref,released_utc,match_rights,review_ref,approved_utc,requirements_hash,
  source_from,source_until,release_until,match_from,match_until,review_until,
  aggregate_kind,aggregate_ok,aggregate_rev,aggregate_from,aggregate_until,display_kind,
  display_ok,display_rev,display_from,display_until) ON m1d_case.m1d_use TO 'm1d_reader'@'127.0.0.1';
GRANT SELECT(job_id,source_ref,grant_ref,content_hash,release_ref,released_utc,
  match_rights,review_ref,approved_utc,requirements_hash) ON m1d_case.m1d_approved TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT, SELECT(case_id,auth_epoch), UPDATE(auth_epoch) ON m1d_case.m1d_batch TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT ON m1d_case.m1d_registration TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT, SELECT(case_id), UPDATE(consent_ok,consent_rev) ON m1d_case.m1d_current TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT, SELECT(case_id,profile_id), UPDATE(profile_rev) ON m1d_case.m1d_profile TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT, SELECT(case_id,profile_id,skill_id), UPDATE(skill_level,profile_rev) ON m1d_case.m1d_rating TO 'm1d_writer'@'127.0.0.1';
GRANT INSERT, SELECT(case_id,job_id), UPDATE(aggregate_ok) ON m1d_case.m1d_use TO 'm1d_writer'@'127.0.0.1';
