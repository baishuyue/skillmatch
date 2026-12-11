package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.MatchLevel;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 匹配结果 DAO(批量写入 + 按运行读取,列表按 rank_no 展示序;
 * 历史行 rank_no 为 NULL 时退回 total_score DESC,口径见 P9 §3.1 #5)。
 */
public class MatchResultDao {
    private final ConnectionManager connectionManager;

    public MatchResultDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public void insertBatch(Connection conn, List<MatchResult> results) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO match_results (run_id, student_id, job_id, rank_no, total_score, "
                        + "skill_score, preference_score, background_score, experience_score, "
                        + "potential_score, confidence, match_level, strengths, gaps, explanation) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            for (MatchResult r : results) {
                ps.setLong(1, r.runId());
                ps.setLong(2, r.studentId());
                ps.setLong(3, r.jobId());
                if (r.rankNo() == null) {
                    ps.setNull(4, Types.INTEGER);
                } else {
                    ps.setInt(4, r.rankNo());
                }
                ps.setBigDecimal(5, r.totalScore());
                ps.setBigDecimal(6, r.skillScore());
                ps.setBigDecimal(7, r.preferenceScore());
                ps.setBigDecimal(8, r.backgroundScore());
                ps.setBigDecimal(9, r.experienceScore());
                ps.setBigDecimal(10, r.potentialScore());
                ps.setBigDecimal(11, r.confidence());
                ps.setString(12, r.matchLevel().name());
                ps.setString(13, r.strengthsJson());
                ps.setString(14, r.gapsJson());
                ps.setString(15, r.explanationJson());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** 一次运行的全部结果(按 rank_no 展示序;历史行 NULL 时退回分数排序)。 */
    public List<MatchDetail> listByRun(long runId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT mr.job_id, j.title, j.company_name, j.city, mr.total_score, "
                            + "mr.confidence, mr.match_level, mr.strengths, mr.gaps, mr.explanation "
                            + "FROM match_results mr JOIN jobs j ON mr.job_id = j.id "
                            + "WHERE mr.run_id = ? ORDER BY mr.rank_no IS NULL, mr.rank_no, "
                            + "mr.total_score DESC, mr.confidence DESC, "
                            + "j.published_at DESC, mr.job_id ASC")) {
                ps.setLong(1, runId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<MatchDetail> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(mapDetail(rs));
                    }
                    return list;
                }
            }
        });
    }

    public Optional<MatchDetail> findInRun(long runId, long jobId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT mr.job_id, j.title, j.company_name, j.city, mr.total_score, "
                            + "mr.confidence, mr.match_level, mr.strengths, mr.gaps, mr.explanation "
                            + "FROM match_results mr JOIN jobs j ON mr.job_id = j.id "
                            + "WHERE mr.run_id = ? AND mr.job_id = ?")) {
                ps.setLong(1, runId);
                ps.setLong(2, jobId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapDetail(rs)) : Optional.<MatchDetail>empty();
                }
            }
        });
    }

    /** 看板:最近一次运行的高匹配数(HIGH + GOOD)。 */
    public int countHighMatchesInLatestRun(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM match_results mr "
                            + "JOIN (SELECT id FROM recommendation_runs WHERE student_id = ? "
                            + "ORDER BY created_at DESC, id DESC LIMIT 1) latest ON mr.run_id = latest.id "
                            + "WHERE mr.match_level IN ('HIGH', 'GOOD')")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    /** 看板:最近一次运行的平均总分(无运行记录返回 null)。 */
    public BigDecimal avgTotalScoreInLatestRun(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT AVG(mr.total_score) FROM match_results mr "
                            + "JOIN (SELECT id FROM recommendation_runs WHERE student_id = ? "
                            + "ORDER BY created_at DESC, id DESC LIMIT 1) latest "
                            + "ON mr.run_id = latest.id")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getBigDecimal(1);
                }
            }
        });
    }

    /** 看板:全部匹配结果的平均总分(无数据返回 null)。 */
    public BigDecimal avgAllTotalScore() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT AVG(total_score) FROM match_results");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1);
            }
        });
    }

    private static MatchDetail mapDetail(ResultSet rs) throws SQLException {
        return new MatchDetail(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), null, rs.getBigDecimal(5), rs.getBigDecimal(6),
                MatchLevel.valueOf(rs.getString(7)), rs.getString(8), rs.getString(9),
                rs.getString(10), MatchInsights.fromExplanation(rs.getString(10)));
    }
}