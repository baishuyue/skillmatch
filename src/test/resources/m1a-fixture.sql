-- Test only. Empty disposable schema with the seven relevant business tables
-- and both catalog scripts already installed. Never run in the desktop DB.
-- Each matching permission is separate from permission to display.
CREATE TABLE m1a_rights (
    source_key VARCHAR(50) PRIMARY KEY, grant_version BINARY(16) NOT NULL,
    rights_ref VARCHAR(160) NOT NULL, state VARCHAR(16) NOT NULL,
    allow_match TINYINT UNSIGNED NOT NULL DEFAULT 0,
    valid_from_utc DATETIME(6) NOT NULL, rights_until_utc DATETIME(6) NOT NULL,
    revoked_at_utc DATETIME(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE m1a_reviews (
    job_id BIGINT UNSIGNED PRIMARY KEY,
    source_key VARCHAR(50) NOT NULL, grant_version BINARY(16) NOT NULL,
    public_review_ref VARCHAR(160) NOT NULL, public_approved_at_utc DATETIME(6) NOT NULL,
    content_sha256 BINARY(32) NOT NULL, requirements_sha256 BINARY(32) NOT NULL,
    review_ref VARCHAR(160) NOT NULL, state VARCHAR(16) NOT NULL,
    approved_at_utc DATETIME(6) NOT NULL, fresh_until_utc DATETIME(6) NOT NULL,
    revoked_at_utc DATETIME(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

INSERT INTO job_categories (id, name) VALUES (41, '开发');
INSERT INTO skills (id, name) VALUES (11, 'X'), (12, 'Y');
INSERT INTO majors (id, name, category) VALUES (21, '专业甲', '理工'), (22, '专业乙', '理工');
INSERT INTO jobs (id, title, category_id, company_name, city, salary_min, education_requirement,
                  graduation_year_max, description, employment_type, work_mode, status, source,
                  published_at, created_at, updated_at) VALUES
    (101, '合成岗位A', 41, '合成单位', '东莞', 3000, 'ANY', 2027, 'synthetic-A', 'INTERNSHIP', 'ONSITE',
     'PUBLISHED', 'fixture-m1a', '2026-01-01 08:00:00', '2026-01-01 08:00:00', '2026-01-01 08:00:00'),
    (102, '合成岗位B', 41, '合成单位', '东莞', 3000, 'ANY', 2027, 'synthetic-B', 'INTERNSHIP', 'ONSITE',
     'PUBLISHED', 'fixture-m1a', '2026-01-01 08:00:00', '2026-01-01 08:00:00', '2026-01-01 08:00:00'),
    (104, '合成岗位D', 41, '合成单位', '东莞', 3000, 'ANY', 2027, 'synthetic-D', 'INTERNSHIP', 'ONSITE',
     'PUBLISHED', 'fixture-m1a', '2026-01-01 08:00:00', '2026-01-01 08:00:00', '2026-01-01 08:00:00'),
    (105, '合成岗位E', 41, '合成单位', '东莞', 3000, 'ANY', 2027, 'synthetic-E', 'INTERNSHIP', 'ONSITE',
     'PUBLISHED', 'fixture-m1a', '2026-01-01 08:00:00', '2026-01-01 08:00:00', '2026-01-01 08:00:00');

INSERT INTO job_skills (job_id, skill_id, importance, min_level, weight) VALUES
    (101,12,'REQUIRED',2,1.0), (101,11,'REQUIRED',2,1.0),
    (102,11,'REQUIRED',2,1.0), (102,12,'REQUIRED',2,1.0), (104,11,'REQUIRED',2,1.0);
INSERT INTO job_majors (job_id, major_id, requirement_type) VALUES
    (101,22,'PREFERRED'), (101,21,'REQUIRED'), (102,21,'REQUIRED'), (102,22,'PREFERRED');

INSERT INTO catalog_source_rights_v1 VALUES
    ('fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'display-only', 'ACTIVE', 1, '2026-01-01', '2035-01-01', NULL);
INSERT INTO m1a_rights VALUES
    ('fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'matching-only', 'ACTIVE', 1, '2026-01-01', '2035-01-01', NULL);

-- Frozen test receipts: no SELECT from the system under test, no approval at read time.
INSERT INTO catalog_job_releases_v1 VALUES
    (101, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10',
     X'79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e',
     'public-A', 'APPROVED', '2026-01-02', '2026-01-03', '2035-01-01', NULL),
    (102, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10',
     X'127bd55e89adf821ee61bc9a90445cdb0025a3da72c54f7fea9098729f66ee77',
     'public-B', 'APPROVED', '2026-01-02', '2026-01-03', '2035-01-01', NULL),
    (104, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10',
     X'1e8bba0caf5d4a26ee982357af55bd2fbdca264264768d5f85fc4261076b0234',
     'public-D', 'APPROVED', '2026-01-02', '2026-01-03', '2035-01-01', NULL),
    (105, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10',
     X'5e3c38b9cf841ff6d8fcac52859765b36ebf70973cfa0e30eccfcc20670ca901',
     'public-E', 'APPROVED', '2026-01-02', '2026-01-03', '2035-01-01', NULL);

INSERT INTO m1a_reviews VALUES
    (101, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'public-A', '2026-01-03',
     X'79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e',
     X'b7852bd46a26e53a763010d2ffcd38cce97a56b962a6261dfa6805b69d6c2678',
     'match-A', 'APPROVED', '2026-01-04', '2035-01-01', NULL),
    (102, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'public-B', '2026-01-03',
     X'127bd55e89adf821ee61bc9a90445cdb0025a3da72c54f7fea9098729f66ee77',
     X'89c781e5043f07cd2d97ccd1a172d11ca277fc697a542b4b2d2e78113c3a6059',
     'match-B', 'APPROVED', '2026-01-04', '2035-01-01', NULL),
    (104, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'public-D', '2026-01-03',
     X'1e8bba0caf5d4a26ee982357af55bd2fbdca264264768d5f85fc4261076b0234',
     X'5f932f58220fd904f9bd652a89873d0f1703187eb015c1bee02d107e0c8d875a',
     'match-D', 'PENDING', '2026-01-04', '2035-01-01', NULL),
    (105, 'fixture-m1a', X'0102030405060708090A0B0C0D0E0F10', 'public-E', '2026-01-03',
     X'5e3c38b9cf841ff6d8fcac52859765b36ebf70973cfa0e30eccfcc20670ca901',
     X'06bafef2d7e811e3ccdc10b53491097f47e6d79ff58fa1048144dbee9aa7678b',
     'match-E', 'PENDING', '2026-01-04', '2035-01-01', NULL);
