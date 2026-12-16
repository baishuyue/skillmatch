package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.Role;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** JDBC 契约测试，不替代 MySQL 的真实锁和事务验证。 */
class GenerationWriteGuardTest {
    private static final long USER = 17, TARGET = 83;
    private static final String ACCOUNT = "SELECT status, role, username FROM users WHERE id = ? FOR SHARE";
    private static final String PROFILE = "SELECT share_with_advisor FROM students WHERE id = ? FOR SHARE";
    private static final String OWNER = "SELECT id FROM students WHERE user_id = ? LIMIT 2 FOR SHARE";

    private static Session actor(Role role) {
        return new Session(USER, "Account", role, "合成账号");
    }

    @Test
    void loginAndAccountChecksPrecedeTargetLookup() {
        var db = new Script();
        reject(db, null, "AUTH-003", "请先登录");
        assertTrue(db.reads.isEmpty());
        db.account = new Object[0][];
        reject(db, actor(Role.ADMIN), "AUTH-003", "请先登录");
        db.account = new Object[][]{{"DISABLED", "STUDENT", "account"}};
        reject(db, actor(Role.ADMIN), "AUTH-002", "账号被禁用");
        db.account = new Object[][]{{"ACTIVE", "STUDENT", "Account"}};
        reject(db, actor(Role.ADMIN), "AUTH-004", "账号权限已变更，请重新登录");
        db.account = new Object[][]{{"ACTIVE", "ADMIN", "account"}};
        reject(db, actor(Role.ADMIN), "AUTH-004", "账号权限已变更，请重新登录");
        assertEquals(List.of(ACCOUNT, ACCOUNT, ACCOUNT, ACCOUNT), db.reads);
    }

    @Test
    void missingTargetStopsBeforeOwnershipEvenForStudent() {
        for (Role role : Role.values()) {
            var db = new Script();
            db.account = new Object[][]{{"ACTIVE", role.name(), "Account"}};
            db.profile = new Object[0][];
            deny(db, actor(role));
            assertEquals(List.of(ACCOUNT, PROFILE), db.reads);
        }
    }

    @Test
    void onlyExactSharingAuthorizesAdvisorButNotRequiredForAdmin() throws Exception {
        var db = new Script();
        var advisor = actor(Role.ADVISOR);
        GenerationWriteGuard.check(db.connection(), advisor, TARGET);
        for (int value : new int[]{0, 2}) {
            db.profile = new Object[][]{{value}};
            deny(db, advisor);
        }
        db.account = new Object[][]{{"ACTIVE", "ADMIN", "Account"}};
        db.profile = new Object[][]{{0}};
        GenerationWriteGuard.check(db.connection(), actor(Role.ADMIN), TARGET);
        assertEquals(List.of(ACCOUNT, PROFILE, ACCOUNT, PROFILE, ACCOUNT, PROFILE, ACCOUNT, PROFILE), db.reads);
    }

    @Test
    void ownerLookupRequiresExactlyOneMatchingStudent() throws Exception {
        var db = new Script();
        var student = actor(Role.STUDENT);
        db.account = new Object[][]{{"ACTIVE", "STUDENT", "other-name"}};
        db.profile = new Object[][]{{0}};
        GenerationWriteGuard.check(db.connection(), student, TARGET);
        assertEquals(List.of(ACCOUNT, PROFILE, OWNER), db.reads);
        db.owned = new Object[0][];
        deny(db, student);
        db.owned = new Object[][]{{TARGET + 1}};
        deny(db, student);
        db.owned = new Object[][]{{TARGET}, {TARGET + 1}};
        deny(db, student);
    }

    @Test
    void autoCommitOrSqlFailureNeverGivesPermission() {
        var db = new Script();
        db.autoCommit = true;
        assertThrows(SQLException.class, () -> GenerationWriteGuard.check(db.connection(), actor(Role.ADMIN), TARGET));
        assertTrue(db.reads.isEmpty());
        db.autoCommit = false;
        db.failure = new SQLException("synthetic");
        assertSame(db.failure, assertThrows(SQLException.class,
                () -> GenerationWriteGuard.check(db.connection(), actor(Role.ADVISOR), TARGET)));
        assertEquals(List.of(ACCOUNT), db.reads);
    }

    private static void deny(Script db, Session actor) {
        reject(db, actor, "AUTH-005", "你没有权限查看该学生的信息");
    }

    private static void reject(Script db, Session actor, String code, String message) {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> GenerationWriteGuard.check(db.connection(), actor, TARGET));
        assertEquals(code, ex.getErrorCode());
        assertEquals(message, ex.getMessage());
        assertEquals("AUTH-003".equals(code) || "AUTH-002".equals(code)
                ? AuthenticationException.class : AuthorizationException.class, ex.getClass());
    }

    // 故意不实现第二连接、事务控制或写方法，意外调用直接失败。
    private static final class Script {
        final List<String> reads = new ArrayList<>();
        boolean autoCommit;
        SQLException failure;
        Object[][] account = {{"ACTIVE", "ADVISOR", "other-name"}};
        Object[][] profile = {{1}};
        Object[][] owned = {{TARGET}};

        Connection connection() {
            return proxy(Connection.class, (obj, method, args) -> switch (method.getName()) {
                case "getAutoCommit" -> autoCommit;
                case "prepareStatement" -> statement((String) args[0]);
                default -> throw new AssertionError(method);
            });
        }

        PreparedStatement statement(String sql) {
            Object[][] rows = switch (sql) {
                case ACCOUNT -> account;
                case PROFILE -> profile;
                case OWNER -> owned;
                default -> throw new AssertionError(sql);
            };
            long[] bound = {-1L};
            return proxy(PreparedStatement.class, (obj, method, args) -> switch (method.getName()) {
                case "setLong" -> {
                    assertEquals(1, args[0]);
                    bound[0] = (Long) args[1];
                    yield null;
                }
                case "executeQuery" -> {
                    assertEquals(PROFILE.equals(sql) ? TARGET : USER, bound[0]);
                    reads.add(sql);
                    if (failure != null) throw failure;
                    int[] i = {-1};
                    yield proxy(ResultSet.class, (rs, m, a) -> switch (m.getName()) {
                        case "next" -> ++i[0] < rows.length;
                        case "getString", "getInt", "getLong" -> rows[i[0]][(Integer) a[0] - 1];
                        case "close" -> null;
                        default -> throw new AssertionError(m);
                    });
                }
                case "close" -> null;
                default -> throw new AssertionError(method);
            });
        }

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
        }
    }
}
