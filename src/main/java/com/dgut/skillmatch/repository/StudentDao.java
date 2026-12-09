package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Student;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 学生 DAO。老师/管理员视角的列表联查专业名;
 * 联系方式(users 表的 phone/email)不进任何老师/管理员可见的联查结果。
 */
public class StudentDao {
    private final ConnectionManager connectionManager;

    public StudentDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 管理端列表条目(含专业名)。 */
    public record StudentListItem(long id, String studentNo, String name, String majorName,
                                   String grade, int graduationYear, boolean shareWithAdvisor) {
    }

    public Optional<Student> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT * FROM students WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<Student>empty();
                }
            }
        });
    }

    public Optional<Student> findByUserId(long userId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT * FROM students WHERE user_id = ?")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<Student>empty();
                }
            }
        });
    }

    public long insert(Connection conn, long userId, String studentNo, String name, Long majorId,
                       String grade, EducationLevel educationLevel, Integer graduationYear,
                       String bio) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO students (user_id, student_no, name, major_id, grade, "
                        + "education_level, graduation_year, bio, share_with_advisor) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, studentNo);
            ps.setString(3, name);
            setNullableLong(ps, 4, majorId);
            ps.setString(5, grade);
            ps.setString(6, educationLevel.name());
            if (graduationYear == null) {
                ps.setNull(7, Types.SMALLINT);
            } else {
                ps.setInt(7, graduationYear);
            }
            ps.setString(8, bio);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String name, Long majorId, String grade,
                       EducationLevel educationLevel, Integer graduationYear, String bio)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE students SET name = ?, major_id = ?, grade = ?, education_level = ?, "
                        + "graduation_year = ?, bio = ? WHERE id = ?")) {
            ps.setString(1, name);
            setNullableLong(ps, 2, majorId);
            ps.setString(3, grade);
            ps.setString(4, educationLevel.name());
            if (graduationYear == null) {
                ps.setNull(5, Types.SMALLINT);
            } else {
                ps.setInt(5, graduationYear);
            }
            ps.setString(6, bio);
            ps.setLong(7, id);
            ps.executeUpdate();
        }
    }

    /** 授权开关只有学生本人能改(权限在 Service 层把关)。 */
    public void updateShareFlag(Connection conn, long studentId, boolean share) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE students SET share_with_advisor = ? WHERE id = ?")) {
            ps.setInt(1, share ? 1 : 0);
            ps.setLong(2, studentId);
            ps.executeUpdate();
        }
    }

    public List<StudentListItem> listAll() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT s.id, s.student_no, s.name, m.name AS major_name, s.grade, "
                            + "s.graduation_year, s.share_with_advisor "
                            + "FROM students s LEFT JOIN majors m ON s.major_id = m.id "
                            + "ORDER BY s.id");
                 ResultSet rs = ps.executeQuery()) {
                List<StudentListItem> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new StudentListItem(rs.getLong("id"), rs.getString("student_no"),
                            rs.getString("name"), rs.getString("major_name"), rs.getString("grade"),
                            rs.getInt("graduation_year"), rs.getInt("share_with_advisor") == 1));
                }
                return list;
            }
        });
    }

    /** 辅导员可见的学生(share_with_advisor = 1)。 */
    public List<StudentListItem> listSharedWithAdvisor() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT s.id, s.student_no, s.name, m.name AS major_name, s.grade, "
                            + "s.graduation_year, s.share_with_advisor "
                            + "FROM students s LEFT JOIN majors m ON s.major_id = m.id "
                            + "WHERE s.share_with_advisor = 1 ORDER BY s.id");
                 ResultSet rs = ps.executeQuery()) {
                List<StudentListItem> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new StudentListItem(rs.getLong("id"), rs.getString("student_no"),
                            rs.getString("name"), rs.getString("major_name"), rs.getString("grade"),
                            rs.getInt("graduation_year"), rs.getInt("share_with_advisor") == 1));
                }
                return list;
            }
        });
    }

    public int countAll() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM students");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    /** 学号占用检查(注册前,BIZ-001)。 */
    public boolean existsByStudentNo(String studentNo) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM students WHERE student_no = ?")) {
                ps.setString(1, studentNo);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static Student map(ResultSet rs) throws SQLException {
        int graduationYear = rs.getInt("graduation_year");
        boolean graduationYearNull = rs.wasNull();
        return new Student(rs.getLong("id"), rs.getLong("user_id"),
                rs.getString("student_no"), rs.getString("name"),
                (Long) rs.getObject("major_id", Long.class),
                rs.getString("grade"),
                EducationLevel.valueOf(rs.getString("education_level")),
                graduationYearNull ? null : graduationYear,
                rs.getString("bio"),
                rs.getInt("share_with_advisor") == 1);
    }
}