package com.dgut.skillmatch.recommendation;

import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JDBC reader controls only; real SQL evaluation is a separate isolated MySQL check. */
class MatchScopeSqlTest {
    private static final LocalDateTime PUBLISHED = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime CUTOFF = PUBLISHED.plusDays(60);

    @Test
    void acceptsASingleEmptyClockRowAndValidUnorderedHeadAndChildren() throws SQLException {
        var empty = read(onlyClock());
        assertEquals(CUTOFF, empty.utc());
        assertTrue(empty.members().isEmpty());
        var valid = read(mixedRows());
        assertEquals(CUTOFF, valid.utc());
        assertEquals(List.of(11L, 12L), valid.members().get(101L).opening().skills().stream()
                .map(skill -> skill.skillId()).toList());
        assertEquals(List.of(21L, 22L), valid.members().get(101L).majors().stream()
                .map(major -> major.majorId()).toList());
    }

    @Test
    void rejectsWarningOnAnyRowBeforeMovingCursor() {
        for (int index : List.of(0, 2, 4)) {
            var rs = new Rows(mixedRows());
            rs.warnOn = index;
            assertIncomplete(rs);
        }
        var empty = new Rows(onlyClock());
        empty.warnOn = 0;
        assertIncomplete(empty);
    }

    @Test
    void rejectsStatementWarning() {
        var rs = new Rows(mixedRows());
        rs.warnOnStatement = true;
        assertIncomplete(rs);
    }

    @Test
    void rejectsMultipleOrPopulatedClockRows() {
        var clock = onlyClock().getFirst();
        assertIncomplete(new Rows(List.of(clock, clock)));
        for (String nonNull : List.of("kind", "job_id", "child_id")) {
            var invalid = onlyClock();
            invalid.getFirst().put(nonNull, 0); // SQL NULL must not be accepted as numeric zero.
            assertIncomplete(new Rows(invalid));
        }
    }

    @Test
    void rejectsMixedOrMissingClockAndCount() {
        for (var change : List.of(Map.entry("cutoff", CUTOFF.plusSeconds(1)), Map.entry("expected", 99L))) {
            var rs = mixedRows();
            rs.get(2).put(change.getKey(), change.getValue());
            assertIncomplete(new Rows(rs));
        }
        for (String field : List.of("cutoff", "expected")) {
            for (int position : List.of(0, 2)) {
                var rs = mixedRows();
                rs.get(position).remove(field);
                assertIncomplete(new Rows(rs));
            }
        }
        assertIncomplete(new Rows(List.of()));
        var truncated = mixedRows();
        truncated.removeLast();
        assertIncomplete(new Rows(truncated));
    }

    @Test
    void rejectsWrongHeadAndChildIdsForAllKinds() {
        var headHasChild = mixedRows();
        headHasChild.get(1).put("child_id", 11L);
        assertIncomplete(new Rows(headHasChild));
        for (int rowIndex : List.of(0, 1, 2)) { // skill, head, major
            var noHeadId = mixedRows();
            noHeadId.get(rowIndex).remove("job_id");
            assertIncomplete(new Rows(noHeadId));
        }
        for (int rowIndex : List.of(0, 2)) {
            var noChild = mixedRows();
            noChild.get(rowIndex).remove("child_id");
            assertIncomplete(new Rows(noChild));
            var zeroChild = mixedRows();
            zeroChild.get(rowIndex).put("child_id", 0);
            assertIncomplete(new Rows(zeroChild));
        }
    }

    private static MatchScope.Snapshot read(List<Map<String, Object>> rows) throws SQLException {
        return MatchScopeSql.read(new Rows(rows).connection());
    }

    private static void assertIncomplete(Rows rows) {
        var failure = assertThrows(SQLException.class, () -> MatchScopeSql.read(rows.connection()));
        assertEquals("M1A_INCOMPLETE", failure.getMessage());
    }

    private static List<Map<String, Object>> onlyClock() {
        return List.of(new HashMap<>(Map.of("cutoff", CUTOFF, "expected", 0L)));
    }

    private static List<Map<String, Object>> mixedRows() {
        var rows = new ArrayList<>(List.of(
                Map.<String, Object>of("kind", 2, "child_id", 12L, "skill_name", "Y", "min_level", 2,
                        "weight", BigDecimal.ONE, "importance", "REQUIRED", "skill_status", "ACTIVE"),
                Map.<String, Object>ofEntries(
                        Map.entry("kind", 1), Map.entry("title", "合成岗位A"), Map.entry("company_name", "合成单位"),
                        Map.entry("city", "东莞"), Map.entry("employment_type", "INTERNSHIP"),
                        Map.entry("work_mode", "ONSITE"), Map.entry("category_id", 41L), Map.entry("category_name", "开发"),
                        Map.entry("salary_min", 3000), Map.entry("education_requirement", "ANY"),
                        Map.entry("graduation_year_max", 2027), Map.entry("published_utc", PUBLISHED),
                        Map.entry("source_key", "fixture-m1a"), Map.entry("contract_id", "0102030405060708090A0B0C0D0E0F10"),
                        Map.entry("content_hash", "79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e"),
                        Map.entry("release_ref", "public-A"), Map.entry("released", PUBLISHED.plusDays(2)),
                        Map.entry("rights_ref", "matching-only"), Map.entry("review_ref", "match-A"),
                        Map.entry("approved_at_utc", PUBLISHED.plusDays(3)),
                        Map.entry("required_hash", "b7852bd46a26e53a763010d2ffcd38cce97a56b962a6261dfa6805b69d6c2678")),
                Map.<String, Object>of("kind", 3, "child_id", 22L, "major_name", "专业乙",
                        "major_category", "理工", "requirement_type", "PREFERRED"),
                Map.<String, Object>of("kind", 2, "child_id", 11L, "skill_name", "X", "min_level", 2,
                        "weight", BigDecimal.ONE, "importance", "REQUIRED", "skill_status", "ACTIVE"),
                Map.<String, Object>of("kind", 3, "child_id", 21L, "major_name", "专业甲",
                        "major_category", "理工", "requirement_type", "REQUIRED")));
        rows.replaceAll(row -> {
            var withClock = new HashMap<>(row);
            withClock.put("cutoff", CUTOFF);
            withClock.put("expected", 5L);
            withClock.put("job_id", 101L);
            return withClock;
        });
        return rows;
    }

    private static <T> T jdbc(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static final class Rows {
        private final List<Map<String, Object>> rows;
        private int row = -1;
        private int warnOn = -1;
        private boolean warnOnStatement;
        private boolean wasNull;

        Rows(List<Map<String, Object>> rows) {
            this.rows = rows;
        }

        Connection connection() {
            var resultSet = jdbc(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> ++row < rows.size();
                case "close" -> null;
                case "getWarnings" -> row == warnOn ? new SQLWarning("synthetic row warning") : null;
                case "wasNull" -> wasNull;
                case "getLong", "getInt", "getObject", "getString", "getBigDecimal" -> {
                    Object value = rows.get(row).get(args[0]);
                    wasNull = value == null;
                    yield switch (method.getName()) {
                        case "getLong" -> wasNull ? 0L : ((Number) value).longValue();
                        case "getInt" -> wasNull ? 0 : ((Number) value).intValue();
                        default -> value;
                    };
                }
                default -> throw new AssertionError("Unexpected ResultSet method: " + method.getName());
            });
            var statement = jdbc(Statement.class, (proxy, method, args) -> switch (method.getName()) {
                case "close", "setQueryTimeout" -> null;
                case "executeQuery" -> resultSet;
                case "getWarnings" -> warnOnStatement ? new SQLWarning("synthetic statement warning") : null;
                default -> throw new AssertionError("Unexpected Statement method: " + method.getName());
            });
            return jdbc(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "getTransactionIsolation" -> Connection.TRANSACTION_REPEATABLE_READ;
                case "getAutoCommit" -> true;
                case "createStatement" -> statement;
                default -> throw new AssertionError("Unexpected Connection method: " + method.getName());
            });
        }
    }
}
