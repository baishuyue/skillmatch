-- SkillMatch 简历诊断表(P8-D 高级功能,设计稿 §2.11)
-- SchemaInitializer 幂等补建用:已建库(22 表)的老环境直接执行本脚本,
-- 不需要重建库表;新环境走 schema.sql 全量建表(23 表),两者 DDL 一致。
-- 手工初始化亦可执行。默认不保存原文,只存 resume_hash + 脱敏文本。

CREATE TABLE IF NOT EXISTS resume_analyses (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id             BIGINT UNSIGNED NOT NULL,
  student_id          BIGINT UNSIGNED NULL,
  job_id              BIGINT UNSIGNED NULL,
  resume_hash         VARCHAR(64) NOT NULL,
  resume_text_redacted TEXT NULL,
  score               DECIMAL(5,1) NOT NULL,
  missing_keywords    JSON NULL,
  suggestions         JSON NULL,
  created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_resume_user (user_id, created_at),
  KEY idx_resume_job (job_id),
  CONSTRAINT fk_resume_user
    FOREIGN KEY (user_id) REFERENCES users(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_resume_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE SET NULL,
  CONSTRAINT fk_resume_job
    FOREIGN KEY (job_id) REFERENCES jobs(id)
    ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;