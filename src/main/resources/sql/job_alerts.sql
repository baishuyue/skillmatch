-- SkillMatch 岗位订阅提醒表(F-04 高级功能)
-- SchemaInitializer 幂等补建用:已建库(23 表)的老环境直接执行本脚本,
-- 不需要重建库表;新环境走 schema.sql 全量建表(24 表),两者 DDL 一致。
-- 手工初始化亦可执行。订阅条件空值表示「不限」;同一用户 + 同一条件
-- 组合幂等(应用层查重后指向已有订阅)。

CREATE TABLE IF NOT EXISTS job_alerts (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id           BIGINT UNSIGNED NOT NULL,
  category_id       BIGINT UNSIGNED NULL,
  city              VARCHAR(50) NULL,
  salary_min        INT NULL,
  salary_max        INT NULL,
  employment_type   ENUM('INTERNSHIP','FULL_TIME','BOTH') NULL,
  remote_preference ENUM('ANY','ONSITE','REMOTE','HYBRID') NOT NULL DEFAULT 'ANY',
  enabled           TINYINT NOT NULL DEFAULT 1,
  created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_job_alerts_user (user_id, enabled),
  CONSTRAINT fk_job_alerts_user
    FOREIGN KEY (user_id) REFERENCES users(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_job_alerts_category
    FOREIGN KEY (category_id) REFERENCES job_categories(id)
    ON DELETE SET NULL,
  CONSTRAINT chk_job_alerts_salary
    CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;