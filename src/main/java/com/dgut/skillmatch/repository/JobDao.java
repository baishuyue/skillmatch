package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.util.JdbcTimes;
import com.dgut.skillmatch.util.ValidationUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 岗位 DAO。
 * 搜索过滤:字段值全部走 PreparedStatement 参数;排序字段走白名单;
 * LIKE 关键字先做通配符转义(防注入绕过,4.2)。
 */
public class JobDao {
    private final ConnectionManager connectionManager;

    public JobDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 旧调用方遵循原文案检索契约，岗位库显式加入职责和技能词典。 */
    public enum KeywordScope { TEXT, TEXT_AND_REQUIREMENTS }

    /** 岗位搜索条件(值见字段说明)。 */
    public record JobSearch(String keyword, Long categoryId, String city,
                            String employmentType, String workMode,
                            String sortField, String sortDir, int page, int pageSize,
                            Integer salaryMin, Integer salaryMax, KeywordScope keywordScope) {
        public JobSearch {
            ValidationUtils.requireSalaryRange(salaryMin, salaryMax);
        }

        public JobSearch(String keyword, Long categoryId, String city, String employmentType,
                         String workMode, String sortField, String sortDir, int page, int pageSize) {
            this(keyword, categoryId, city, employmentType, workMode, sortField, sortDir,
                    page, pageSize, null, null, KeywordScope.TEXT);
        }

        public JobSearch atPage(int number, int size) {
            return new JobSearch(keyword, categoryId, city, employmentType, workMode,
                    sortField, sortDir, number, size, salaryMin, salaryMax, keywordScope);
        }
    }

    public Optional<Job> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, title, category_id, company_name, city, salary_min, salary_max, "
                            + "education_requirement, graduation_year_min, graduation_year_max, "
                            + "description, responsibilities, employment_type, work_mode, "
                            + "status, source, published_at FROM jobs WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapJob(rs)) : Optional.<Job>empty();
                }
            }
        });
    }

    /** 在调用方的写事务中读取当前状态；共享行锁允许其他学生并行读取，阻止归档抢在写入之前。 */
    public Optional<JobStatus> lockStatusForShare(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT status FROM jobs WHERE id = ? FOR SHARE")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(JobStatus.valueOf(rs.getString(1))) : Optional.empty();
            }
        }
    }

    /** 一次读取已发布岗位全量快照，保留原先按 id 降序的候选顺序。 */
    public List<Job> listPublishedForMatching() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, title, category_id, company_name, city, salary_min, salary_max, "
                            + "education_requirement, graduation_year_min, graduation_year_max, "
                            + "description, responsibilities, employment_type, work_mode, "
                            + "status, source, published_at FROM jobs "
                            + "WHERE status = 'PUBLISHED' ORDER BY id DESC");
                 ResultSet rs = ps.executeQuery()) {
                List<Job> jobs = new ArrayList<>();
                while (rs.next()) {
                    jobs.add(mapJob(rs));
                }
                return jobs;
            }
        });
    }

    public List<JobSummary> searchPublished(JobSearch search) {
        return searchInternal(search, true);
    }

    public int countPublished(JobSearch search) {
        return countInternal(search, true);
    }

    /** 管理端列表:全部状态(含 DRAFT/ARCHIVED)。 */
    public List<JobSummary> listAllForAdmin() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT j.id, j.title, c.name AS category_name, j.company_name, j.city, "
                            + "j.salary_min, j.salary_max, j.employment_type, j.work_mode, "
                            + "j.status, j.published_at, j.source "
                            + "FROM jobs j JOIN job_categories c ON j.category_id = c.id "
                            + "ORDER BY j.id DESC");
                 ResultSet rs = ps.executeQuery()) {
                List<JobSummary> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(mapSummary(rs));
                }
                return list;
            }
        });
    }

    public long insert(Connection conn, Job job) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO jobs (title, category_id, company_name, city, salary_min, salary_max, "
                        + "education_requirement, graduation_year_min, graduation_year_max, "
                        + "description, responsibilities, employment_type, work_mode, status, "
                        + "source, published_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, job.title());
            ps.setLong(2, job.categoryId());
            ps.setString(3, job.companyName());
            ps.setString(4, job.city());
            setNullableInt(ps, 5, job.salaryMin());
            setNullableInt(ps, 6, job.salaryMax());
            ps.setString(7, job.educationRequirement().name());
            setNullableInt(ps, 8, job.graduationYearMin());
            setNullableInt(ps, 9, job.graduationYearMax());
            ps.setString(10, job.description());
            ps.setString(11, job.responsibilities());
            ps.setString(12, job.employmentType().name());
            ps.setString(13, job.workMode().name());
            ps.setString(14, job.status().name());
            ps.setString(15, job.source());
            ps.setObject(16, job.publishedAt());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, Job job) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE jobs SET title = ?, category_id = ?, company_name = ?, city = ?, "
                        + "salary_min = ?, salary_max = ?, education_requirement = ?, "
                        + "graduation_year_min = ?, graduation_year_max = ?, description = ?, "
                        + "responsibilities = ?, employment_type = ?, work_mode = ? "
                        + "WHERE id = ?")) {
            ps.setString(1, job.title());
            ps.setLong(2, job.categoryId());
            ps.setString(3, job.companyName());
            ps.setString(4, job.city());
            setNullableInt(ps, 5, job.salaryMin());
            setNullableInt(ps, 6, job.salaryMax());
            ps.setString(7, job.educationRequirement().name());
            setNullableInt(ps, 8, job.graduationYearMin());
            setNullableInt(ps, 9, job.graduationYearMax());
            ps.setString(10, job.description());
            ps.setString(11, job.responsibilities());
            ps.setString(12, job.employmentType().name());
            ps.setString(13, job.workMode().name());
            ps.setLong(14, job.id());
            ps.executeUpdate();
        }
    }

    /** 状态迁移(DRAFT→PUBLISHED 时写入 published_at)。 */
    public void updateStatus(Connection conn, long jobId, JobStatus status,
                             LocalDateTime publishedAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE jobs SET status = ?, published_at = ? WHERE id = ?")) {
            ps.setString(1, status.name());
            ps.setObject(2, publishedAt);
            ps.setLong(3, jobId);
            ps.executeUpdate();
        }
    }

    public void delete(Connection conn, long jobId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM jobs WHERE id = ?")) {
            ps.setLong(1, jobId);
            ps.executeUpdate();
        }
    }

    /** 看板:各状态岗位数。 */
    public Map<JobStatus, Integer> countByStatus() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT status, COUNT(*) FROM jobs GROUP BY status");
                 ResultSet rs = ps.executeQuery()) {
                Map<JobStatus, Integer> counts = new java.util.EnumMap<>(JobStatus.class);
                while (rs.next()) {
                    counts.put(JobStatus.valueOf(rs.getString(1)), rs.getInt(2));
                }
                return counts;
            }
        });
    }

    /** 看板:已发布岗位按类别的数量(E.19 岗位需求)。 */
    public record CategoryDemand(String categoryName, int count) {
    }

    public List<CategoryDemand> countPublishedByCategory() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT c.name, COUNT(*) FROM jobs j "
                            + "JOIN job_categories c ON j.category_id = c.id "
                            + "WHERE j.status = 'PUBLISHED' GROUP BY c.name "
                            + "ORDER BY COUNT(*) DESC, c.name ASC");
                 ResultSet rs = ps.executeQuery()) {
                List<CategoryDemand> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new CategoryDemand(rs.getString(1), rs.getInt(2)));
                }
                return list;
            }
        });
    }

    // ------------------------------------------------------------ 内部实现

    private List<JobSummary> searchInternal(JobSearch search, boolean publishedOnly) {
        WhereClause where = buildWhere(search, publishedOnly);
        String sortColumn = ValidationUtils.safeSortField(search.sortField());
        String sortDirection = ValidationUtils.safeSortDirection(search.sortDir());
        // 按起薪排序时，无明确起薪（包括面议）统一放在末尾，不按 0 元参与比较。
        String missingLast = "salary_min".equals(sortColumn) ? "j.salary_min IS NULL, " : "";
        int offset = Math.max(0, (search.page() - 1) * search.pageSize());
        String sql = "SELECT j.id, j.title, c.name AS category_name, j.company_name, j.city, "
                + "j.salary_min, j.salary_max, j.employment_type, j.work_mode, j.status, "
                + "j.published_at, j.source FROM jobs j JOIN job_categories c ON j.category_id = c.id "
                + where.sql() + " ORDER BY " + missingLast + "j." + sortColumn + " " + sortDirection
                + ", j.id DESC LIMIT ? OFFSET ?";
        List<Object> params = new ArrayList<>(where.params());
        params.add(Math.max(1, search.pageSize()));
        params.add(offset);
        String finalSql = sql;
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(finalSql)) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobSummary> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(mapSummary(rs));
                    }
                    return list;
                }
            }
        });
    }

    private int countInternal(JobSearch search, boolean publishedOnly) {
        WhereClause where = buildWhere(search, publishedOnly);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM jobs j JOIN job_categories c ON j.category_id = c.id "
                            + where.sql())) {
                for (int i = 0; i < where.params().size(); i++) {
                    ps.setObject(i + 1, where.params().get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    private WhereClause buildWhere(JobSearch search, boolean publishedOnly) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (publishedOnly) {
            where.append(" AND j.status = 'PUBLISHED'");
        }
        if (search.categoryId() != null) {
            where.append(" AND j.category_id = ?");
            params.add(search.categoryId());
        }
        if (search.city() != null && !search.city().isBlank()) {
            where.append(" AND j.city = ?");
            params.add(search.city().trim());
        }
        // 与 JobAlertDao.countNewMatches 同口径：闭区间相交，未知边界不排除。
        if (search.salaryMin() != null) {
            where.append(" AND (j.salary_max IS NULL OR j.salary_max >= ?)");
            params.add(search.salaryMin());
        }
        if (search.salaryMax() != null) {
            where.append(" AND (j.salary_min IS NULL OR j.salary_min <= ?)");
            params.add(search.salaryMax());
        }
        if (search.employmentType() != null && !search.employmentType().isBlank()) {
            where.append(" AND (j.employment_type = ? OR j.employment_type = 'BOTH')");
            params.add(search.employmentType().trim().toUpperCase());
        }
        if (search.workMode() != null && !search.workMode().isBlank()) {
            where.append(" AND j.work_mode = ?");
            params.add(search.workMode().trim().toUpperCase());
        }
        if (search.keyword() != null && !search.keyword().isBlank()) {
            String keyword = search.keyword().trim();
            String like = "%" + ValidationUtils.escapeLike(keyword) + "%";
            where.append(" AND (j.title LIKE ? ESCAPE '\\\\' OR j.company_name LIKE ? ESCAPE '\\\\' "
                    + "OR j.description LIKE ? ESCAPE '\\\\'");
            params.add(like);
            params.add(like);
            params.add(like);
            if (search.keywordScope() == KeywordScope.TEXT_AND_REQUIREMENTS) {
                // 技能按名称精确匹配。EXISTS 避免一岗多技能重复分页。
                where.append(" OR j.responsibilities LIKE ? ESCAPE '\\\\' "
                        + "OR EXISTS (SELECT 1 FROM job_skills js JOIN skills k ON k.id = js.skill_id "
                        + "WHERE js.job_id = j.id AND k.name = ?)");
                params.add(like);
                params.add(keyword);
            }
            where.append(")");
        }
        return new WhereClause(where.toString(), params);
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static Job mapJob(ResultSet rs) throws SQLException {
        return new Job(rs.getLong("id"), rs.getString("title"), rs.getLong("category_id"),
                rs.getString("company_name"), rs.getString("city"),
                (Integer) rs.getObject("salary_min", Integer.class),
                (Integer) rs.getObject("salary_max", Integer.class),
                com.dgut.skillmatch.model.EducationRequirement.fromDb(
                        rs.getString("education_requirement")),
                (Integer) rs.getObject("graduation_year_min", Integer.class),
                (Integer) rs.getObject("graduation_year_max", Integer.class),
                rs.getString("description"), rs.getString("responsibilities"),
                EmploymentType.fromDb(rs.getString("employment_type")),
                WorkMode.fromDb(rs.getString("work_mode")),
                JobStatus.fromDb(rs.getString("status")),
                rs.getString("source"),
                JdbcTimes.getDateTime(rs, "published_at"));
    }

    private static JobSummary mapSummary(ResultSet rs) throws SQLException {
        return new JobSummary(rs.getLong("id"), rs.getString("title"),
                rs.getString("category_name"), rs.getString("company_name"),
                rs.getString("city"),
                (Integer) rs.getObject("salary_min", Integer.class),
                (Integer) rs.getObject("salary_max", Integer.class),
                EmploymentType.fromDb(rs.getString("employment_type")),
                WorkMode.fromDb(rs.getString("work_mode")),
                JobStatus.fromDb(rs.getString("status")),
                JdbcTimes.getDateTime(rs, "published_at"), Job.isSeeded(rs.getString("source")));
    }

    private record WhereClause(String sql, List<Object> params) {
    }
}