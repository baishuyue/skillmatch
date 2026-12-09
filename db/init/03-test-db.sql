-- SkillMatch 测试库初始化(测试基座/手工初始化用)
-- 创建集成测试专用库 skillmatch_test,并授权应用账号(J.4 备选方案:
-- 本机 MySQL 而非 Testcontainers,测试随构建运行、库不可达时直接失败不静默跳过;测试库实际由 DbFixture 夹具自建,本文件仅供手工初始化备用)
CREATE DATABASE IF NOT EXISTS skillmatch_test
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_0900_ai_ci;

GRANT ALL PRIVILEGES ON skillmatch_test.* TO 'skillmatch'@'%';