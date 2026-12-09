package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.RequirementType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 岗位专业要求 DAO。 */
public class JobMajorDao {
    private final ConnectionManager connectionManager;

    public JobMajorDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 岗位专业要求(含专业名与类别,专业匹配判断用)。 */
    public List<JobMajor> listByJob(long jobId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT jm.job_id, jm.major_id, m.name AS major_name, m.category AS major_category, "
                            + "jm.requirement_type FROM job_majors jm "
                            + "JOIN majors m ON jm.major_id = m.id WHERE jm.job_id = ?")) {
                ps.setLong(1, jobId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobMajor> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new JobMajor(rs.getLong(1), rs.getLong(2), rs.getString(3),
                                rs.getString(4), RequirementType.fromDb(rs.getString(5))));
                    }
                    return list;
                }
            }
        });
    }

    /** 批量取多个岗位的专业要求(推荐引擎用)。 */
    public List<JobMajor> listByJobIds(List<Long> jobIds) {
        if (jobIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(jobIds.size(), "?"));
        String sql = "SELECT jm.job_id, jm.major_id, m.name AS major_name, "
                + "m.category AS major_category, jm.requirement_type FROM job_majors jm "
                + "JOIN majors m ON jm.major_id = m.id WHERE jm.job_id IN (" + placeholders + ")";
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < jobIds.size(); i++) {
                    ps.setLong(i + 1, jobIds.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobMajor> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new JobMajor(rs.getLong(1), rs.getLong(2), rs.getString(3),
                                rs.getString(4), RequirementType.fromDb(rs.getString(5))));
                    }
                    return list;
                }
            }
        });
    }

    /** 全量替换(编辑岗位用,同一事务)。 */
    public void replaceAll(Connection conn, long jobId, List<JobMajor> majors)
            throws java.sql.SQLException {
        try (PreparedStatement del = conn.prepareStatement("DELETE FROM job_majors WHERE job_id = ?");
             PreparedStatement ins = conn.prepareStatement(
                     "INSERT INTO job_majors (job_id, major_id, requirement_type) VALUES (?, ?, ?)")) {
            del.setLong(1, jobId);
            del.executeUpdate();
            for (JobMajor jm : majors) {
                ins.setLong(1, jobId);
                ins.setLong(2, jm.majorId());
                ins.setString(3, jm.requirementType().name());
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }
}