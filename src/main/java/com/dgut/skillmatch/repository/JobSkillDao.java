package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 岗位技能要求 DAO(编辑岗位时整体替换)。 */
public class JobSkillDao {
    private final ConnectionManager connectionManager;

    public JobSkillDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 岗位技能要求(含技能名)。 */
    public List<JobSkill> listByJob(long jobId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT js.job_id, js.skill_id, k.name AS skill_name, js.importance, "
                            + "js.min_level, js.weight "
                            + "FROM job_skills js JOIN skills k ON js.skill_id = k.id "
                            + "WHERE js.job_id = ? ORDER BY js.importance DESC, js.weight DESC")) {
                ps.setLong(1, jobId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobSkill> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new JobSkill(rs.getLong(1), rs.getLong(2), rs.getString(3),
                                RequirementType.fromDb(rs.getString(4)),
                                rs.getInt("min_level"), rs.getBigDecimal("weight")));
                    }
                    return list;
                }
            }
        });
    }

    /** 全量替换岗位的技能要求(先删后插,同一事务)。 */
    public void replaceAll(Connection conn, long jobId, List<JobSkill> skills) throws SQLException {
        try (PreparedStatement del = conn.prepareStatement(
                "DELETE FROM job_skills WHERE job_id = ?");
             PreparedStatement ins = conn.prepareStatement(
                     "INSERT INTO job_skills (job_id, skill_id, importance, min_level, weight) "
                             + "VALUES (?, ?, ?, ?, ?)")) {
            del.setLong(1, jobId);
            del.executeUpdate();
            for (JobSkill js : skills) {
                ins.setLong(1, jobId);
                ins.setLong(2, js.skillId());
                ins.setString(3, js.importance().name());
                ins.setInt(4, js.minLevel());
                ins.setBigDecimal(5, js.weight() == null ? BigDecimal.ONE : js.weight());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }

    /** 批量取多个岗位的技能要求(推荐引擎一次取全部候选)。 */
    public List<JobSkill> listByJobIds(List<Long> jobIds) {
        if (jobIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(jobIds.size(), "?"));
        String sql = "SELECT js.job_id, js.skill_id, k.name AS skill_name, js.importance, "
                + "js.min_level, js.weight FROM job_skills js JOIN skills k ON js.skill_id = k.id "
                + "WHERE js.job_id IN (" + placeholders + ") ORDER BY js.weight DESC";
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < jobIds.size(); i++) {
                    ps.setLong(i + 1, jobIds.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobSkill> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new JobSkill(rs.getLong(1), rs.getLong(2), rs.getString(3),
                                RequirementType.fromDb(rs.getString(4)),
                                rs.getInt("min_level"), rs.getBigDecimal("weight")));
                    }
                    return list;
                }
            }
        });
    }
}