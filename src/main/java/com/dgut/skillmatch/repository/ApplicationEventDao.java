package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.ApplicationEvent;
import com.dgut.skillmatch.model.ApplicationStage;
import com.dgut.skillmatch.model.JobStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 按个人读取，以事件号取各岗位最新一条。仅历史页读取同一岗位的旧备注。 */
public final class ApplicationEventDao {
    private final ConnectionManager manager;

    private static final String SELECT = """
            SELECT e.id, e.job_id, j.title, j.company_name, j.city, j.status,
                   e.stage, e.follow_up_on, e.note, e.created_at
              FROM application_events e JOIN jobs j ON j.id = e.job_id
            """;

    public ApplicationEventDao(ConnectionManager manager) {
        this.manager = manager;
    }

    public List<ApplicationEvent> board(long studentId) {
        return manager.withConn(conn -> {
            String sql = SELECT + """
                    JOIN (SELECT MAX(id) AS latest FROM application_events
                           WHERE student_id = ? GROUP BY job_id) t ON e.id = t.latest
                    ORDER BY e.stage IN ('ACCEPTED', 'ENDED'),
                             e.follow_up_on IS NULL, e.follow_up_on, e.id DESC
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, studentId);
                return readList(ps);
            }
        });
    }

    public long dueCount(long studentId, LocalDate today) {
        return manager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT COUNT(*) FROM application_events e
                    JOIN (SELECT MAX(id) AS latest FROM application_events
                           WHERE student_id = ? GROUP BY job_id) t ON e.id = t.latest
                    WHERE e.follow_up_on <= ? AND e.stage NOT IN ('ACCEPTED', 'ENDED')
                    """)) {
                ps.setLong(1, studentId);
                ps.setObject(2, today);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    public List<ApplicationEvent> history(long studentId, long jobId) {
        return manager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(SELECT + """
                    WHERE e.student_id = ? AND e.job_id = ? ORDER BY e.id DESC LIMIT 50
                    """)) {
                ps.setLong(1, studentId);
                ps.setLong(2, jobId);
                return readList(ps);
            }
        });
    }

    /** 同一学生的首条记录也要串行；只锁已有学生行，不锁整份岗位或空索引间隙。 */
    public boolean lockOwner(Connection conn, long studentId, long userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM students WHERE id = ? AND user_id = ? FOR UPDATE")) {
            ps.setLong(1, studentId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** 首次登记只允许仍在招聘的岗位。共享锁保持到写入提交，避免与归档竞态。 */
    public boolean published(Connection conn, long jobId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status FROM jobs WHERE id = ? LOCK IN SHARE MODE")) {
            ps.setLong(1, jobId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && JobStatus.PUBLISHED.name().equals(rs.getString(1));
            }
        }
    }

    /** 在取得学生锁后读当前版本；调用方在此之前尚未建立普通读快照。 */
    public Optional<ApplicationEvent> latest(Connection conn, long studentId, long jobId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT + """
                WHERE e.student_id = ? AND e.job_id = ? ORDER BY e.id DESC LIMIT 1
                """)) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            return readList(ps).stream().findFirst();
        }
    }

    public void append(Connection conn, long studentId, long jobId, ApplicationStage stage,
                       LocalDate followUpOn, String note) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO application_events (student_id, job_id, stage, follow_up_on, note)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.setString(3, stage.name());
            if (followUpOn == null) {
                ps.setNull(4, Types.DATE);
            } else {
                ps.setObject(4, followUpOn);
            }
            ps.setString(5, note);
            ps.executeUpdate();
        }
    }

    public void deleteAllForJob(Connection conn, long studentId, long jobId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM application_events WHERE student_id = ? AND job_id = ?")) {
            ps.setLong(1, studentId);
            ps.setLong(2, jobId);
            ps.executeUpdate();
        }
    }

    private static List<ApplicationEvent> readList(PreparedStatement ps) throws SQLException {
        List<ApplicationEvent> items = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                items.add(new ApplicationEvent(rs.getLong("id"), rs.getLong("job_id"),
                        rs.getString("title"), rs.getString("company_name"), rs.getString("city"),
                        JobStatus.fromDb(rs.getString("status")),
                        ApplicationStage.valueOf(rs.getString("stage")),
                        rs.getObject("follow_up_on", LocalDate.class), rs.getString("note"),
                        rs.getObject("created_at", LocalDateTime.class)));
            }
        }
        return List.copyOf(items);
    }
}
