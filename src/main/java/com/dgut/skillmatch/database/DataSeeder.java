package com.dgut.skillmatch.database;

import com.dgut.skillmatch.util.PasswordHasher;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 演示数据填充(C.7/C.8):users 表为空时创建三类演示账号与 4 名学生画像。
 * 口令在内存中哈希后入库 —— 种子 SQL 与代码里都不出现明文口令存储。
 * 演示口令仅用于课程演示:admin/Admin@123、advisor/Advisor@123、
 * student01-04/Student@123(见 docs/implementation-notes.md)。
 * 所有人物、用人单位、证书均为虚构。
 */
public final class DataSeeder {
    private DataSeeder() {
    }

    /** 学生技能种子:技能名 → (等级, 佐证)。 */
    private record SkillSeed(String name, int level, String evidence) {
    }

    public static void seedIfEmpty(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM users")) {
            rs.next();
            if (rs.getLong(1) > 0) {
                return;
            }
        }
        Map<String, Long> skillId = dictionaryIds(conn, "skills");
        Map<String, Long> majorId = dictionaryIds(conn, "majors");
        Map<String, Long> categoryId = dictionaryIds(conn, "job_categories");

        insertUser(conn, "admin", PasswordHasher.hash("Admin@123"), "ADMIN", "系统管理员");
        insertUser(conn, "advisor", PasswordHasher.hash("Advisor@123"), "ADVISOR", "李老师");

        long zhang = insertStudent(conn,
                insertUser(conn, "student01", PasswordHasher.hash("Student@123"), "STUDENT", "张三"),
                "202442330101", "张三", majorId.get("计算机科学与技术"),
                "2024级", "BACHELOR", 2028, "热爱后端开发,正在系统学习分布式技术", true);
        long li = insertStudent(conn,
                insertUser(conn, "student02", PasswordHasher.hash("Student@123"), "STUDENT", "李四"),
                "202442330102", "李四", majorId.get("软件工程"),
                "2024级", "BACHELOR", 2028, "喜欢前端开发,注重交互细节", true);
        long wang = insertStudent(conn,
                insertUser(conn, "student03", PasswordHasher.hash("Student@123"), "STUDENT", "王五"),
                "202442330103", "王五", majorId.get("计算机科学与技术"),
                "2024级", "BACHELOR", 2028, null, false);
        long zhao = insertStudent(conn,
                insertUser(conn, "student04", PasswordHasher.hash("Student@123"), "STUDENT", "赵六"),
                "202442330104", "赵六", majorId.get("数据科学与大数据技术"),
                "2024级", "BACHELOR", 2028, "对数据分析与数据产品感兴趣", false);

        // ---- 张三:高匹配演示(后端方向,含缺口 Redis/Linux/RabbitMQ) ----
        insertSkills(conn, zhang, skillId, List.of(
                new SkillSeed("Java", 4, "完成 Java 课程与两个后端项目"),
                new SkillSeed("MySQL", 4, "数据库课程设计 + 项目实践"),
                new SkillSeed("Spring Boot", 3, "校园二手交易平台后端框架"),
                new SkillSeed("Redis", 2, "课程学习 + 项目缓存使用"),
                new SkillSeed("Git", 3, "团队项目协作"),
                new SkillSeed("Linux", 2, "服务器部署实践"),
                new SkillSeed("RabbitMQ", 1, "课程了解")));
        insertProject(conn, zhang, "校园二手交易平台", "后端开发",
                "Java,Spring Boot,MySQL,Redis",
                "实现商品发布、检索与订单流程,含 Redis 缓存与事务处理",
                "2026-03-01", "2026-06-30");
        insertProject(conn, zhang, "在线选课系统", "后端开发", "Java,MySQL",
                "课表查询与选课冲突检测,数据库课程设计作品",
                "2025-09-01", "2025-12-30");
        insertExperience(conn, zhang, "星图科技", "Java 后端开发实习生",
                "2026-07-01", "2026-09-30",
                "参与订单模块接口开发与缺陷修复,熟悉企业级开发流程与协作规范");
        insertCertificate(conn, zhang, "软考初级程序员", "工业和信息化部", "2025-11-15", null);
        insertCertificate(conn, zhang, "CET-4", "教育部考试中心", "2024-06-01", "500");
        insertPreference(conn, zhang, categoryId.get("后端开发"), "东莞",
                5000, 7000, "BOTH", "ONSITE", "希望积累后端开发实战经验");

        // ---- 李四:前端方向,无实习经历 ----
        insertSkills(conn, li, skillId, List.of(
                new SkillSeed("JavaScript", 4, "前端课程 + 小程序项目"),
                new SkillSeed("HTML", 4, "多页面开发实践"),
                new SkillSeed("CSS", 4, "响应式布局实践"),
                new SkillSeed("Vue", 3, "校园活动小程序前端框架"),
                new SkillSeed("React", 2, "课程学习"),
                new SkillSeed("TypeScript", 2, "课程了解"),
                new SkillSeed("Git", 3, "团队项目协作")));
        insertProject(conn, li, "校园活动小程序", "前端开发",
                "JavaScript,Vue,小程序开发",
                "活动报名与签到页面开发,封装自定义组件复用表单校验逻辑",
                "2026-03-01", "2026-05-30");
        insertProject(conn, li, "个人博客", "前端开发", "HTML,CSS,JavaScript",
                "静态博客搭建与文章分类页开发,实现响应式布局",
                "2025-10-01", "2025-11-30");
        insertCertificate(conn, li, "计算机二级(Web 程序设计)", "教育部考试中心", "2025-03-01", null);
        insertPreference(conn, li, categoryId.get("前端开发"), "广州",
                5000, 7000, "INTERNSHIP", "REMOTE", "喜欢组件化开发");

        // ---- 王五:低匹配演示(技能少、无佐证、无项目经历) ----
        insertSkills(conn, wang, skillId, List.of(
                new SkillSeed("Java", 2, null),
                new SkillSeed("MySQL", 2, null),
                new SkillSeed("C", 2, null),
                new SkillSeed("Git", 2, null)));
        insertPreference(conn, wang, categoryId.get("后端开发"), "东莞",
                4000, 6000, "BOTH", "ANY", null);

        // ---- 赵六:数据分析方向 ----
        insertSkills(conn, zhao, skillId, List.of(
                new SkillSeed("Python", 4, "完成数据分析课程与电商数据分析项目"),
                new SkillSeed("SQL", 4, "电商数据分析项目实践"),
                new SkillSeed("Pandas", 3, "用户行为数据清洗与统计"),
                new SkillSeed("Spark", 2, "课程实验"),
                new SkillSeed("机器学习", 2, "课程学习"),
                new SkillSeed("Excel", 2, "数据报表制作")));
        insertProject(conn, zhao, "电商用户行为分析", "数据分析", "Python,SQL,Pandas",
                "清洗订单与浏览日志,输出用户留存与转化分析报告",
                "2026-05-01", "2026-08-30");
        insertCertificate(conn, zhao, "CET-4", "教育部考试中心", "2024-12-01", "480");
        insertPreference(conn, zhao, categoryId.get("数据分析"), "深圳",
                5000, 7000, "INTERNSHIP", "ONSITE", "希望接触真实业务数据");
    }

    // ------------------------------------------------------------ 辅助方法

    private static Map<String, Long> dictionaryIds(Connection conn, String table)
            throws SQLException {
        Map<String, Long> ids = new HashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, name FROM " + table)) {
            while (rs.next()) {
                ids.put(rs.getString(2), rs.getLong(1));
            }
        }
        return ids;
    }

    private static long insertUser(Connection conn, String username, String passwordHash,
                                   String role, String realName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO users (username, password_hash, role, real_name, status) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setString(3, role);
            ps.setString(4, realName);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    private static long insertStudent(Connection conn, long userId, String studentNo, String name,
                                      Long majorId, String grade, String educationLevel,
                                      int graduationYear, String bio, boolean share)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO students (user_id, student_no, name, major_id, grade, "
                        + "education_level, graduation_year, bio, share_with_advisor) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, studentNo);
            ps.setString(3, name);
            if (majorId == null) {
                ps.setNull(4, java.sql.Types.BIGINT);
            } else {
                ps.setLong(4, majorId);
            }
            ps.setString(5, grade);
            ps.setString(6, educationLevel);
            ps.setInt(7, graduationYear);
            ps.setString(8, bio);
            ps.setInt(9, share ? 1 : 0);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    private static void insertSkills(Connection conn, long studentId,
                                     Map<String, Long> skillId, List<SkillSeed> skills)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_skills (student_id, skill_id, level, evidence) "
                        + "VALUES (?, ?, ?, ?)")) {
            for (SkillSeed s : skills) {
                Long id = skillId.get(s.name());
                if (id == null) {
                    throw new IllegalStateException("种子数据引用了字典中不存在的技能: " + s.name());
                }
                ps.setLong(1, studentId);
                ps.setLong(2, id);
                ps.setInt(3, s.level());
                ps.setString(4, s.evidence());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void insertProject(Connection conn, long studentId, String name, String role,
                                      String techStack, String description,
                                      String start, String end) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_projects (student_id, name, role, tech_stack, description, "
                        + "start_date, end_date) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, studentId);
            ps.setString(2, name);
            ps.setString(3, role);
            ps.setString(4, techStack);
            ps.setString(5, description);
            ps.setDate(6, Date.valueOf(start));
            ps.setDate(7, Date.valueOf(end));
            ps.executeUpdate();
        }
    }

    private static void insertExperience(Connection conn, long studentId, String company,
                                         String position, String start, String end,
                                         String description) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_experiences (student_id, company, position, start_date, "
                        + "end_date, description) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, studentId);
            ps.setString(2, company);
            ps.setString(3, position);
            ps.setDate(4, Date.valueOf(start));
            ps.setDate(5, Date.valueOf(end));
            ps.setString(6, description);
            ps.executeUpdate();
        }
    }

    private static void insertCertificate(Connection conn, long studentId, String name,
                                          String issuer, String obtained, String score)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_certificates (student_id, name, issuer, obtained_date, score) "
                        + "VALUES (?, ?, ?, ?, ?)")) {
            ps.setLong(1, studentId);
            ps.setString(2, name);
            ps.setString(3, issuer);
            ps.setDate(4, Date.valueOf(obtained));
            ps.setString(5, score);
            ps.executeUpdate();
        }
    }

    private static void insertPreference(Connection conn, long studentId, Long categoryId,
                                         String city, Integer salaryMin, Integer salaryMax,
                                         String employmentType, String remote, String notes)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO career_preferences (student_id, preferred_category_id, preferred_city, "
                        + "salary_min, salary_max, employment_type, remote_preference, notes) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, studentId);
            if (categoryId == null) {
                ps.setNull(2, java.sql.Types.BIGINT);
            } else {
                ps.setLong(2, categoryId);
            }
            ps.setString(3, city);
            ps.setInt(4, salaryMin);
            ps.setInt(5, salaryMax);
            ps.setString(6, employmentType);
            ps.setString(7, remote);
            ps.setString(8, notes);
            ps.executeUpdate();
        }
    }

    private static long generatedKey(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.getGeneratedKeys()) {
            if (rs.next()) {
                return rs.getLong(1);
            }
            throw new SQLException("无法获取自增主键");
        }
    }
}