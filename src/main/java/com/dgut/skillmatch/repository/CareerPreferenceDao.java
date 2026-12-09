package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RemotePreference;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Optional;

/** 求职偏好 DAO(每学生一条,UPSERT)。 */
public class CareerPreferenceDao {
    private final ConnectionManager connectionManager;

    public CareerPreferenceDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public Optional<CareerPreference> findByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT student_id, preferred_category_id, preferred_city, salary_min, "
                            + "salary_max, employment_type, remote_preference, notes "
                            + "FROM career_preferences WHERE student_id = ?")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.<CareerPreference>empty();
                    }
                    CareerPreference pref = new CareerPreference(
                            rs.getLong("student_id"),
                            (Long) rs.getObject("preferred_category_id", Long.class),
                            rs.getString("preferred_city"),
                            (Integer) rs.getObject("salary_min", Integer.class),
                            (Integer) rs.getObject("salary_max", Integer.class),
                            EmploymentType.fromDb(rs.getString("employment_type")),
                            RemotePreference.fromDb(rs.getString("remote_preference")),
                            rs.getString("notes"));
                    return Optional.of(pref);
                }
            }
        });
    }

    public void upsert(Connection conn, CareerPreference pref) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO career_preferences (student_id, preferred_category_id, "
                        + "preferred_city, salary_min, salary_max, employment_type, "
                        + "remote_preference, notes) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE preferred_category_id = VALUES(preferred_category_id), "
                        + "preferred_city = VALUES(preferred_city), salary_min = VALUES(salary_min), "
                        + "salary_max = VALUES(salary_max), employment_type = VALUES(employment_type), "
                        + "remote_preference = VALUES(remote_preference), notes = VALUES(notes)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, pref.studentId());
            setNullableLong(ps, 2, pref.preferredCategoryId());
            ps.setString(3, pref.preferredCity());
            setNullableInt(ps, 4, pref.salaryMin());
            setNullableInt(ps, 5, pref.salaryMax());
            ps.setString(6, pref.employmentType() == null ? "BOTH" : pref.employmentType().name());
            ps.setString(7, pref.remotePreference() == null ? "ANY" : pref.remotePreference().name());
            ps.setString(8, pref.notes());
            ps.executeUpdate();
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

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }
}