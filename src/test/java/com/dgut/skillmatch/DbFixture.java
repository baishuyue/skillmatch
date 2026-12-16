package com.dgut.skillmatch;

import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.SchemaInitializer;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.model.UserStatus;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 集成测试夹具(S14):自建 skillmatch_test 测试库,不依赖人工。
 * 流程:root 建库 IF NOT EXISTS → 授权 → 应用账号连接 →
 * 守门断言 SELECT DATABASE()='skillmatch_test' →
 * SchemaInitializer.initialize()(建表 + 字典种子 + DataSeeder 演示账号,全部幂等)。
 *
 * <p>红线:任何 DROP/DELETE 只作用于 skillmatch_test;每次写库操作前守门。
 * 3307 实例不可达或口令缺失 → 直接失败(fail-not-skip,禁止 Assumption 跳过)。
 */
public final class DbFixture {
    /**
     * 测试库名:默认 skillmatch_test;可用环境变量 SKILLMATCH_TEST_DB 覆盖,
     * 以便多个工作树/检出并行跑集成测试时各用各的库、互不干扰(wipeTestRows 会清理
     * 全部 t- 前缀测试行,共用一个库会互相误删)。
     * 红线不变:覆盖值只允许 skillmatch_test 前缀(小写字母/数字/下划线,总长 ≤ 32),
     * 守门断言仍要求 SELECT DATABASE() 与之完全一致。
     */
    public static final String TEST_DB = resolveTestDb();
    private static final String HOST = "jdbc:mysql://127.0.0.1:3307/";

    private static String resolveTestDb() {
        String name = System.getenv("SKILLMATCH_TEST_DB");
        if (name == null || name.isBlank()) {
            return "skillmatch_test";
        }
        name = name.trim();
        if (!name.matches("skillmatch_test[a-z0-9_]{0,17}")) {
            throw new IllegalStateException(
                    "SKILLMATCH_TEST_DB 非法(只允许 skillmatch_test 前缀): " + name);
        }
        return name;
    }

    /** 仅限隔离的本机测试库：要求传输加密，不代替生产环境的证书与主机名校验。 */
    public static final String TLS_OPTIONS = "?sslMode=REQUIRED";
    private static final String PARAMS =
            TLS_OPTIONS + "&serverTimezone=Asia/Shanghai&characterEncoding=UTF-8";
    private static ConnectionManager manager;
    private static boolean ready;

    /** 指定某个引擎复跑金标的专用管理员；保留真实的授权检查和审计。 */
    public static Session algorithmAdmin() {
        long id = queryLong("SELECT id FROM users WHERE username='admin' AND role='ADMIN' AND status='ACTIVE'");
        return new Session(id, "admin", Role.ADMIN, "系统管理员");
    }

    private DbFixture() {
    }

    /** 指向 skillmatch_test 的连接池(懒加载单例,全测试共享)。 */
    public static synchronized ConnectionManager manager() {
        if (manager == null) {
            String password = EnvLoader.dbPassword();
            if (password == null || password.isBlank()) {
                throw new IllegalStateException(
                        "缺少 SKILLMATCH_DB_PASSWORD(环境变量/.env)——fail-not-skip");
            }
            manager = new ConnectionManager(new DbConfig(
                    HOST + TEST_DB + PARAMS, EnvLoader.dbUser(), password, 10));
        }
        return manager;
    }

    /** 确保测试库就绪(建库→建表→种子→DataSeeder)。幂等,只执行一次。 */
    public static synchronized void ensureReady() {
        if (ready) {
            return;
        }
        createDatabase();
        manager().withConn(DbFixture::requireTls);
        SchemaInitializer schemaInitializer = new SchemaInitializer(manager());
        schemaInitializer.initialize();
        // 守门:夹具落成的连接必须真的在 skillmatch_test 上。
        manager().withConn(conn -> {
            guard(conn);
        });
        ready = true;
    }

    /** root 连接建库 + 授权(幂等)。 */
    private static void createDatabase() {
        String rootPassword = EnvLoader.rootPassword();
        if (rootPassword == null || rootPassword.isBlank()) {
            throw new IllegalStateException(
                    "缺少 SKILLMATCH_DB_ROOT_PASSWORD(环境变量/.env)——fail-not-skip");
        }
        String user = EnvLoader.dbUser();
        try (Connection conn = DriverManager.getConnection(HOST + PARAMS, "root", rootPassword);
             Statement st = conn.createStatement()) {
            requireTls(conn);
            st.execute("CREATE DATABASE IF NOT EXISTS " + TEST_DB
                    + " DEFAULT CHARACTER SET utf8mb4"
                    + " DEFAULT COLLATE utf8mb4_0900_ai_ci");
            grant(conn, user);
        } catch (SQLException e) {
            throw new IllegalStateException("建库失败(127.0.0.1:3307 在线?): " + e.getMessage(), e);
        }
    }

    private static void grant(Connection conn, String user) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("GRANT ALL PRIVILEGES ON " + TEST_DB + ".* TO '" + user + "'@'%'");
        } catch (SQLException e) {
            // 应用账号不存在(D0 未跑过 db/init/03):幂等补建后再授权。
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE USER IF NOT EXISTS '" + user + "'@'%'");
                st.execute("ALTER USER '" + user + "'@'%' IDENTIFIED BY '"
                        + EnvLoader.dbPassword().replace("'", "''") + "'");
                st.execute("GRANT ALL PRIVILEGES ON " + TEST_DB + ".* TO '" + user + "'@'%'");
            }
        }
    }

    /** 检查当前 MySQL 会话实际协商出的密码套件，而不是只检查 JDBC 参数。 */
    public static void requireTls(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW SESSION STATUS WHERE Variable_name = 'Ssl_cipher'")) {
            String cipher = rs.next() ? rs.getString(2) : null;
            if (cipher == null || cipher.isBlank()) {
                throw new SQLException("测试数据库连接未协商 TLS");
            }
        }
    }

    /** 守门断言:当前连接的库必须是 skillmatch_test,否则测试失败。 */
    public static void guard(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT DATABASE()")) {
            rs.next();
            String current = rs.getString(1);
            if (!TEST_DB.equals(current)) {
                throw new SQLException("守门失败:SELECT DATABASE()=" + current
                        + ",应为 " + TEST_DB);
            }
        }
    }

    // ------------------------------------------------------------ 测试数据助手

    /**
     * 清理本套件自建的测试行(用户名 t- 前缀约定)及其全部关联行。
     * 只作用于 skillmatch_test;演示种子数据(student01-04/admin/advisor)不动。
     */
    public static void wipeTestRows() {
        ensureReady();
        manager().withConn(conn -> {
            guard(conn);
            wipeInside(conn);
        });
    }

    private static void wipeInside(Connection conn) throws SQLException {
        List<String> studentIds = studentIdsOfTestUsers(conn);
        if (!studentIds.isEmpty()) {
            String inStudent = "(" + String.join(",", studentIds) + ")";
            exec(conn, "DELETE FROM learning_path_items WHERE path_id IN "
                    + "(SELECT id FROM learning_paths WHERE student_id IN " + inStudent + ")");
            exec(conn, "DELETE FROM learning_paths WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM match_results WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM recommendation_runs WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM job_interests WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM career_preferences WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM student_certificates WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM student_experiences WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM student_projects WHERE student_id IN " + inStudent);
            exec(conn, "DELETE FROM student_skills WHERE student_id IN " + inStudent);
        }
        // t- 用户名下按 user_id 直挂的行(与有无学生档案无关:F-01 审计页用例
        // 只建用户不建 student 行,旧实现套在 studentIds 非空分支里会漏清,
        // @AfterAll 删用户后 FK SET NULL 变孤儿,污染后续精确计数断言)。
        String inUsers = testUserIds(conn);
        exec(conn, "DELETE FROM resume_analyses WHERE user_id IN " + inUsers);
        exec(conn, "DELETE FROM llm_logs WHERE user_id IN " + inUsers);
        exec(conn, "DELETE FROM audit_logs WHERE user_id IN " + inUsers);
        exec(conn, "DELETE FROM job_alerts WHERE user_id IN " + inUsers);
        exec(conn, "DELETE FROM students WHERE user_id IN " + inUsers);
        exec(conn, "DELETE FROM users WHERE username LIKE 't-%'");
    }

    private static String testUserIds(Connection conn) throws SQLException {
        return ids(conn, "SELECT id FROM users WHERE username LIKE 't-%'");
    }

    private static List<String> studentIdsOfTestUsers(Connection conn) throws SQLException {
        List<String> ids = new ArrayList<>();
        String sql = "SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                + " WHERE u.username LIKE 't-%'";
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                ids.add(String.valueOf(rs.getLong(1)));
            }
        }
        return ids;
    }

    private static String ids(Connection conn, String sql) throws SQLException {
        List<String> ids = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                ids.add(String.valueOf(rs.getLong(1)));
            }
        }
        return ids.isEmpty() ? "(0)" : "(" + String.join(",", ids) + ")";
    }

    private static void exec(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    // ------------------------------------------------------------ 行工厂

    /** 建一个测试用户,返回 users.id;失败抛 DataAccessException(测试失败)。 */
    public static long insertTestUser(String username, Role role, String realName) {
        ensureReady();
        return manager().withConn(conn -> {
            guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO users (username, password_hash, role, real_name, status)"
                            + " VALUES (?, 'x', ?, ?, 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, username);
                ps.setString(2, role.name());
                ps.setString(3, realName);
                ps.executeUpdate();
                return generatedKey(ps);
            }
        });
    }

    /** 建一个测试学生档案(挂到给定 userId),返回 students.id。 */
    public static long insertTestStudent(long userId, String studentNo, String name,
                                         boolean shareWithAdvisor) {
        ensureReady();
        return manager().withConn(conn -> {
            guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO students (user_id, student_no, name, grade,"
                            + " education_level, graduation_year, bio, share_with_advisor)"
                            + " VALUES (?, ?, ?, '2024级', 'BACHELOR', 2028, NULL, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, userId);
                ps.setString(2, studentNo);
                ps.setString(3, name);
                ps.setInt(4, shareWithAdvisor ? 1 : 0);
                ps.executeUpdate();
                return generatedKey(ps);
            }
        });
    }

    /** 给测试学生加一条技能(等级、佐证可空)。 */
    public static void insertTestStudentSkill(long studentId, long skillId, int level) {
        ensureReady();
        manager().withConn(conn -> {
            guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO student_skills (student_id, skill_id, level, evidence)"
                            + " VALUES (?, ?, ?, NULL)")) {
                ps.setLong(1, studentId);
                ps.setLong(2, skillId);
                ps.setInt(3, level);
                ps.executeUpdate();
            }
        });
    }

    /** 改测试学生的授权开关(1/0)。 */
    public static void setShareFlag(long studentId, boolean share) {
        ensureReady();
        manager().withConn(conn -> {
            guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE students SET share_with_advisor = ? WHERE id = ?")) {
                ps.setInt(1, share ? 1 : 0);
                ps.setLong(2, studentId);
                ps.executeUpdate();
            }
        });
    }

    /** 改测试用户状态(ACTIVE/DISABLED)。 */
    public static void setUserStatusRaw(long userId, UserStatus status) {
        ensureReady();
        manager().withConn(conn -> {
            guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE users SET status = ? WHERE id = ?")) {
                ps.setString(1, status.name());
                ps.setLong(2, userId);
                ps.executeUpdate();
            }
        });
    }

    /** 直接查某表行数(守门后),用于审计/日志差值断言。 */
    public static int count(String table, String where) {
        ensureReady();
        return manager().withConn(conn -> {
            guard(conn);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) FROM " + table + (where == null ? "" : " " + where))) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    /** 查单值 SQL(返回第一行第一列的 long),夹具断言辅助。 */
    public static long queryLong(String sql) {
        ensureReady();
        return manager().withConn(conn -> {
            guard(conn);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getLong(1);
            }
        });
    }

    /** 查单值 SQL(返回第一行第一列的 String),审计 detail 断言辅助。 */
    public static String queryString(String sql) {
        ensureReady();
        return manager().withConn(conn -> {
            guard(conn);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getString(1);
            }
        });
    }

    private static long generatedKey(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.getGeneratedKeys()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}