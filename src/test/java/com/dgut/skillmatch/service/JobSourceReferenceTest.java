package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.intake.SourceIndexMain.Link;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.UserDao;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JobSourceReferenceTest {
    private static JobService service(Role role, UserStatus status) {
        var users = new UserDao(null) {
            @Override public Optional<User> findById(long id) {
                return Optional.of(new User(id, "reviewer", role, "测试员", null, null, status));
            }
        };
        // No JobDao or mutation dependencies; browsing must never make jobs.
        return new JobService(new AccessService(users, null), null, null, null, null, null, null, null);
    }

    private static Session session(Role role) {
        return new Session(1, "reviewer", role, "测试员");
    }

    @Test void restrictedToActiveAdmin() {
        for (Role role : new Role[]{Role.ADVISOR, Role.STUDENT}) {
            assertThrows(AuthorizationException.class,
                    () -> service(role, UserStatus.ACTIVE).sourceReferences(session(role)));
        }
        assertThrows(AuthenticationException.class,
                () -> service(Role.ADMIN, UserStatus.DISABLED).sourceReferences(session(Role.ADMIN)));
        assertThrows(AuthenticationException.class,
                () -> service(Role.ADMIN, UserStatus.ACTIVE).sourceReferences(null));
    }

    @Test void separateStudentPathLoadsOnlyThePublicArchiveWithoutJobAccess() throws Exception {
        var student = service(Role.STUDENT, UserStatus.ACTIVE);
        assertEquals(service(Role.ADMIN, UserStatus.ACTIVE).sourceReferences(session(Role.ADMIN)),
                student.studentPublicReferences(session(Role.STUDENT)));
        assertThrows(AuthorizationException.class, () -> student.sourceReferences(session(Role.STUDENT)));
        assertThrows(AuthenticationException.class, () -> student.studentPublicReferences(null));
        assertThrows(AuthenticationException.class, () -> service(Role.STUDENT, UserStatus.DISABLED)
                .studentPublicReferences(session(Role.STUDENT)));
        for (Role role : new Role[]{Role.ADVISOR,Role.ADMIN}) {
            assertThrows(AuthorizationException.class,
                    () -> service(role,UserStatus.ACTIVE).studentPublicReferences(session(role)));
        }
    }

    @Test void publicArchiveKeepsPayAndLocationCaveatsButNeverPromisesAvailability() throws Exception {
        var refs = service(Role.ADMIN, UserStatus.ACTIVE).sourceReferences(session(Role.ADMIN));
        assertEquals(13, refs.size());
        assertEquals(13, refs.stream().map(Link::url).distinct().count());
        assertTrue(refs.stream().allMatch(r -> "POSITION".equals(r.kind()) && "UNKNOWN".equals(r.status())
                && r.deadline() == null && r.url().startsWith("https://weloveinterns.org/positions/#")));
        assertEquals(4, refs.stream().filter(r -> r.location().equals("远程")).count());
        assertEquals(3, refs.stream().filter(r -> r.note().contains("无实习费")).count());
        assertEquals(2, refs.stream().filter(r -> r.note().contains("无保底实习费")).count());
        var ids = refs.stream().map(r -> r.url().split("#")[1]).collect(Collectors.toSet());
        assertTrue(java.util.Collections.disjoint(ids, java.util.Set.of("A180","B179","BJ18","K185","K184")));
        assertThrows(UnsupportedOperationException.class, refs::clear);
    }
}
