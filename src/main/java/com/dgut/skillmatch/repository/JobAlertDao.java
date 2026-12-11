package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobAlert;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 岗位订阅 DAO(F-04)。insert/delete/updateEnabled 要求传入事务连接,
 * 与审计同事务落库;其余查询走连接池短连接。
 * 「新匹配岗位数」的匹配语义见 countNewMatches。
 */
public class JobAlertDao {
    private final ConnectionManager connectionManager;

    public JobAlertDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 新建订阅(enabled 默认 1,created_at 走库端默认),返回 id。 */
    public long insert(Connection conn, long userId, Long categoryId, String city,
                       Integer salaryMin, Integer salaryMax,
                       EmploymentType employmentType,
                       RemotePreference remotePreference) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO job_alerts (user_id, category_id, city, salary_min,"
                        + " salary_max, employment_type, remote_preference)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            setNullableLong(ps, 2, categoryId);
            ps.setString(3, city);
            setNullableInt(ps, 4, salaryMin);
            setNullableInt(ps, 5, salaryMax);
            ps.setString(6, employmentType == null ? null : employmentType.name());
            ps.setString(7, remotePreference == null ? RemotePreference.ANY.name()
                    : remotePreference.name());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /**
     * 同用户同条件查重(幂等保存):六个条件字段 NULL 安全(<=>)逐一相等。
     * 不比 enabled——停用过的订阅也算「已订阅」,保存时直接指向它。
     */
    public Optional<JobAlert> findSameConditions(Connection conn, long userId,
                                                   Long categoryId, String city,
                                                   Integer salaryMin, Integer salaryMax,
                                                   EmploymentType employmentType,
                                                   RemotePreference remotePreference)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, user_id, category_id, city, salary_min, salary_max,"
                        + " employment_type, remote_preference, enabled, created_at"
                        + " FROM job_alerts WHERE user_id = ?"
                        + " AND category_id <=> ? AND city <=> ? AND salary_min <=> ?"
                        + " AND salary_max <=> ? AND employment_type <=> ?"
                        + " AND remote_preference <=> ?")) {
            ps.setLong(1, userId);
            setNullableLong(ps, 2, categoryId);
            ps.setString(3, city);
            setNullableInt(ps, 4, salaryMin);
            setNullableInt(ps, 5, salaryMax);
            ps.setString(6, employmentType == null ? null : employmentType.name());
            ps.setString(7, remotePreference == null ? RemotePreference.ANY.name()
                    : remotePreference.name());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    /** 某用户的全部订阅(最新在前)。 */
    public List<JobAlert> listByUser(long userId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, user_id, category_id, city, salary_min, salary_max,"
                            + " employment_type, remote_preference, enabled, created_at"
                            + " FROM job_alerts WHERE user_id = ?"
                            + " ORDER BY created_at DESC, id DESC")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<JobAlert> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    public Optional<JobAlert> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, user_id, category_id, city, salary_min, salary_max,"
                            + " employment_type, remote_preference, enabled, created_at"
                            + " FROM job_alerts WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<JobAlert>empty();
                }
            }
        });
    }

    /** 取消订阅(整行删除,要求事务连接:与审计同事务)。 */
    public void delete(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM job_alerts WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 启用/停用订阅(要求事务连接)。 */
    public void updateEnabled(Connection conn, long id, boolean enabled) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE job_alerts SET enabled = ? WHERE id = ?")) {
            ps.setInt(1, enabled ? 1 : 0);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /**
     * 订阅的「新匹配岗位数」:自订阅时间起发布的已发布岗位里满足全部条件的数量。
     * 条件空值 = 不限;薪资按区间有交集(岗位侧空值不限);
     * 用工:岗位等于订阅类型或 BOTH(与岗位库筛选同语义);
     * 办公:订阅 ANY 不限,否则岗位 work_mode 与偏好同名。
     */
    public long countNewMatches(JobAlert alert) {
        StringBuilder where = new StringBuilder(
                " WHERE j.status = 'PUBLISHED' AND j.published_at IS NOT NULL"
                        + " AND j.published_at >= ?");
        List<Object> params = new ArrayList<>();
        params.add(Timestamp.valueOf(alert.createdAt()));
        if (alert.categoryId() != null) {
            where.append(" AND j.category_id = ?");
            params.add(alert.categoryId());
        }
        if (alert.city() != null && !alert.city().isBlank()) {
            where.append(" AND j.city = ?");
            params.add(alert.city());
        }
        if (alert.salaryMin() != null) {
            where.append(" AND (j.salary_max IS NULL OR j.salary_max >= ?)");
            params.add(alert.salaryMin());
        }
        if (alert.salaryMax() != null) {
            where.append(" AND (j.salary_min IS NULL OR j.salary_min <= ?)");
            params.add(alert.salaryMax());
        }
        if (alert.employmentType() != null) {
            where.append(" AND (j.employment_type = ? OR j.employment_type = 'BOTH')");
            params.add(alert.employmentType().name());
        }
        if (alert.remotePreference() != RemotePreference.ANY) {
            where.append(" AND j.work_mode = ?");
            params.add(alert.remotePreference().name());
        }
        String sql = "SELECT COUNT(*) FROM jobs j" + where;
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private static JobAlert map(ResultSet rs) throws SQLException {
        return new JobAlert(rs.getLong("id"), rs.getLong("user_id"),
                (Long) rs.getObject("category_id", Long.class),
                rs.getString("city"),
                (Integer) rs.getObject("salary_min", Integer.class),
                (Integer) rs.getObject("salary_max", Integer.class),
                EmploymentType.fromDb(rs.getString("employment_type")),
                RemotePreference.fromDb(rs.getString("remote_preference")),
                rs.getInt("enabled") == 1,
                JdbcTimes.getDateTime(rs, "created_at"));
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }
}