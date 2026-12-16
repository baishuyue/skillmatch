-- SkillMatch 建表脚本(应用 SchemaInitializer 共用;手工初始化亦可用)
-- 实例与 skillmatch 库由 scripts/setup-db.sh 与应用创建,本脚本只建表
-- 由 scripts/sync-sql.sh 从 db/schema.sql 派生,请勿手改

-- ============================================================
-- SkillMatch schema v1.0
-- MySQL 8.4 / utf8mb4 / InnoDB
-- 依据《SkillMatch 技术方案》8.3 与附录 B(设计稿已定稿,直接实施)
-- 警告:文件开头的 DROP TABLE 仅用于本地重复初始化,会清空已有数据
-- ============================================================



-- 仅用于本地重复初始化;正式环境应使用迁移工具
DROP TABLE IF EXISTS resume_analyses;
DROP TABLE IF EXISTS job_alerts;
DROP TABLE IF EXISTS application_events;
DROP TABLE IF EXISTS llm_logs;
DROP TABLE IF EXISTS audit_logs;
DROP TABLE IF EXISTS learning_path_items;
DROP TABLE IF EXISTS learning_paths;
DROP TABLE IF EXISTS learning_resources;
DROP TABLE IF EXISTS job_interests;
DROP TABLE IF EXISTS action_journal;
DROP TABLE IF EXISTS match_results;
DROP TABLE IF EXISTS recommendation_policy;
DROP TABLE IF EXISTS recommendation_runs;
DROP TABLE IF EXISTS job_majors;
DROP TABLE IF EXISTS job_skills;
DROP TABLE IF EXISTS jobs;
DROP TABLE IF EXISTS career_preferences;
DROP TABLE IF EXISTS job_categories;
DROP TABLE IF EXISTS student_certificates;
DROP TABLE IF EXISTS student_experiences;
DROP TABLE IF EXISTS student_projects;
DROP TABLE IF EXISTS student_skills;
DROP TABLE IF EXISTS skill_aliases;
DROP TABLE IF EXISTS skill_relations;
DROP TABLE IF EXISTS skills;
DROP TABLE IF EXISTS skill_categories;
DROP TABLE IF EXISTS students;
DROP TABLE IF EXISTS majors;
DROP TABLE IF EXISTS users;

-- ------------------------------------------------------------
-- 基础字典
-- ------------------------------------------------------------

CREATE TABLE majors (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name        VARCHAR(100) NOT NULL,
  category    VARCHAR(100) NOT NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_majors_name (name),
  KEY idx_majors_category (category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE skill_categories (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name        VARCHAR(50) NOT NULL,
  sort_order  INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_skill_categories_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE skills (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name         VARCHAR(50) NOT NULL,
  category_id  BIGINT UNSIGNED NULL,
  description  VARCHAR(255) NULL,
  status       ENUM('ACTIVE','DISABLED') NOT NULL DEFAULT 'ACTIVE',
  PRIMARY KEY (id),
  UNIQUE KEY uk_skills_name (name),
  KEY idx_skills_category (category_id),
  CONSTRAINT fk_skills_category
    FOREIGN KEY (category_id) REFERENCES skill_categories(id)
    ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- v3.0 技能图谱两表(建表口径与 /sql/graph_tables.sql 增量脚本一致;
-- 老库升级走 SchemaInitializer 触发 graph_tables.sql,新库在此全量建好)
CREATE TABLE skill_aliases (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  skill_id    BIGINT UNSIGNED NOT NULL,
  alias        VARCHAR(100) NOT NULL,
  source      VARCHAR(20) NOT NULL DEFAULT 'SEED',
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_skill_alias (alias),
  KEY idx_skill_alias_skill (skill_id),
  CONSTRAINT fk_alias_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE skill_relations (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  from_skill_id   BIGINT UNSIGNED NOT NULL,
  to_skill_id     BIGINT UNSIGNED NOT NULL,
  relation_type   ENUM('PREREQUISITE','RELATED','CO_OCCURS') NOT NULL,
  weight          DECIMAL(3,2) NOT NULL DEFAULT 1.00,
  source          VARCHAR(20) NOT NULL DEFAULT 'SEED',
  created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_relation (from_skill_id, to_skill_id, relation_type),
  KEY idx_relation_to (to_skill_id, relation_type),
  CONSTRAINT chk_rel_weight CHECK (weight BETWEEN 0 AND 1),
  CONSTRAINT chk_rel_no_self CHECK (from_skill_id <> to_skill_id),
  CONSTRAINT fk_rel_from
    FOREIGN KEY (from_skill_id) REFERENCES skills(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_rel_to
    FOREIGN KEY (to_skill_id) REFERENCES skills(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------
-- 用户与学生
-- ------------------------------------------------------------

CREATE TABLE users (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  username      VARCHAR(50) NOT NULL,
  password_hash VARCHAR(255) NOT NULL,
  role          ENUM('STUDENT','ADVISOR','ADMIN') NOT NULL,
  real_name     VARCHAR(50) NOT NULL,
  phone         VARCHAR(20) NULL,
  email         VARCHAR(100) NULL,
  status        ENUM('ACTIVE','DISABLED') NOT NULL DEFAULT 'ACTIVE',
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_users_username (username),
  KEY idx_users_role (role),
  KEY idx_users_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE students (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id         BIGINT UNSIGNED NOT NULL,
  student_no      VARCHAR(30) NOT NULL,
  name            VARCHAR(50) NOT NULL,
  major_id        BIGINT UNSIGNED NULL,
  grade           VARCHAR(20) NULL,
  education_level ENUM('COLLEGE','BACHELOR','MASTER','DOCTOR') NOT NULL,
  graduation_year SMALLINT NULL,
  bio             TEXT NULL,
  share_with_advisor TINYINT(1) NOT NULL DEFAULT 0,
  created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_students_user (user_id),
  UNIQUE KEY uk_students_no (student_no),
  KEY idx_students_major (major_id),
  KEY idx_students_graduation (graduation_year),
  KEY idx_students_share (share_with_advisor),
  CONSTRAINT chk_students_share CHECK (share_with_advisor IN (0, 1)),
  CONSTRAINT fk_students_user
    FOREIGN KEY (user_id) REFERENCES users(id)
    ON DELETE RESTRICT,
  CONSTRAINT fk_students_major
    FOREIGN KEY (major_id) REFERENCES majors(id)
    ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE student_skills (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id BIGINT UNSIGNED NOT NULL,
  skill_id   BIGINT UNSIGNED NOT NULL,
  level      TINYINT NOT NULL,
  evidence   VARCHAR(255) NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_student_skills (student_id, skill_id),
  KEY idx_student_skills_skill (skill_id),
  CONSTRAINT fk_ss_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_ss_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id)
    ON DELETE RESTRICT,
  CONSTRAINT chk_ss_level CHECK (level BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE student_projects (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id  BIGINT UNSIGNED NOT NULL,
  name        VARCHAR(100) NOT NULL,
  role        VARCHAR(50) NULL,
  tech_stack  VARCHAR(255) NULL,
  description TEXT NULL,
  start_date  DATE NULL,
  end_date    DATE NULL,
  url         VARCHAR(255) NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_student_projects_student (student_id),
  CONSTRAINT fk_sp_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE student_experiences (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id  BIGINT UNSIGNED NOT NULL,
  company     VARCHAR(100) NOT NULL,
  position    VARCHAR(100) NOT NULL,
  start_date  DATE NULL,
  end_date    DATE NULL,
  description TEXT NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_student_experiences_student (student_id),
  CONSTRAINT fk_se_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE student_certificates (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id    BIGINT UNSIGNED NOT NULL,
  name          VARCHAR(100) NOT NULL,
  issuer        VARCHAR(100) NULL,
  obtained_date DATE NULL,
  score         VARCHAR(50) NULL,
  PRIMARY KEY (id),
  KEY idx_student_certificates_student (student_id),
  CONSTRAINT fk_sc_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------
-- 岗位
-- ------------------------------------------------------------

CREATE TABLE job_categories (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name        VARCHAR(50) NOT NULL,
  description VARCHAR(255) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_job_categories_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE jobs (
  id                    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  title                 VARCHAR(100) NOT NULL,
  category_id           BIGINT UNSIGNED NOT NULL,
  company_name          VARCHAR(100) NOT NULL,
  city                  VARCHAR(50) NOT NULL,
  salary_min            INT NULL,
  salary_max            INT NULL,
  education_requirement ENUM('COLLEGE','BACHELOR','MASTER','DOCTOR','ANY') NOT NULL,
  graduation_year_min   SMALLINT NULL,
  graduation_year_max   SMALLINT NULL,
  description           TEXT NOT NULL,
  responsibilities      TEXT NULL,
  employment_type       ENUM('INTERNSHIP','FULL_TIME','BOTH') NOT NULL DEFAULT 'BOTH',
  work_mode             ENUM('ONSITE','REMOTE','HYBRID') NOT NULL DEFAULT 'ONSITE',
  status                ENUM('DRAFT','PUBLISHED','ARCHIVED') NOT NULL DEFAULT 'DRAFT',
  source                VARCHAR(50) NULL,
  published_at          DATETIME NULL,
  created_at            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at            DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_jobs_status_category (status, category_id),
  KEY idx_jobs_city (city),
  KEY idx_jobs_published (published_at),
  FULLTEXT KEY ft_jobs_search (title, description) WITH PARSER NGRAM,
  CONSTRAINT fk_jobs_category
    FOREIGN KEY (category_id) REFERENCES job_categories(id)
    ON DELETE RESTRICT,
  CONSTRAINT chk_jobs_salary
    CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE job_skills (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  job_id     BIGINT UNSIGNED NOT NULL,
  skill_id   BIGINT UNSIGNED NOT NULL,
  importance ENUM('REQUIRED','PREFERRED') NOT NULL,
  min_level  TINYINT NOT NULL,
  weight     DECIMAL(3,1) NOT NULL DEFAULT 1.0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_job_skills (job_id, skill_id),
  KEY idx_job_skills_skill (skill_id),
  CONSTRAINT fk_js_job
    FOREIGN KEY (job_id) REFERENCES jobs(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_js_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id)
    ON DELETE RESTRICT,
  CONSTRAINT chk_js_level CHECK (min_level BETWEEN 1 AND 5),
  CONSTRAINT chk_js_weight CHECK (weight BETWEEN 1.0 AND 3.0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE job_majors (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  job_id           BIGINT UNSIGNED NOT NULL,
  major_id         BIGINT UNSIGNED NOT NULL,
  requirement_type ENUM('REQUIRED','PREFERRED') NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_job_majors (job_id, major_id),
  KEY idx_job_majors_major (major_id),
  CONSTRAINT fk_jm_job
    FOREIGN KEY (job_id) REFERENCES jobs(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_jm_major
    FOREIGN KEY (major_id) REFERENCES majors(id)
    ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE career_preferences (
  id                     BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id             BIGINT UNSIGNED NOT NULL,
  preferred_category_id  BIGINT UNSIGNED NULL,
  preferred_city         VARCHAR(50) NULL,
  salary_min             INT NULL,
  salary_max             INT NULL,
  employment_type        ENUM('INTERNSHIP','FULL_TIME','BOTH') NOT NULL DEFAULT 'BOTH',
  remote_preference      ENUM('ONSITE','REMOTE','HYBRID','ANY') NOT NULL DEFAULT 'ANY',
  notes                  VARCHAR(255) NULL,
  updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_career_preferences_student (student_id),
  KEY idx_career_preferences_category (preferred_category_id),
  CONSTRAINT fk_cp_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_cp_category
    FOREIGN KEY (preferred_category_id) REFERENCES job_categories(id)
    ON DELETE SET NULL,
  CONSTRAINT chk_cp_salary
    CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------
-- 推荐
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS recommendation_policy (
  id TINYINT NOT NULL PRIMARY KEY CHECK (id = 1),
  policy_code VARCHAR(16) NOT NULL CHECK (policy_code IN ('E1','2.0','2.1','3.0','4.0')),
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE recommendation_runs (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id        BIGINT UNSIGNED NOT NULL,
  algorithm_version VARCHAR(20) NOT NULL,
  profile_hash      VARCHAR(64) NOT NULL,
  candidate_count   INT NOT NULL DEFAULT 0,
  top_n             INT NOT NULL DEFAULT 20,
  created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_runs_student (student_id, created_at),
  CONSTRAINT fk_runs_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE match_results (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  run_id            BIGINT UNSIGNED NOT NULL,
  student_id        BIGINT UNSIGNED NOT NULL,
  job_id             BIGINT UNSIGNED NOT NULL,
  rank_no            INT NULL,
  total_score       DECIMAL(5,1) NOT NULL,
  skill_score       DECIMAL(5,1) NOT NULL,
  preference_score  DECIMAL(5,1) NOT NULL,
  background_score  DECIMAL(5,1) NOT NULL,
  experience_score  DECIMAL(5,1) NOT NULL,
  potential_score   DECIMAL(5,1) NOT NULL,
  confidence        DECIMAL(4,3) NOT NULL,
  match_level       ENUM('HIGH','GOOD','MEDIUM','LOW') NOT NULL,
  strengths         JSON NOT NULL,
  gaps              JSON NOT NULL,
  explanation       JSON NOT NULL,
  created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_match_results (run_id, job_id),
  KEY idx_match_results_run (run_id, total_score DESC),
  KEY idx_match_results_student (student_id, created_at),
  CONSTRAINT fk_mr_run
    FOREIGN KEY (run_id) REFERENCES recommendation_runs(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_mr_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE RESTRICT,
  CONSTRAINT fk_mr_job
    FOREIGN KEY (job_id) REFERENCES jobs(id)
    ON DELETE RESTRICT,
  CONSTRAINT chk_mr_total CHECK (total_score BETWEEN 0 AND 100),
  CONSTRAINT chk_mr_confidence CHECK (confidence BETWEEN 0 AND 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------
-- 收藏、学习路径
-- ------------------------------------------------------------

CREATE TABLE job_interests (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id BIGINT UNSIGNED NOT NULL,
  job_id     BIGINT UNSIGNED NOT NULL,
  type       ENUM('FAVORITE','INTENTION') NOT NULL,
  status     ENUM('ACTIVE','WITHDRAWN','CLOSED') NOT NULL DEFAULT 'ACTIVE',
  note       VARCHAR(255) NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_job_interests (student_id, job_id, type),
  KEY idx_job_interests_job (job_id),
  CONSTRAINT fk_ji_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_ji_job
    FOREIGN KEY (job_id) REFERENCES jobs(id)
    ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE learning_resources (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  skill_id        BIGINT UNSIGNED NOT NULL,
  title           VARCHAR(100) NOT NULL,
  type            ENUM('COURSE','BOOK','VIDEO','PROJECT','DOC') NOT NULL,
  url             VARCHAR(255) NULL,
  difficulty      ENUM('BEGINNER','INTERMEDIATE','ADVANCED') NOT NULL,
  estimated_hours INT NULL,
  PRIMARY KEY (id),
  KEY idx_learning_resources_skill (skill_id),
  CONSTRAINT fk_lr_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE learning_paths (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  student_id    BIGINT UNSIGNED NOT NULL,
  target_job_id BIGINT UNSIGNED NOT NULL,
  title         VARCHAR(100) NOT NULL,
  status        ENUM('ACTIVE','COMPLETED','ARCHIVED') NOT NULL DEFAULT 'ACTIVE',
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_learning_paths_student (student_id, status),
  KEY idx_learning_paths_job (target_job_id),
  CONSTRAINT fk_lp_student
    FOREIGN KEY (student_id) REFERENCES students(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_lp_job
    FOREIGN KEY (target_job_id) REFERENCES jobs(id)
    ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE learning_path_items (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  path_id         BIGINT UNSIGNED NOT NULL,
  skill_id        BIGINT UNSIGNED NOT NULL,
  resource_id     BIGINT UNSIGNED NULL,
  priority        INT NOT NULL,
  estimated_hours INT NULL,
  done            TINYINT(1) NOT NULL DEFAULT 0,
  due_date        DATE NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_learning_path_items (path_id, skill_id),
  KEY idx_lpi_path (path_id, priority),
  CONSTRAINT fk_lpi_path
    FOREIGN KEY (path_id) REFERENCES learning_paths(id)
    ON DELETE CASCADE,
  CONSTRAINT fk_lpi_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id)
    ON DELETE RESTRICT,
  CONSTRAINT fk_lpi_resource
    FOREIGN KEY (resource_id) REFERENCES learning_resources(id)
    ON DELETE SET NULL,
  CONSTRAINT chk_lpi_priority CHECK (priority >= 1),
  CONSTRAINT chk_lpi_done CHECK (done IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------
-- 日志
-- ------------------------------------------------------------

CREATE TABLE audit_logs (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id     BIGINT UNSIGNED NULL,
  action      VARCHAR(50) NOT NULL,
  entity_type VARCHAR(50) NOT NULL,
  entity_id   BIGINT UNSIGNED NULL,
  detail      JSON NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_audit_user (user_id, created_at),
  KEY idx_audit_entity (entity_type, entity_id),
  KEY idx_audit_created (created_at),
  CONSTRAINT fk_audit_user
    FOREIGN KEY (user_id) REFERENCES users(id)
    ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE llm_logs (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id           BIGINT UNSIGNED NULL,
  scene             VARCHAR(50) NOT NULL,
  model             VARCHAR(50) NULL,
  status            ENUM('SUCCESS','FALLBACK','FAILED') NOT NULL,
  prompt_tokens     INT NULL,
  completion_tokens INT NULL,
  duration_ms       INT NULL,
  error_code        VARCHAR(50) NULL,
  created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_llm_user (user_id, created_at),
  KEY idx_llm_created (created_at),
  CONSTRAINT fk_llm_user
    FOREIGN KEY (user_id) REFERENCES users(id)
    ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- P8-D 高级功能(简历诊断):默认不保存原文,只存 resume_hash + 脱敏文本;
-- 学生可查看本人历史并删除本人记录(权限学生本人,老师只读)。
CREATE TABLE resume_analyses (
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

-- ------------------------------------------------------------
-- 岗位订阅提醒(F-04)
-- ------------------------------------------------------------

CREATE TABLE job_alerts (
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
