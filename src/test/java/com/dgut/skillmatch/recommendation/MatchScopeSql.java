package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;

import static com.dgut.skillmatch.recommendation.MatchScope.*;

/** One consistent InnoDB read per call. Caller supplies an isolated, clean, autocommit test connection. */
final class MatchScopeSql {
    private MatchScopeSql() {}

    private static final String SQL = """
            WITH entitled AS (
                SELECT c.id, c.title, c.company_name, c.city, c.employment_type, c.work_mode,
                       r.source_key, HEX(r.grant_version) AS contract_id, r.review_ref AS release_ref,
                       r.approved_at_utc AS released, LOWER(HEX(r.content_sha256)) AS content_hash,
                       s.rights_ref, a.review_ref, a.approved_at_utc,
                       LOWER(HEX(a.requirements_sha256)) AS required_hash
                FROM catalog_public_jobs_v1 c
                JOIN catalog_job_releases_v1 r ON r.job_id = c.id
                JOIN m1a_rights s ON s.source_key = r.source_key AND s.grant_version = r.grant_version
                JOIN m1a_reviews a ON a.job_id = c.id AND a.source_key = r.source_key
                     AND a.grant_version = r.grant_version AND a.content_sha256 = r.content_sha256
                     AND a.public_review_ref = r.review_ref AND a.public_approved_at_utc = r.approved_at_utc
                WHERE s.state = 'ACTIVE' AND s.allow_match = 1 AND s.revoked_at_utc IS NULL
                  AND a.state = 'APPROVED' AND a.revoked_at_utc IS NULL
                  AND REGEXP_LIKE(s.rights_ref, '[^[:space:]]')
                  AND REGEXP_LIKE(a.review_ref, '[^[:space:]]')
                  AND s.valid_from_utc <= a.approved_at_utc AND r.approved_at_utc <= a.approved_at_utc
                  AND a.approved_at_utc <= UTC_TIMESTAMP(6)
                  AND UTC_TIMESTAMP(6) < s.rights_until_utc AND UTC_TIMESTAMP(6) < a.fresh_until_utc
            ), parts AS (
                SELECT 1 AS kind, e.id AS job_id, NULL AS child_id FROM entitled e
                UNION ALL
                SELECT 2, e.id, sk.skill_id FROM entitled e JOIN job_skills sk ON sk.job_id = e.id
                UNION ALL
                SELECT 3, e.id, mj.major_id FROM entitled e JOIN job_majors mj ON mj.job_id = e.id
            )
            SELECT UTC_TIMESTAMP(6) AS cutoff, COUNT(p.kind) OVER () AS expected,
                   p.kind, p.job_id, p.child_id, e.title, e.company_name, e.city, e.employment_type, e.work_mode,
                   e.source_key, e.contract_id, e.release_ref, e.released, e.content_hash,
                   e.rights_ref, e.review_ref, e.approved_at_utc, e.required_hash,
                   j.category_id, cat.name AS category_name, j.salary_min, j.salary_max, j.education_requirement,
                   j.graduation_year_min, j.graduation_year_max, j.published_at - INTERVAL 8 HOUR AS published_utc,
                   sk.importance, sk.min_level, sk.weight, s.name AS skill_name, s.status AS skill_status,
                   mj.requirement_type, m.name AS major_name, m.category AS major_category
            FROM (SELECT 1 AS tick) clock_row
            LEFT JOIN parts p ON TRUE
            LEFT JOIN entitled e ON p.kind = 1 AND e.id = p.job_id
            LEFT JOIN jobs j ON j.id = e.id
            LEFT JOIN job_categories cat ON cat.id = j.category_id
            LEFT JOIN job_skills sk ON p.kind = 2 AND sk.job_id = p.job_id AND sk.skill_id = p.child_id
            LEFT JOIN skills s ON s.id = sk.skill_id
            LEFT JOIN job_majors mj ON p.kind = 3 AND mj.job_id = p.job_id AND mj.major_id = p.child_id
            LEFT JOIN majors m ON m.id = mj.major_id
            """;

    static Snapshot read(Connection c) throws SQLException {
        int isolation = c.getTransactionIsolation();
        check(c.getAutoCommit() && (isolation == Connection.TRANSACTION_READ_COMMITTED
                || isolation == Connection.TRANSACTION_REPEATABLE_READ));
        try (var st = c.createStatement()) {
            st.setQueryTimeout(5);
            try (ResultSet rs = st.executeQuery(SQL)) {
                check(rs.next()); // even an empty scope has a clock row
                var utc = rs.getObject("cutoff", LocalDateTime.class);
                long expected = rs.getLong("expected");
                check(utc != null && !rs.wasNull() && expected >= 0);
                var heads = new ArrayList<Head>();
                var skills = new ArrayList<Skill>();
                var majors = new ArrayList<JobMajor>();
                long rows = 0;
                do {
                    check(utc.equals(rs.getObject("cutoff", LocalDateTime.class)));
                    long total = rs.getLong("expected");
                    check(!rs.wasNull() && total == expected);
                    int kind = rs.getInt("kind");
                    boolean noKind = rs.wasNull();
                    long id = rs.getLong("job_id");
                    boolean noId = rs.wasNull();
                    long child = rs.getLong("child_id");
                    boolean noChild = rs.wasNull();
                    rows++;
                    if (expected == 0) {
                        check(rows == 1 && noKind && noId && noChild);
                    } else {
                        check(rows <= expected && !noKind && !noId && id > 0);
                        switch (kind) {
                            case 1 -> {
                                check(noChild);
                                heads.add(head(id, rs));
                            }
                            case 2 -> {
                                check(!noChild && child > 0);
                                skills.add(new Skill(new JobSkill(id, child,
                                        rs.getString("skill_name"), RequirementType.valueOf(rs.getString("importance")),
                                        rs.getInt("min_level"), rs.getBigDecimal("weight")), rs.getString("skill_status")));
                            }
                            case 3 -> {
                                check(!noChild && child > 0);
                                majors.add(new JobMajor(id, child, rs.getString("major_name"),
                                        rs.getString("major_category"), RequirementType.valueOf(rs.getString("requirement_type"))));
                            }
                            default -> throw new SQLException("M1A_UNKNOWN_ROW");
                        }
                    }
                    // JDBC clears ResultSet warnings when next() moves to another row.
                    check(rs.getWarnings() == null);
                } while (rs.next());
                check(st.getWarnings() == null);
                return freeze(utc, expected, heads, skills, majors);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw new SQLException("M1A_INVALID_ROW", invalid);
            }
        }
    }

    private static Head head(long id, ResultSet rs) throws SQLException {
        var item = new CatalogPage.Item(id, rs.getString("title"), rs.getString("company_name"), rs.getString("city"),
                EmploymentType.valueOf(rs.getString("employment_type")), WorkMode.valueOf(rs.getString("work_mode")));
        var terms = new Terms(item, rs.getLong("category_id"), rs.getString("category_name"),
                rs.getObject("salary_min", Integer.class), rs.getObject("salary_max", Integer.class),
                rs.getString("education_requirement"), rs.getObject("graduation_year_min", Integer.class),
                rs.getObject("graduation_year_max", Integer.class), rs.getObject("published_utc", LocalDateTime.class));
        var proof = new Proof(rs.getString("source_key"), rs.getString("contract_id"),
                rs.getString("content_hash"), rs.getString("release_ref"), rs.getObject("released", LocalDateTime.class),
                rs.getString("rights_ref"), rs.getString("review_ref"), rs.getObject("approved_at_utc", LocalDateTime.class),
                rs.getString("required_hash"));
        return new Head(terms, proof);
    }
}
