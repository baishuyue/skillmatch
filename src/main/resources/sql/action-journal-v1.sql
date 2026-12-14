-- Optional, manual, additive migration on an existing SkillMatch MySQL 8.4 database.
-- No USE, account/seed changes, startup DDL or background collection.
CREATE TABLE IF NOT EXISTS action_journal (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  run_id         BIGINT UNSIGNED NOT NULL,
  job_id         BIGINT UNSIGNED NOT NULL,
  student_id     BIGINT UNSIGNED NOT NULL,
  action_kind    ENUM('PRACTICE','PORTFOLIO') NOT NULL,
  skill_id       BIGINT UNSIGNED NOT NULL,
  started_utc    DATETIME(6) NOT NULL,
  has_work       BOOLEAN NOT NULL DEFAULT FALSE,
  has_steps      BOOLEAN NOT NULL DEFAULT FALSE,
  has_check      BOOLEAN NOT NULL DEFAULT FALSE,
  ready_utc      DATETIME(6) NULL,
  revision       BIGINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_journal_result (run_id, job_id),
  KEY idx_journal_owner (student_id, id),
  CONSTRAINT fk_journal_result FOREIGN KEY (run_id, job_id)
    REFERENCES match_results(run_id, job_id) ON DELETE CASCADE,
  CONSTRAINT fk_journal_owner FOREIGN KEY (student_id)
    REFERENCES students(id) ON DELETE RESTRICT,
  CONSTRAINT chk_journal_values CHECK (has_work IN (0,1) AND has_steps IN (0,1) AND has_check IN (0,1)
    AND skill_id > 0 AND action_kind IN ('PRACTICE', 'PORTFOLIO')),
  CONSTRAINT chk_journal_ready CHECK (
    (ready_utc IS NOT NULL) = (has_work AND has_steps AND has_check)
    AND (ready_utc IS NULL OR ready_utc >= started_utc))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
