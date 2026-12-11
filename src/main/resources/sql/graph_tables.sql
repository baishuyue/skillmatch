-- ============================================================
-- SkillMatch v3.0 技能图谱增量脚本(P9 §3.3,docs/algorithm-design-v3.md §7)
-- 作用:为已建库的老库补建 skill_aliases / skill_relations 两张表并灌入种子;
--      新库由 schema.sql 全量建表 + seed.sql 灌种子,本脚本因表已存在跳过建表。
-- 幂等:CREATE TABLE IF NOT EXISTS + INSERT IGNORE;技能 id 一律经 skills
--      字典名字解析(INSERT ... SELECT),重复执行不产生重复行。
-- 语义:PREREQUISITE 有向(从 from 到 to);RELATED / CO_OCCURS 无向,
--      每个无向技能对只存一行,内存中双向展开(见 GraphLoader)。
-- ============================================================

CREATE TABLE IF NOT EXISTS skill_aliases (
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

CREATE TABLE IF NOT EXISTS skill_relations (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  from_skill_id   BIGINT UNSIGNED NOT NULL,
  to_skill_id     BIGINT UNSIGNED NOT NULL,
  relation_type   ENUM('PREREQUISITE','RELATED','CO_OCCURS') NOT NULL,
  weight          DECIMAL(3,2) NOT NULL DEFAULT 1.00,
  source          VARCHAR(20) NOT NULL DEFAULT 'SEED',
  created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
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
-- 种子:技能别名(名字归一化入口;技能 id 经 skills 字典解析)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'SpringBoot', 'SEED' FROM skills WHERE name = 'Spring Boot';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'Vue.js', 'SEED' FROM skills WHERE name = 'Vue';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'VueJS', 'SEED' FROM skills WHERE name = 'Vue';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'NodeJS', 'SEED' FROM skills WHERE name = 'Node.js';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'sklearn', 'SEED' FROM skills WHERE name = 'scikit-learn';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'JS', 'SEED' FROM skills WHERE name = 'JavaScript';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'K8S', 'SEED' FROM skills WHERE name = 'Kubernetes';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'golang', 'SEED' FROM skills WHERE name = 'Go';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'Postgres', 'SEED' FROM skills WHERE name = 'PostgreSQL';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, '消息队列', 'SEED' FROM skills WHERE name = 'RabbitMQ';

-- ------------------------------------------------------------
-- 种子:PREREQUISITE 先修关系(有向,33 条;语言→框架 / 数据库 / 运维 / 基础→AI / 大数据 / 测试 / 前端链)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Boot';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'MyBatis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Cloud';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'RESTful API';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'JUnit';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Pandas';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Django';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'PyTorch';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'TensorFlow';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'scikit-learn';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'React';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'Node.js';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'TypeScript' AND t.name = 'React';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'C' AND t.name = 'C++';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = 'PostgreSQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '数据库设计' AND t.name = 'SQL优化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Docker';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Nginx';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Kubernetes';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '数据结构' AND t.name = '算法';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '算法' AND t.name = '机器学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = 'PyTorch';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = 'NLP';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = '计算机视觉';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Spark';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = 'Flink';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Hive';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Selenium' AND t.name = '自动化测试';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = '小程序开发';

-- ------------------------------------------------------------
-- 种子:RELATED 相关技能(无向,30 条;每对存一行,0.4~0.8)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'HTML' AND t.name = 'CSS';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'React' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JUnit' AND t.name = 'Postman';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Git' AND t.name = 'CI/CD';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = '计算机网络' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Redis' AND t.name = 'MongoDB';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'Spring Cloud';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MyBatis' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Node.js' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = '小程序开发';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Pandas' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Excel' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = 'NLP';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = '计算机视觉';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'PyTorch' AND t.name = 'TensorFlow';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Hive';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = '数据仓库';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = '云计算';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Kubernetes' AND t.name = '云计算';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Nginx' AND t.name = 'Docker';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MongoDB' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'UI设计' AND t.name = '原型设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Selenium' AND t.name = '性能测试';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = '沟通表达' AND t.name = '团队协作';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = '团队协作' AND t.name = '项目管理';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Git';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'C' AND t.name = '嵌入式开发';

-- ------------------------------------------------------------
-- 种子:CO_OCCURS 共现技能(无向,32 条;岗位技能列表中常一起出现)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.90, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Boot';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'MyBatis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Kafka';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'React' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'HTML' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'CSS' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Pandas';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'SQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = '机器学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Pandas' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'PyTorch' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'TensorFlow' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Spark';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = 'Flink';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Flink' AND t.name = 'Kafka';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Kubernetes';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Nginx' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Git' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'IDEA' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JUnit' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'SQL优化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.40, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Redis' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.40, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'NLP' AND t.name = '计算机视觉';