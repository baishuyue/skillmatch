-- Synthetic browser test only. New isolated instance, empty jobs table, catalog-release.sql loaded.
-- Run once in mysql batch mode (stop on error; never use --force). No production approvals.
USE skillmatch_test_catalog_web;
START TRANSACTION;
SET @t = UTC_TIMESTAMP(6);
SET @grant_id = UUID_TO_BIN(UUID());
INSERT INTO catalog_source_rights_v1
  (source_key, grant_version, rights_ref, state, allow_public, valid_from_utc, rights_until_utc)
VALUES ('browser-fixture', @grant_id, 'synthetic-ui-only', 'ACTIVE', 1,
        @t - INTERVAL 2 HOUR, @t + INTERVAL 1 DAY);
INSERT INTO jobs
  (id, title, category_id, company_name, city, education_requirement,
   description, employment_type, work_mode, status, source, published_at)
WITH RECURSIVE seq(n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM seq WHERE n < 20)
SELECT 9007199254740992 + n,
       ELT(n + 1, '机器视觉工程师', '数据平台开发工程师', '工业产品设计师',
           '前端开发实习生', '机器人控制工程师', '质量工程师', '工艺工程师', '嵌入式开发工程师',
           '用户研究员', '智能制造项目助理', '仓储系统工程师', '交互设计实习生', '测试开发工程师',
           '结构设计工程师', '运维工程师', '供应链数据分析师', '移动端开发工程师', '自动化测试实习生',
           '算法工程师', '产品经理', '数据库工程师'),
       1, ELT(1 + MOD(n, 5), '青屿智能', '云岭数据', '拾光工业设计', '远川科技', '南方机器人实验室'),
       ELT(1 + MOD(n, 4), '东莞', '深圳', '广州', '珠海'), 'ANY', 'synthetic-ui-only',
       CASE WHEN n IN (3, 11, 17) THEN 'INTERNSHIP' WHEN MOD(n, 3) = 1 THEN 'BOTH' ELSE 'FULL_TIME' END,
       ELT(1 + MOD(n, 3), 'ONSITE', 'HYBRID', 'REMOTE'),
       'PUBLISHED', 'browser-fixture', @t + INTERVAL 7 HOUR
FROM seq;
INSERT INTO catalog_job_releases_v1
  (job_id, source_key, grant_version, content_sha256, review_ref, state,
   verified_at_utc, approved_at_utc, fresh_until_utc)
SELECT id, source_key, @grant_id, content_sha256, 'synthetic-ui-only', 'APPROVED',
       @t, @t, @t + INTERVAL 1 DAY
FROM catalog_versions_v1
WHERE source_key='browser-fixture' AND id BETWEEN 9007199254740992 AND 9007199254741012;
COMMIT;
