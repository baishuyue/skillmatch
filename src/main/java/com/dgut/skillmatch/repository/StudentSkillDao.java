package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.SkillProficiency;
import com.dgut.skillmatch.model.StudentSkill;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 学生技能 DAO。upsert 由学生本人操作(权限在 Service 层把关)。
 */
public class StudentSkillDao {
    private final ConnectionManager connectionManager;

    public StudentSkillDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 纯数据(画像引擎用)。 */
    public List<StudentSkill> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT student_id, skill_id, level, evidence FROM student_skills "
                            + "WHERE student_id = ? ORDER BY skill_id")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StudentSkill> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new StudentSkill(rs.getLong(1), rs.getLong(2),
                                rs.getInt(3), rs.getString(4)));
                    }
                    return list;
                }
            }
        });
    }

    /** 展示用(含技能名与分类名)。 */
    public List<SkillProficiency> listByStudentWithNames(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT ss.skill_id, k.name AS skill_name, c.name AS category_name, "
                            + "ss.level, ss.evidence "
                            + "FROM student_skills ss "
                            + "JOIN skills k ON ss.skill_id = k.id "
                            + "LEFT JOIN skill_categories c ON k.category_id = c.id "
                            + "WHERE ss.student_id = ? ORDER BY k.name")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<SkillProficiency> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new SkillProficiency(rs.getLong(1), rs.getString(2),
                                rs.getString(3), rs.getInt(4), rs.getString(5)));
                    }
                    return list;
                }
            }
        });
    }

    /** 看板:学生采用量 Top-N 技能(E.19 技能分布)。 */
    public record SkillAdoption(String skillName, int count) {
    }

    public List<SkillAdoption> adoptionCounts(int limit) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT k.name, COUNT(*) FROM student_skills ss "
                            + "JOIN skills k ON ss.skill_id = k.id "
                            + "GROUP BY k.name ORDER BY COUNT(*) DESC, k.name ASC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    List<SkillAdoption> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new SkillAdoption(rs.getString(1), rs.getInt(2)));
                    }
                    return list;
                }
            }
        });
    }

    public void upsert(Connection conn, long studentId, long skillId, int level, String evidence)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_skills (student_id, skill_id, level, evidence) "
                        + "VALUES (?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE level = VALUES(level), evidence = VALUES(evidence)")) {
            ps.setLong(1, studentId);
            ps.setLong(2, skillId);
            ps.setInt(3, level);
            ps.setString(4, evidence);
            ps.executeUpdate();
        }
    }

    public void delete(Connection conn, long studentId, long skillId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM student_skills WHERE student_id = ? AND skill_id = ?")) {
            ps.setLong(1, studentId);
            ps.setLong(2, skillId);
            ps.executeUpdate();
        }
    }

    /** 批量写(画像导入场景)。 */
    public void replaceAll(Connection conn, long studentId, List<StudentSkill> skills)
            throws SQLException {
        try (PreparedStatement del = conn.prepareStatement(
                "DELETE FROM student_skills WHERE student_id = ?");
             PreparedStatement ins = conn.prepareStatement(
                     "INSERT INTO student_skills (student_id, skill_id, level, evidence) "
                             + "VALUES (?, ?, ?, ?)")) {
            del.setLong(1, studentId);
            del.executeUpdate();
            for (StudentSkill s : skills) {
                ins.setLong(1, studentId);
                ins.setLong(2, s.skillId());
                ins.setInt(3, s.level());
                ins.setString(4, s.evidence());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }

    /** 画像哈希用:技能等级串(skillId:level 按序拼接)。 */
    public static String fingerprint(List<StudentSkill> skills) {
        return skills.stream()
                .sorted(java.util.Comparator.comparingLong(StudentSkill::skillId))
                .map(s -> s.skillId() + ":" + s.level())
                .collect(Collectors.joining(","));
    }

    public static Map<Long, StudentSkill> indexBySkillId(List<StudentSkill> skills) {
        return skills.stream().collect(Collectors.toMap(StudentSkill::skillId, s -> s));
    }
}