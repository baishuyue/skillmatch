package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 推荐运行 DAO。 */
public class RecommendationRunDao {
    private final ConnectionManager connectionManager;

    public RecommendationRunDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public long insert(Connection conn, RecommendationRun run) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO recommendation_runs (student_id, algorithm_version, profile_hash, "
                        + "candidate_count, top_n) VALUES (?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, run.studentId());
            ps.setString(2, run.algorithmVersion());
            ps.setString(3, run.profileHash());
            ps.setInt(4, run.candidateCount());
            ps.setInt(5, run.topN());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public Optional<RecommendationRun> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, algorithm_version, profile_hash, candidate_count, "
                            + "top_n, created_at FROM recommendation_runs WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next()
                            ? Optional.of(new RecommendationRun(rs.getLong("id"),
                            rs.getLong("student_id"), rs.getString("algorithm_version"),
                            rs.getString("profile_hash"), rs.getInt("candidate_count"),
                            rs.getInt("top_n"), JdbcTimes.getDateTime(rs, "created_at")))
                            : Optional.<RecommendationRun>empty();
                }
            }
        });
    }

    public List<RecommendationRun> listByStudent(long studentId, int limit) {
        String sql = "SELECT id, student_id, algorithm_version, profile_hash, candidate_count, "
                + "top_n, created_at FROM recommendation_runs WHERE student_id = ? "
                + "ORDER BY created_at DESC, id DESC LIMIT ?";
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, studentId);
                ps.setInt(2, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    List<RecommendationRun> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new RecommendationRun(rs.getLong("id"),
                                rs.getLong("student_id"), rs.getString("algorithm_version"),
                                rs.getString("profile_hash"), rs.getInt("candidate_count"),
                                rs.getInt("top_n"), JdbcTimes.getDateTime(rs, "created_at")));
                    }
                    return list;
                }
            }
        });
    }

    public int countByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM recommendation_runs WHERE student_id = ?")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    /** 看板:推荐运行总次数(E.19)。 */
    public int countAll() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM recommendation_runs")) {
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }
}