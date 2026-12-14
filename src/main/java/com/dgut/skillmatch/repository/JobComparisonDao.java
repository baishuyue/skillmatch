package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 一个普通 SELECT 同时读取 1–3 个在招岗位和本人的自评。不会拼接不同时点的画像。 */
public final class JobComparisonDao {
    private final ConnectionManager db;

    public JobComparisonDao(ConnectionManager db) {
        this.db = db;
    }

    public record Profile(boolean present, EducationLevel education, Integer graduationYear,
                          String preferredCity) {}

    public record Listing(long id, String title, String company, String city,
                          Integer salaryMin, Integer salaryMax, EmploymentType employment, WorkMode mode,
                          EducationRequirement education, Integer firstYear, Integer lastYear) {}

    public record Requirement(long skillId, String name, RequirementType type,
                              int threshold, Integer selfRating) {}

    public record Snapshot(Profile profile, Map<Long, Listing> jobs, Map<Long, List<Requirement>> skills,
                           Set<Long> verifyMajor) {}

    // LEFT JOIN 保留「还没有档案」和「没有技能要求」；岗位不存在时也能区分账号权限。
    private static final String READ = """
            SELECT p.id AS profile_id, p.education_level, p.graduation_year, pref.preferred_city,
                   j.id AS job_id, j.title, j.company_name, j.city, j.salary_min, j.salary_max,
                   j.employment_type, j.work_mode, j.education_requirement,
                   j.graduation_year_min, j.graduation_year_max,
                   EXISTS (SELECT 1 FROM job_majors m
                            WHERE m.job_id=j.id AND m.requirement_type='REQUIRED')
                   AND NOT EXISTS (SELECT 1 FROM job_majors m
                                    WHERE m.job_id=j.id AND m.requirement_type='REQUIRED'
                                      AND m.major_id=p.major_id) AS verify_major,
                   r.skill_id, k.name AS skill_name, r.importance, r.min_level, s.level AS self_rating
            FROM users u
            LEFT JOIN students p ON p.user_id = u.id
            LEFT JOIN career_preferences pref ON pref.student_id = p.id
            LEFT JOIN jobs j ON j.id IN (%s) AND j.status = 'PUBLISHED'
            LEFT JOIN job_skills r ON r.job_id = j.id
            LEFT JOIN skills k ON k.id = r.skill_id
            LEFT JOIN student_skills s ON s.student_id = p.id AND s.skill_id = r.skill_id
            WHERE u.id = ? AND u.role = 'STUDENT' AND u.status = 'ACTIVE'
            ORDER BY j.id, r.importance, r.skill_id
            """;

    public Optional<Snapshot> read(long userId, List<Long> jobIds) {
        if (jobIds.isEmpty() || jobIds.size() > 3) {
            throw new IllegalArgumentException("读取岗位数量应为 1–3");
        }
        String sql = READ.formatted(String.join(",", Collections.nCopies(jobIds.size(), "?")));
        return db.withConn(conn -> {
            try (var ps = conn.prepareStatement(sql)) {
                int i = 1;
                for (long jobId : jobIds) {
                    ps.setLong(i++, jobId);
                }
                ps.setLong(i, userId);
                try (var rows = ps.executeQuery()) {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    var profile = new Profile(rows.getObject("profile_id") != null,
                            EducationLevel.fromDb(rows.getString("education_level")),
                            rows.getObject("graduation_year", Integer.class), rows.getString("preferred_city"));
                    Map<Long, Listing> listings = new HashMap<>();
                    Map<Long, List<Requirement>> skills = new HashMap<>();
                    Set<Long> verifyMajor = new HashSet<>();
                    do {
                        long id = rows.getLong("job_id");
                        if (rows.wasNull()) {
                            continue;
                        }
                        if (!listings.containsKey(id)) {
                            listings.put(id, listing(rows, id));
                            if (rows.getBoolean("verify_major")) verifyMajor.add(id);
                        }
                        long skillId = rows.getLong("skill_id");
                        if (!rows.wasNull()) {
                            skills.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new Requirement(
                                    skillId, rows.getString("skill_name"),
                                    RequirementType.fromDb(rows.getString("importance")),
                                    rows.getInt("min_level"), rows.getObject("self_rating", Integer.class)));
                        }
                    } while (rows.next());
                    return Optional.of(new Snapshot(profile, listings, skills, Set.copyOf(verifyMajor)));
                }
            }
        });
    }

    private static Listing listing(ResultSet rs, long id) throws SQLException {
        return new Listing(id, rs.getString("title"), rs.getString("company_name"), rs.getString("city"),
                rs.getObject("salary_min", Integer.class), rs.getObject("salary_max", Integer.class),
                EmploymentType.fromDb(rs.getString("employment_type")), WorkMode.fromDb(rs.getString("work_mode")),
                EducationRequirement.fromDb(rs.getString("education_requirement")),
                rs.getObject("graduation_year_min", Integer.class), rs.getObject("graduation_year_max", Integer.class));
    }
}
