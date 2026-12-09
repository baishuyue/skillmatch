-- D3 测试探针:SqlScriptRunner.runResource 的 classpath 读取执行链路验证。
-- 表在 skillmatch_test 库内,由测试自建自清(测试资源,非主库对象)。
CREATE TABLE sql_probe_resource (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    label VARCHAR(50) NOT NULL
);
INSERT INTO sql_probe_resource (label) VALUES ('resource-run');