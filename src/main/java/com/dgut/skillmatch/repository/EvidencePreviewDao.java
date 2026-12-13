package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** E1 专用只读投影；只取发布岗位涉及的本人技能等级，不读取自由文本佐证或行为记录。 */
public final class EvidencePreviewDao {
    private final ConnectionManager manager;

    public EvidencePreviewDao(ConnectionManager manager) {
        this.manager = manager;
    }

    public record Snapshot(Map<Long, Integer> levels, List<Opening> jobs) {
        public Snapshot {
            levels = Map.copyOf(levels);
            jobs = List.copyOf(jobs);
        }
    }

    /** 单条 SELECT 保证同一时点的发布状态、要求和等级。无要求的岗位仍然保留；无档案的学生可按全未知浏览。 */
    public Snapshot forStudentUser(long userId) {
        String sql = """
                SELECT j.id, j.title, j.company_name, js.skill_id, k.name, js.importance,
                       js.min_level, js.weight, ss.level
                FROM users u LEFT JOIN students s ON s.user_id = u.id
                CROSS JOIN jobs j
                LEFT JOIN job_skills js ON js.job_id = j.id
                LEFT JOIN skills k ON k.id = js.skill_id
                LEFT JOIN student_skills ss ON ss.student_id = s.id AND ss.skill_id = js.skill_id
                WHERE u.id = ? AND u.role = 'STUDENT' AND u.status = 'ACTIVE' AND j.status = 'PUBLISHED'
                ORDER BY j.id, js.skill_id
                """;
        return manager.withConn(conn -> {
            Map<Long, Integer> levels = new HashMap<>();
            List<Opening> jobs = new ArrayList<>();
            try (var ps = conn.prepareStatement(sql)) {
                ps.setLong(1, userId);
                try (var rs = ps.executeQuery()) {
                    boolean more = rs.next();
                    while (more) {
                        long jobId = rs.getLong("id");
                        String title = rs.getString("title");
                        String company = rs.getString("company_name");
                        List<JobSkill> skills = new ArrayList<>();
                        do {
                            long skillId = rs.getLong("skill_id");
                            if (!rs.wasNull()) {
                                skills.add(new JobSkill(jobId, skillId, rs.getString("name"),
                                        RequirementType.fromDb(rs.getString("importance")),
                                        rs.getInt("min_level"), rs.getBigDecimal("weight")));
                                int level = rs.getInt("level");
                                if (!rs.wasNull()) {
                                    levels.put(skillId, level);
                                }
                            }
                            more = rs.next();
                        } while (more && rs.getLong("id") == jobId);
                        jobs.add(new Opening(jobId, title, company, skills));
                    }
                }
            }
            return new Snapshot(levels, jobs);
        });
    }
}
