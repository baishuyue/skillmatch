-- 单独的本机空测试实例；skillmatch.jobs 须已初始化。不要对已有或业务库执行。
-- mysql 批处理，不加 --force；任何语句出错立即停止。仅复用表定义，不复制源数据与外键。
CREATE DATABASE skillmatch_test_catalog_load CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE TABLE skillmatch_test_catalog_load.jobs LIKE skillmatch.jobs;
INSERT INTO skillmatch_test_catalog_load.jobs
   (id, title, category_id, company_name, city, education_requirement, description, status, source, published_at)
WITH digits(n) AS (SELECT 0 UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3
    UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
    UNION ALL SELECT 8 UNION ALL SELECT 9),
ids(i) AS (SELECT 1+a.n+10*b.n+100*c.n+1000*d.n FROM digits a CROSS JOIN digits b
    CROSS JOIN digits c CROSS JOIN digits d)
SELECT i, CONCAT('fixture-',i), 1+MOD(i,17), 'SkillMatch test', 'test-only', 'ANY',
       'Synthetic catalog load fixture', IF(MOD(i,5)=0,'PUBLISHED','ARCHIVED'),
       'fixture-load', UTC_TIMESTAMP() + INTERVAL 7 HOUR
FROM ids ORDER BY i;
ANALYZE TABLE skillmatch_test_catalog_load.jobs;
SELECT COUNT(*) total, SUM(status='PUBLISHED') published FROM skillmatch_test_catalog_load.jobs;
