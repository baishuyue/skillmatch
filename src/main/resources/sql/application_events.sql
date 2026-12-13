-- 个人求职记录。与收藏、校内求职意向隔离；未自动生成任何“投递”事件。
CREATE TABLE IF NOT EXISTS application_events (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id    BIGINT UNSIGNED NOT NULL,
  job_id        BIGINT UNSIGNED NOT NULL,
  stage         ENUM('PREPARING','APPLIED','INTERVIEW','OFFER','ACCEPTED','ENDED') NOT NULL,
  follow_up_on  DATE NULL,
  note          VARCHAR(240) NULL,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_application_events_owner_job (student_id, job_id, id),
  CONSTRAINT fk_application_events_student FOREIGN KEY (student_id)
    REFERENCES students(id) ON DELETE CASCADE,
  CONSTRAINT fk_application_events_job FOREIGN KEY (job_id)
    REFERENCES jobs(id) ON DELETE RESTRICT,
  CONSTRAINT chk_application_events_follow_up CHECK (
    stage NOT IN ('ACCEPTED','ENDED') OR follow_up_on IS NULL
  )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
