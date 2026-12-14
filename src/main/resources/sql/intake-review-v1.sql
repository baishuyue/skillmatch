-- Manual MySQL 8.4 migration, isolated skillmatch_test* / skillmatch_intake* only.
-- Run once as the dedicated schema owner AFTER intake-v1.sql. See docs/intake-review.md.
-- Never grant a reviewer access to base tables, views or helper routines.
CREATE TABLE intake_operator (
    principal VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    admin_id BIGINT UNSIGNED NOT NULL UNIQUE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    FOREIGN KEY (admin_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE intake_draft_receipt (
    job_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    run_id BIGINT NOT NULL,
    external_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_key VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_url VARCHAR(384) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reported_at DATETIME(6) NOT NULL,
    fetched_at DATETIME(6) NOT NULL,
    approved_through DATE NOT NULL,
    approval_ref VARCHAR(80) CHARACTER SET ascii NOT NULL,
    payload_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    review_token CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    decision_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    evidence_ref VARCHAR(80) CHARACTER SET ascii NOT NULL,
    principal VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    admin_id BIGINT UNSIGNED NOT NULL,
    reviewed_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_intake_original (source_key, external_id),
    FOREIGN KEY (job_id) REFERENCES jobs(id),
    FOREIGN KEY (run_id, external_id) REFERENCES intake_job(run_id, external_id),
    FOREIGN KEY (admin_id) REFERENCES users(id)
) ENGINE=InnoDB;

-- The challenge covers the exact row as reviewed, not just the provider's mutable ID.
CREATE SQL SECURITY INVOKER VIEW intake_review_candidates AS
SELECT q.*, SHA2(JSON_ARRAY(q.run_id, q.external_id, q.source_key, q.source_url,
       q.reported_at, q.fetched_at, q.employer, q.title, q.location, q.fingerprint,
       q.approval_ref, q.approved_through, q.payload_sha256), 256) AS review_token
FROM intake_review_queue q
JOIN intake_run r ON r.id = q.run_id
WHERE q.business_day = DATE(q.fetched_at) AND q.reported_at <= q.fetched_at
  AND r.received_count >= r.accepted_count AND r.accepted_count > 0
  AND r.accepted_count = (SELECT COUNT(*) FROM intake_job i WHERE i.run_id = r.id)
  AND r.failure_code IS NULL AND CHAR_LENGTH(TRIM(q.approval_ref)) > 0
  AND q.payload_sha256 REGEXP '^[0-9a-f]{64}$' AND q.fingerprint REGEXP '^[0-9a-f]{64}$'
  AND CHAR_LENGTH(TRIM(q.title)) BETWEEN 2 AND 50
  AND CHAR_LENGTH(TRIM(q.employer)) BETWEEN 2 AND 50
  AND CHAR_LENGTH(TRIM(q.location)) BETWEEN 2 AND 20
  AND ((q.source_key REGEXP '^GREENHOUSE:[a-z0-9][a-z0-9_-]{0,63}$'
        AND q.external_id REGEXP '^[1-9][0-9]{0,18}$'
        AND LOWER(q.source_url) IN (
           CONCAT('https://boards.greenhouse.io/', SUBSTRING_INDEX(q.source_key, ':', -1), '/jobs/', q.external_id),
           CONCAT('https://job-boards.greenhouse.io/', SUBSTRING_INDEX(q.source_key, ':', -1), '/jobs/', q.external_id)))
    OR (q.source_key REGEXP '^ASHBY:[a-z0-9][a-z0-9_-]{0,63}$'
        AND q.external_id REGEXP '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'
        AND LOWER(q.source_url) = CONCAT('https://jobs.ashbyhq.com/',
                   SUBSTRING_INDEX(q.source_key, ':', -1), '/', q.external_id)));

DELIMITER $$
-- The pilot does not implement approval for distribution. Even a separate legacy
-- admin "publish" or record edit must not turn an imported draft into a live job.
CREATE TRIGGER intake_hold_draft BEFORE UPDATE ON jobs FOR EACH ROW
BEGIN
    IF EXISTS (SELECT 1 FROM intake_draft_receipt WHERE job_id = OLD.id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_DRAFT_SEALED';
    END IF;
END$$
CREATE TRIGGER intake_receipt_unchanged BEFORE UPDATE ON intake_draft_receipt FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_RECEIPT_IMMUTABLE'$$
CREATE TRIGGER intake_receipt_retained BEFORE DELETE ON intake_draft_receipt FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_RECEIPT_IMMUTABLE'$$

-- USER() identifies the connected local principal; CURRENT_USER() would be the definer.
-- No anonymous, shared or proxied accounts. Caller holds EXECUTE only on the two public routines.
CREATE PROCEDURE intake_require_operator(OUT operator_id BIGINT UNSIGNED)
SQL SECURITY DEFINER
BEGIN
    SET operator_id = NULL;
    IF DATABASE() NOT REGEXP '^skillmatch_(test|intake)[a-z0-9_]{0,32}$'
       OR NOT REGEXP_LIKE(USER(), '^sm_review_[a-z0-9_]{1,22}@(localhost|127[.]0[.]0[.]1)$', 'c')
       OR @@session.foreign_key_checks <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_REVIEW_DENIED';
    END IF;
    SELECT o.admin_id INTO operator_id
      FROM intake_operator o JOIN users u ON u.id = o.admin_id
      WHERE o.principal = SUBSTRING_INDEX(USER(), '@', 1) AND o.enabled = TRUE
        AND u.role = 'ADMIN' AND u.status = 'ACTIVE' FOR SHARE;
    IF operator_id IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_REVIEW_DENIED';
    END IF;
END$$

CREATE PROCEDURE intake_review_list(IN row_offset INT, IN page_size INT)
SQL SECURITY DEFINER
BEGIN
    DECLARE actor BIGINT UNSIGNED;
    IF row_offset IS NULL OR row_offset < 0 OR page_size IS NULL OR page_size NOT BETWEEN 1 AND 100 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_PAGE_INVALID';
    END IF;
    SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
    START TRANSACTION;
    BEGIN
        DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
        CALL intake_require_operator(actor);
        SELECT c.*, d.job_id AS sealed_job_id FROM intake_review_candidates c
            LEFT JOIN intake_draft_receipt d ON d.fingerprint = c.fingerprint
                OR (d.source_key = c.source_key AND d.external_id = c.external_id)
            ORDER BY c.run_id DESC, c.external_id LIMIT page_size OFFSET row_offset;
        SELECT id, name FROM job_categories ORDER BY id;
        SELECT id, name FROM skills WHERE status = 'ACTIVE' ORDER BY id;
        COMMIT;
    END;
END$$

CREATE PROCEDURE intake_stage_draft(
    IN p_run BIGINT, IN p_external VARCHAR(80) CHARACTER SET ascii,
    IN p_token VARCHAR(80) CHARACTER SET ascii, IN p_category BIGINT UNSIGNED,
    IN p_education VARCHAR(20), IN p_type VARCHAR(20), IN p_mode VARCHAR(20),
    IN p_skill BIGINT UNSIGNED, IN p_level INT, IN p_summary TEXT,
    IN p_evidence VARCHAR(80) CHARACTER SET ascii, IN p_confirm VARCHAR(24)
)
SQL SECURITY DEFINER
BEGIN
    DECLARE actor, draft BIGINT UNSIGNED;
    DECLARE locked_id BIGINT;
    DECLARE source_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin;
    DECLARE decision, prior CHAR(64) CHARACTER SET ascii COLLATE ascii_bin;
    DECLARE reviewer VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin;
    -- SET TRANSACTION fails inside an existing transaction rather than silently committing it.
    SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
    START TRANSACTION;
    BEGIN
        DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
        CALL intake_require_operator(actor);
        SET reviewer = SUBSTRING_INDEX(USER(), '@', 1);
        IF NOT (CAST(p_confirm AS BINARY) <=> CAST('REVIEWED_DRAFT_ONLY' AS BINARY))
           OR p_evidence IS NULL OR NOT REGEXP_LIKE(p_evidence, '^EV-[A-Za-z0-9._:-]{3,76}$', 'c')
           OR p_summary IS NULL OR CHAR_LENGTH(TRIM(p_summary)) NOT BETWEEN 20 AND 2000
           OR p_summary REGEXP '[[:cntrl:]<>@]|https?://|www[.]|[0-9]{7}'
           OR p_education IS NULL OR CAST(p_education AS BINARY) NOT IN ('COLLEGE','BACHELOR','MASTER','DOCTOR','ANY')
           OR p_type IS NULL OR CAST(p_type AS BINARY) NOT IN ('INTERNSHIP','FULL_TIME','BOTH')
           OR p_mode IS NULL OR CAST(p_mode AS BINARY) NOT IN ('ONSITE','REMOTE','HYBRID')
           OR p_level IS NULL OR p_level NOT BETWEEN 1 AND 5 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_REVIEW_INCOMPLETE';
        END IF;
        -- Serialize competing reviews; the upper next-key lock prevents fresher
        -- snapshots of this source from becoming visible between check and insert.
        SELECT source_key INTO source_id FROM intake_run WHERE id = p_run FOR UPDATE;
        SELECT id INTO locked_id FROM intake_run FORCE INDEX (uq_source_day)
            WHERE source_key = source_id ORDER BY business_day DESC LIMIT 1 FOR UPDATE;
        IF source_id IS NULL OR NOT EXISTS (
                SELECT 1 FROM intake_review_candidates c WHERE c.run_id = p_run
                AND c.external_id = p_external AND c.review_token = CAST(p_token AS BINARY)) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_SNAPSHOT_NOT_ELIGIBLE';
        END IF;
        SET decision = SHA2(JSON_ARRAY(p_run,p_external,p_token,p_category,p_education,p_type,
                                      p_mode,p_skill,p_level,TRIM(p_summary),p_evidence,actor,reviewer),256);
        SELECT job_id, decision_sha256 INTO draft, prior FROM intake_draft_receipt
            WHERE source_key = source_id AND external_id = p_external;
        IF draft IS NOT NULL THEN
            IF prior <> decision THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_ALREADY_REVIEWED';
            END IF;
        ELSE
            IF NOT EXISTS (SELECT 1 FROM job_categories WHERE id = p_category FOR SHARE)
               OR NOT EXISTS (SELECT 1 FROM skills WHERE id = p_skill AND status='ACTIVE' FOR SHARE) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_DICTIONARY_INVALID';
            END IF;
            INSERT INTO jobs (title, company_name, city, category_id, education_requirement,
                              employment_type, work_mode, description, status, source, created_at, updated_at)
            SELECT title, employer, location, p_category, p_education, p_type, p_mode,
                   TRIM(p_summary), 'DRAFT', CONCAT('INTAKE:',p_run),
                   UTC_TIMESTAMP() + INTERVAL 8 HOUR, UTC_TIMESTAMP() + INTERVAL 8 HOUR
            FROM intake_review_candidates WHERE run_id = p_run AND external_id = p_external
                AND review_token = CAST(p_token AS BINARY);
            IF ROW_COUNT() <> 1 THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_SNAPSHOT_NOT_ELIGIBLE';
            END IF;
            SET draft = LAST_INSERT_ID();
            INSERT INTO job_skills (job_id,skill_id,importance,min_level,weight)
                VALUES (draft,p_skill,'REQUIRED',p_level,1.0);
            INSERT INTO intake_draft_receipt
                (job_id,run_id,external_id,source_key,source_url,reported_at,fetched_at,approved_through,
                 approval_ref,payload_sha256,fingerprint,review_token,decision_sha256,evidence_ref,
                 principal,admin_id,reviewed_at)
            SELECT draft,run_id,external_id,source_key,source_url,reported_at,fetched_at,approved_through,
                   approval_ref,payload_sha256,fingerprint,review_token,decision,p_evidence,
                   reviewer,actor,UTC_TIMESTAMP(6)
            FROM intake_review_candidates WHERE run_id = p_run AND external_id = p_external
                AND review_token = CAST(p_token AS BINARY);
            IF ROW_COUNT() <> 1 THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'INTAKE_SNAPSHOT_NOT_ELIGIBLE';
            END IF;
            INSERT INTO audit_logs(user_id, action, entity_type, entity_id, detail, created_at)
                VALUES (actor,'INTAKE_DRAFT','job',draft,
                        JSON_OBJECT('run',p_run,'reviewToken',p_token,'evidence',p_evidence),
                        UTC_TIMESTAMP() + INTERVAL 8 HOUR);
        END IF;
        COMMIT;
        SELECT draft AS sealed_job_id, 'DRAFT' AS status, prior IS NOT NULL AS replayed;
    END;
END$$
DELIMITER ;
