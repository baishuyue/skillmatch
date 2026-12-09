package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.SkillMatchException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 / 2.2 权限全矩阵(身份 × 数据级级别):
 * SELF / OTHER_STUDENT / ADVISOR(已授权 share=1) / ADVISOR(未授权 share=0) /
 * ADMIN / 未登录 × READ / EDIT / GENERATE。
 * 期望:ALLOW 放行;AUTH-003 未登录;AUTH-005 数据级拒绝。
 * 另覆盖:目标学生不存在 → AUTH-005;requireRole 功能级矩阵(AUTH-004);
 * 禁用账号 → AUTH-002。
 */
class AccessServiceMatrixTest {

    private static long studentShared;
    private static long studentUnshared;
    private static long studentUserShared;
    private static long otherUser;
    private static long teacherUser;
    private static long adminUser;
    private static long disabledUser;
    private static long disabledStudent;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentUserShared = DbFixture.insertTestUser("t-mxstu", Role.STUDENT, "矩阵甲");
        studentShared = DbFixture.insertTestStudent(studentUserShared, "202442339101",
                "矩阵甲", true);
        long unsharedUser = DbFixture.insertTestUser("t-mxstu2", Role.STUDENT, "矩阵丙");
        studentUnshared = DbFixture.insertTestStudent(unsharedUser, "202442339102",
                "矩阵丙", false);
        otherUser = DbFixture.insertTestUser("t-mxother", Role.STUDENT, "矩阵乙");
        DbFixture.insertTestStudent(otherUser, "202442339103", "矩阵乙", true);
        teacherUser = DbFixture.insertTestUser("t-mxtea", Role.ADVISOR, "矩阵师");
        adminUser = DbFixture.insertTestUser("t-mxadmin", Role.ADMIN, "矩阵管");
        disabledUser = DbFixture.insertTestUser("t-mxdis", Role.STUDENT, "矩阵禁");
        disabledStudent = DbFixture.insertTestStudent(disabledUser, "202442339104",
                "矩阵禁", true);
        DbFixture.setUserStatusRaw(disabledUser, UserStatus.DISABLED);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 全矩阵(18 格)

    @ParameterizedTest(name = "[{index}] {0} 访问学生数据 {1} → {2}")
    @MethodSource("accessMatrix")
    void checkStudentAccessMatrix(String who, AccessLevel level, String expected) {
        AccessService access = access();
        Session session = sessionOf(who);
        long target = targetOf(who);
        if ("ALLOW".equals(expected)) {
            assertDoesNotThrow(() -> access.checkStudentAccess(session, target, level),
                    who + " 应放行 " + level);
        } else {
            SkillMatchException ex = assertThrows(SkillMatchException.class,
                    () -> access.checkStudentAccess(session, target, level),
                    who + " 对 " + level + " 应拒绝");
            assertEquals(expected, ex.getErrorCode(), "错误码应为 " + expected);
        }
    }

    /**
     * 矩阵期望(2.4 校验顺序:未登录 003 → 禁用 002 → 不存在 005 →
     * 本人 → ADMIN → ADVISOR 已授权非 EDIT → 其余 005):
     * 主矩阵(目标学生 share=1)15 格 + 老师未授权(share=0)子矩阵 3 格。
     */
    static Stream<Arguments> accessMatrix() {
        return Stream.of(
                // 主矩阵:目标 = 已授权学生(share=1)
                Arguments.of("SELF", AccessLevel.READ, "ALLOW"),
                Arguments.of("SELF", AccessLevel.EDIT, "ALLOW"),
                Arguments.of("SELF", AccessLevel.GENERATE, "ALLOW"),
                Arguments.of("OTHER_STUDENT", AccessLevel.READ, "AUTH-005"),
                Arguments.of("OTHER_STUDENT", AccessLevel.EDIT, "AUTH-005"),
                Arguments.of("OTHER_STUDENT", AccessLevel.GENERATE, "AUTH-005"),
                Arguments.of("ADVISOR_AUTHORIZED", AccessLevel.READ, "ALLOW"),
                Arguments.of("ADVISOR_AUTHORIZED", AccessLevel.EDIT, "AUTH-005"),
                Arguments.of("ADVISOR_AUTHORIZED", AccessLevel.GENERATE, "ALLOW"),
                Arguments.of("ADMIN", AccessLevel.READ, "ALLOW"),
                Arguments.of("ADMIN", AccessLevel.EDIT, "ALLOW"),
                Arguments.of("ADMIN", AccessLevel.GENERATE, "ALLOW"),
                Arguments.of("UNLOGGED", AccessLevel.READ, "AUTH-003"),
                Arguments.of("UNLOGGED", AccessLevel.EDIT, "AUTH-003"),
                Arguments.of("UNLOGGED", AccessLevel.GENERATE, "AUTH-003"),
                // 老师未授权子矩阵:目标 = 未授权学生(share=0),三个级别全拒
                Arguments.of("ADVISOR_UNAUTHORIZED", AccessLevel.READ, "AUTH-005"),
                Arguments.of("ADVISOR_UNAUTHORIZED", AccessLevel.EDIT, "AUTH-005"),
                Arguments.of("ADVISOR_UNAUTHORIZED", AccessLevel.GENERATE, "AUTH-005"));
    }

    // ------------------------------------------------------------ 边界补充

    @Test
    @DisplayName("目标学生不存在 → AUTH-005")
    void missingStudentRejected() {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                () -> access().checkStudentAccess(
                        sessionOf("SELF"), 999_999L, AccessLevel.READ));
        assertEquals("AUTH-005", ex.getErrorCode(), "不存在的学生按无权限处理");
    }

    @Test
    @DisplayName("requireRole 功能级矩阵:角色不在列表 → AUTH-004;null → AUTH-003")
    void requireRoleMatrix() {
        AccessService access = access();
        Session student = sessionOf("SELF");
        Session teacher = sessionOf("ADVISOR_AUTHORIZED");
        Session admin = sessionOf("ADMIN");
        // 放行:角色在允许列表
        assertDoesNotThrow(() -> access.requireRole(student, Role.STUDENT));
        assertDoesNotThrow(() -> access.requireRole(student, Role.STUDENT, Role.ADVISOR, Role.ADMIN),
                "多角色列表含学生");
        assertDoesNotThrow(() -> access.requireRole(teacher, Role.STUDENT, Role.ADVISOR));
        assertDoesNotThrow(() -> access.requireRole(admin, Role.ADMIN));
        // 拒绝:角色不在允许列表
        AuthorizationException exStudent = assertThrows(AuthorizationException.class,
                () -> access.requireRole(student, Role.ADMIN));
        assertEquals("AUTH-004", exStudent.getErrorCode());
        AuthorizationException exTeacher = assertThrows(AuthorizationException.class,
                () -> access.requireRole(teacher, Role.STUDENT, Role.ADMIN));
        assertEquals("AUTH-004", exTeacher.getErrorCode(), "老师不在学生+管理员列表");
        assertTrue(exTeacher.getMessage().contains("没有权限"), "AUTH-004 文案");
        // 未登录
        AuthenticationException exNull = assertThrows(AuthenticationException.class,
                () -> access.requireRole(null, Role.STUDENT));
        assertEquals("AUTH-003", exNull.getErrorCode(), "未登录先于功能级判定");
    }

    @Test
    @DisplayName("禁用账号:requireLogin → AUTH-002;checkStudentAccess 同样先拒")
    void disabledAccountRejected() {
        AccessService access = access();
        Session disabled = new Session(disabledUser, "t-mxdis", Role.STUDENT, "矩阵禁");
        AuthenticationException ex = assertThrows(AuthenticationException.class,
                () -> access.requireLogin(disabled));
        assertEquals("AUTH-002", ex.getErrorCode(), "账号被禁用提示 AUTH-002");
        assertThrows(AuthenticationException.class,
                () -> access.checkStudentAccess(disabled, disabledStudent, AccessLevel.READ),
                "禁用账号即使操作自己也先被拒(不落 005)");
    }

    // ------------------------------------------------------------ 装配

    private static AccessService access() {
        return new AccessService(new UserDao(DbFixture.manager()),
                new StudentDao(DbFixture.manager()));
    }

    private static Session sessionOf(String who) {
        return switch (who) {
            case "SELF" -> new Session(studentUserShared, "t-mxstu", Role.STUDENT, "矩阵甲");
            case "OTHER_STUDENT" ->
                    new Session(otherUser, "t-mxother", Role.STUDENT, "矩阵乙");
            case "ADVISOR_AUTHORIZED", "ADVISOR_UNAUTHORIZED" ->
                    new Session(teacherUser, "t-mxtea", Role.ADVISOR, "矩阵师");
            case "ADMIN" -> new Session(adminUser, "t-mxadmin", Role.ADMIN, "矩阵管");
            default -> null;
        };
    }

    private static long targetOf(String who) {
        return "ADVISOR_UNAUTHORIZED".equals(who) ? studentUnshared : studentShared;
    }
}