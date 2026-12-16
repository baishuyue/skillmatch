package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.exception.SkillMatchException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.dgut.skillmatch.model.AccessLevel.*;
import static com.dgut.skillmatch.model.Role.*;
import static com.dgut.skillmatch.model.UserStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** 不接数据库；固定门面在查询顺序、异常和撤回授权方面的可观察行为。 */
class StudentAccessContractTest {
    private static final long USER_ID = 41L;
    private static final long STUDENT_ID = 173L;
    private final List<String> reads = new ArrayList<>();
    private User account = account(STUDENT, ACTIVE);
    private Student target = student(STUDENT_ID, USER_ID, true);
    private Student own = target;
    private String failOn;
    private final DataAccessException failure = new DataAccessException("读取失败", null);

    private final AccessService access = new AccessService(new UserDao(null) {
        @Override public Optional<User> findById(long id) {
            assertEquals(USER_ID, id);
            return read("account", account);
        }
    }, new StudentDao(null) {
        @Override public Optional<Student> findById(long id) {
            assertEquals(STUDENT_ID, id);
            return read("target", target);
        }

        @Override public Optional<Student> findByUserId(long userId) {
            assertEquals(USER_ID, userId);
            return read("own", own);
        }
    });

    private <T> Optional<T> read(String step, T value) {
        reads.add(step);
        if (step.equals(failOn)) throw failure;
        return Optional.ofNullable(value);
    }

    private static User account(Role role, UserStatus status) {
        return new User(USER_ID, "Login", role, "甲", null, null, status);
    }

    private static Student student(long id, long userId, boolean shared) {
        return new Student(id, userId, null, null, null, null, null, null, null, shared);
    }

    private static Session actor(Role role) {
        return new Session(USER_ID, "Login", role, "乙");
    }

    private void checkReads(String... expected) {
        assertEquals(List.of(expected), reads);
        reads.clear();
    }

    private void rejected(Session actor, AccessLevel level,
                          Class<? extends SkillMatchException> type, String code, String message) {
        var error = assertThrowsExactly(type, () -> access.checkStudentAccess(actor, STUDENT_ID, level));
        assertEquals(code, error.getErrorCode());
        assertEquals(message, error.getMessage());
    }

    private void denied(Session actor, AccessLevel level) {
        rejected(actor, level, AuthorizationException.class, "AUTH-005", "你没有权限查看该学生的信息");
    }

    @Test
    void loginAndAccountFailuresPrecedeTargetLookup() {
        target = null;
        rejected(null, READ, AuthenticationException.class, "AUTH-003", "请先登录");
        checkReads();
        Session session = actor(STUDENT);
        account = null;
        rejected(session, READ, AuthenticationException.class, "AUTH-003", "请先登录");
        checkReads("account");
        account = account(ADVISOR, DISABLED);
        rejected(session, READ, AuthenticationException.class, "AUTH-002", "账号被禁用");
        checkReads("account");
        account = account(ADVISOR, ACTIVE);
        rejected(session, READ, AuthorizationException.class, "AUTH-004", "账号权限已变更，请重新登录");
        checkReads("account");
    }

    @Test
    void onlyAdministratorNameMustMatchExactly() {
        for (Role role : Role.values()) {
            account = account(role, ACTIVE);
            Session renamed = new Session(USER_ID, "login", role, "甲");
            if (role == ADMIN) {
                rejected(renamed, READ, AuthorizationException.class, "AUTH-004", "账号权限已变更，请重新登录");
                checkReads("account");
            } else {
                access.checkStudentAccess(renamed, STUDENT_ID, READ);
                if (role == STUDENT) checkReads("account", "target", "own");
                else checkReads("account", "target");
            }
        }
    }

    @Test
    void missingTargetStopsEvenOwnerAndAdministrator() {
        target = null;
        for (Role role : Role.values()) {
            account = account(role, ACTIVE);
            denied(actor(role), READ);
            checkReads("account", "target");
        }
    }

    @Test
    void ownershipUsesSeparateLookupAndRequestedStudentId() {
        Session session = actor(STUDENT);
        own = null;
        denied(session, READ);
        checkReads("account", "target", "own");
        own = student(STUDENT_ID + 1, USER_ID, true);
        denied(session, EDIT);
        checkReads("account", "target", "own");
        // 故意让两条读取结果不一致：归属取本人记录的 id 与请求参数比较。
        target = student(STUDENT_ID + 1, USER_ID + 1, false);
        own = student(STUDENT_ID, USER_ID, false);
        access.checkStudentAccess(session, STUDENT_ID, GENERATE);
        checkReads("account", "target", "own");
    }

    @Test
    void sameSessionRechecksSharingAndAccountEachTime() {
        Session session = actor(ADVISOR);
        account = account(ADVISOR, ACTIVE);
        access.checkStudentAccess(session, STUDENT_ID, GENERATE);
        checkReads("account", "target");
        denied(session, EDIT);
        checkReads("account", "target");
        target = student(STUDENT_ID, USER_ID, false);
        denied(session, GENERATE);
        checkReads("account", "target");
        account = account(ADVISOR, DISABLED);
        rejected(session, GENERATE, AuthenticationException.class, "AUTH-002", "账号被禁用");
        checkReads("account");
    }

    @Test
    void administratorDoesNotReadOwnStudentRecord() {
        account = account(ADMIN, ACTIVE);
        target = student(STUDENT_ID, USER_ID + 1, false);
        access.checkStudentAccess(actor(ADMIN), STUDENT_ID, EDIT);
        checkReads("account", "target");
    }

    @Test
    void legacyNullLevelIsNotSilentlyRedefinedByExtraction() {
        // 仅记录旧门面的非枚举行为；所有实际调用方都应传入明确的级别。
        for (Role role : Role.values()) {
            account = account(role, ACTIVE);
            access.checkStudentAccess(actor(role), STUDENT_ID, null);
            if (role == STUDENT) checkReads("account", "target", "own");
            else checkReads("account", "target");
        }
        account = account(ADVISOR, ACTIVE);
        target = student(STUDENT_ID, USER_ID, false);
        denied(actor(ADVISOR), null);
        checkReads("account", "target");
    }

    @Test
    void daoFailuresAreNotTranslatedIntoAccessDenials() {
        var order = List.of("account", "target", "own");
        for (int i = 0; i < order.size(); i++) {
            failOn = order.get(i);
            var error = assertThrowsExactly(DataAccessException.class,
                    () -> access.checkStudentAccess(actor(STUDENT), STUDENT_ID, READ));
            assertSame(failure, error);
            assertEquals(order.subList(0, i + 1), reads);
            reads.clear();
        }
    }
}
