package com.dgut.skillmatch.access;

import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static com.dgut.skillmatch.model.AccessLevel.*;
import static com.dgut.skillmatch.model.Role.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StudentAccessPolicyTest {
    private static final Set<AccessLevel> ALL = Set.of(READ, GENERATE, EDIT);
    private static final Set<AccessLevel> SHARED = Set.of(READ, GENERATE);
    private static final Set<AccessLevel> NONE = Set.of();

    @Test
    void allSeventyTwoCombinationsMatchTheAccessTable() {
        assertEquals(ALL, Set.of(AccessLevel.values()));
        assertEquals(Set.of(STUDENT, ADVISOR, ADMIN), Set.of(Role.values()));
        // 目标存在、本人、共享  |  学生、教师、管理员分别允许的级别
        row(false, false, false, NONE, NONE,   NONE);
        row(false, false, true,  NONE, NONE,   NONE);
        row(false, true,  false, NONE, NONE,   NONE);
        row(false, true,  true,  NONE, NONE,   NONE);
        row(true,  false, false, NONE, NONE,   ALL);
        row(true,  false, true,  NONE, SHARED, ALL);
        row(true,  true,  false, ALL,  NONE,   ALL);
        row(true,  true,  true,  ALL,  SHARED, ALL);
    }

    private static void row(boolean exists, boolean owner, boolean shared, Set<AccessLevel> student,
                            Set<AccessLevel> advisor, Set<AccessLevel> admin) {
        var target = new StudentAccessPolicy.Target(exists, owner, shared);
        var expected = Map.of(STUDENT, student, ADVISOR, advisor, ADMIN, admin);
        for (Role role : Role.values()) {
            for (AccessLevel level : AccessLevel.values()) {
                assertEquals(expected.get(role).contains(level), StudentAccessPolicy.allows(role, level, target),
                        () -> role + " / " + level + " / " + target);
            }
        }
    }

    @Test
    void missingRoleNeverGrantsAccess() {
        var target = new StudentAccessPolicy.Target(true, true, true);
        for (AccessLevel level : AccessLevel.values()) {
            assertFalse(StudentAccessPolicy.allows(null, level, target));
        }
    }
}
