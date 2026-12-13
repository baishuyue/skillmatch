package com.dgut.skillmatch.database;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.util.JdbcTimes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BusinessTimeIntegrationTest {
    @BeforeAll
    static void prepare() {
        DbFixture.ensureReady();
    }

    @Test
    void dateTimeIsWallTimeEvenInDaylightSavingGaps() {
        // 这个时刻在美国太平洋时区不存在,但在北京时间合法。测试 JVM 无须切换默认时区。
        LocalDateTime wallTime = LocalDateTime.of(2026, 3, 8, 2, 30);
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            String sql = "SELECT @@session.time_zone, CAST(? AS DATETIME) AS dt,"
                    + " CAST(NULL AS DATETIME) AS dt_null, CAST(? AS DATE) AS day_value";
            try (var ps = conn.prepareStatement(sql)) {
                ps.setObject(1, wallTime);
                ps.setObject(2, wallTime.toLocalDate());
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals("+08:00", rs.getString(1));
                    assertEquals(wallTime, JdbcTimes.getDateTime(rs, "dt"));
                    assertEquals(wallTime.toLocalDate(), JdbcTimes.getDate(rs, "day_value"));
                    assertNull(JdbcTimes.getDateTime(rs, "dt_null"));
                }
            }
        });
    }

    @Test
    void quotaIncludesMidnightButExcludesNextDay() {
        long userId = DbFixture.insertTestUser("t-timewindow", Role.STUDENT, "日界测试");
        try {
            DbFixture.manager().withConn(conn -> {
                DbFixture.guard(conn);
                try (var ps = conn.prepareStatement(
                        "INSERT INTO llm_logs (user_id, scene, status, created_at) VALUES "
                                + "(?, 'SELF', 'SUCCESS', CURDATE() - INTERVAL 1 SECOND),"
                                + "(?, 'SELF', 'SUCCESS', CURDATE()),"
                                + "(?, 'SELF', 'SUCCESS', CURDATE() + INTERVAL 1 DAY)")) {
                    for (int i = 1; i <= 3; i++) ps.setLong(i, userId);
                    ps.executeUpdate();
                }
            });
            assertEquals(1, new LlmLogDao(DbFixture.manager()).countTodayByUser(userId));
        } finally {
            DbFixture.wipeTestRows();
        }
    }
}
