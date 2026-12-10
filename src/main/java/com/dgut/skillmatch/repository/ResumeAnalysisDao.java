package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.util.JdbcTimes;
import com.dgut.skillmatch.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 简历诊断记录 DAO(P8-D 高级功能 §2.11):
 * 默认不保存原文——只存 resume_hash(原文 SHA-256)+ 脱敏文本 + 分数 + JSON 建议。
 * 学生可查看本人历史并删除本人记录(权限学生本人,老师只读,见 Service 层)。
 */
public class ResumeAnalysisDao {
    private final ConnectionManager connectionManager;

    public ResumeAnalysisDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 历史记录行(岗位已删或诊断时未选岗位时 title 为空)。 */
    public record ResumeAnalysisRow(long id, long userId, Long studentId, Long jobId,
                                    String jobTitle, double score,
                                    List<String> missingKeywords, List<String> suggestions,
                                    LocalDateTime createdAt) {
    }

    /** 插入一条诊断记录(与审计同事务),返回自增 id。 */
    public long insert(Connection conn, long userId, long studentId, Long jobId,
                       String resumeHash, String resumeTextRedacted, double score,
                       List<String> missingKeywords, List<String> suggestions)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO resume_analyses (user_id, student_id, job_id, resume_hash, "
                        + "resume_text_redacted, score, missing_keywords, suggestions) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setLong(2, studentId);
            if (jobId == null) {
                ps.setNull(3, Types.BIGINT);
            } else {
                ps.setLong(3, jobId);
            }
            ps.setString(4, resumeHash);
            ps.setString(5, resumeTextRedacted);
            ps.setBigDecimal(6, java.math.BigDecimal.valueOf(score));
            ps.setString(7, JsonUtils.toJson(missingKeywords));
            ps.setString(8, JsonUtils.toJson(suggestions));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** 某学生的诊断历史(最新在前,含已删岗位,标题取空)。 */
    public List<ResumeAnalysisRow> listByStudent(long studentId, int limit) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT ra.id, ra.user_id, ra.student_id, ra.job_id, "
                            + "COALESCE(j.title, '') AS job_title, ra.score, "
                            + "ra.missing_keywords, ra.suggestions, ra.created_at "
                            + "FROM resume_analyses ra LEFT JOIN jobs j ON ra.job_id = j.id "
                            + "WHERE ra.student_id = ? "
                            + "ORDER BY ra.created_at DESC, ra.id DESC LIMIT ?")) {
                ps.setLong(1, studentId);
                ps.setInt(2, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    List<ResumeAnalysisRow> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(row(rs));
                    }
                    return list;
                }
            }
        });
    }

    /** 按主键查一条(删除前校验归属用)。 */
    public Optional<ResumeAnalysisRow> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT ra.id, ra.user_id, ra.student_id, ra.job_id, "
                            + "COALESCE(j.title, '') AS job_title, ra.score, "
                            + "ra.missing_keywords, ra.suggestions, ra.created_at "
                            + "FROM resume_analyses ra LEFT JOIN jobs j ON ra.job_id = j.id "
                            + "WHERE ra.id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(row(rs)) : Optional.empty();
                }
            }
        });
    }

    /** 删除一条(归属校验在 Service 层,同事务)。 */
    public void delete(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM resume_analyses WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private static ResumeAnalysisRow row(ResultSet rs) throws SQLException {
        Long studentId = (Long) rs.getObject("student_id", Long.class);
        Long jobId = (Long) rs.getObject("job_id", Long.class);
        return new ResumeAnalysisRow(rs.getLong("id"), rs.getLong("user_id"),
                studentId, jobId, rs.getString("job_title"),
                rs.getBigDecimal("score").doubleValue(),
                readStrings(rs.getString("missing_keywords")),
                readStrings(rs.getString("suggestions")),
                JdbcTimes.getDateTime(rs, "created_at"));
    }

    private static List<String> readStrings(String json) {
        if (json == null || json.isBlank() || "null".equals(json)) {
            return List.of();
        }
        return JsonUtils.fromJson(json, new TypeReference<List<String>>() {
        });
    }
}