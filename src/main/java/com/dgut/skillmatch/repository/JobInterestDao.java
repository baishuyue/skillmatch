package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.InterestStatus;
import com.dgut.skillmatch.model.InterestType;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 收藏与求职意向 DAO(写入仅限学生本人,权限在 Service 层把关)。
 */
public class JobInterestDao {
    private final ConnectionManager connectionManager;

    public JobInterestDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 学生端条目(含岗位信息)。 */
    public record InterestItem(long id, long jobId, String jobTitle, String company,
                               String city, InterestType type, InterestStatus status,
                               String note, LocalDateTime createdAt) {
    }

    /** 管理端条目(只读,含学生信息,E.22)。 */
    public record AdminInterestItem(long id, String studentName, String studentNo,
                                   String jobTitle, String company, String city,
                                   InterestType type, InterestStatus status,
                                   LocalDateTime createdAt) {
    }

    public boolean existsActive(long studentId, long jobId, InterestType type) {
        return connectionManager.withConn(conn -> { return existsActive(conn, studentId, jobId, type); });
    }

    /** 复用写事务的连接，避免持有岗位锁时再向连接池借连接。 */
    public boolean existsActive(Connection conn, long studentId, long jobId, InterestType type) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM job_interests WHERE student_id = ? AND job_id = ? "
                        + "AND type = ? AND status = 'ACTIVE'")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.setString(3, type.name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1) > 0;
            }
        }
    }

    public void insertFavorite(Connection conn, long studentId, long jobId, String note)
            throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO job_interests (student_id, job_id, type, status, note) "
                        + "VALUES (?, ?, 'FAVORITE', 'ACTIVE', ?)")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.setString(3, note);
            ps.executeUpdate();
        }
    }

    public void deleteFavorite(Connection conn, long studentId, long jobId)
            throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM job_interests WHERE student_id = ? AND job_id = ? AND type = 'FAVORITE'")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.executeUpdate();
        }
    }

    /**
     * 提交求职意向。UNIQUE(student_id, job_id, type) 冲突时(撤回后再次提交)
     * 复原该行为 ACTIVE —— 保留历史、避免唯一键报错。
     */
    public void insertIntention(Connection conn, long studentId, long jobId, String note)
            throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO job_interests (student_id, job_id, type, status, note) "
                        + "VALUES (?, ?, 'INTENTION', 'ACTIVE', ?) "
                        + "ON DUPLICATE KEY UPDATE status = 'ACTIVE', note = VALUES(note)")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.setString(3, note);
            ps.executeUpdate();
        }
    }

    /** 撤回求职意向(状态置 WITHDRAWN,保留痕迹)。 */
    public void withdrawIntention(Connection conn, long studentId, long jobId)
            throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE job_interests SET status = 'WITHDRAWN' "
                        + "WHERE student_id = ? AND job_id = ? AND type = 'INTENTION' "
                        + "AND status = 'ACTIVE'")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.executeUpdate();
        }
    }

    public List<InterestItem> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT ji.id, ji.job_id, j.title, j.company_name, j.city, ji.type, "
                            + "ji.status, ji.note, ji.created_at FROM job_interests ji "
                            + "JOIN jobs j ON ji.job_id = j.id WHERE ji.student_id = ? "
                            + "ORDER BY ji.created_at DESC")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<InterestItem> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new InterestItem(rs.getLong(1), rs.getLong(2), rs.getString(3),
                                rs.getString(4), rs.getString(5),
                                InterestType.valueOf(rs.getString(6)),
                                InterestStatus.valueOf(rs.getString(7)),
                                rs.getString(8), JdbcTimes.getDateTime(rs, "created_at")));
                    }
                    return list;
                }
            }
        });
    }

    public List<AdminInterestItem> listAllForAdmin() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT ji.id, s.name AS student_name, s.student_no, j.title, "
                            + "j.company_name, j.city, ji.type, ji.status, ji.created_at "
                            + "FROM job_interests ji JOIN students s ON ji.student_id = s.id "
                            + "JOIN jobs j ON ji.job_id = j.id ORDER BY ji.created_at DESC")) {
                try (ResultSet rs = ps.executeQuery()) {
                    List<AdminInterestItem> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new AdminInterestItem(rs.getLong(1), rs.getString(2),
                                rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getString(6),
                                InterestType.valueOf(rs.getString(7)),
                                InterestStatus.valueOf(rs.getString(8)),
                                JdbcTimes.getDateTime(rs, "created_at")));
                    }
                    return list;
                }
            }
        });
    }
}