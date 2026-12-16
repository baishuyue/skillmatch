package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AdminAiServiceTest {
    private final Session admin = new Session(1, "adm", Role.ADMIN, "");
    private final Session student = new Session(2, "sd", Role.STUDENT, "");
    private final Session advisor = new Session(3, "adv", Role.ADVISOR, "");
    private final Session staleAdmin = new Session(4, "disabled", Role.ADMIN, "");
    private final Session forgedAdmin = new Session(2, "sd", Role.ADMIN, "");
    private final List<String> actions = new ArrayList<>();
    private final Map<Long, User> users = Map.of(
            1L, user(admin, UserStatus.ACTIVE), 2L, user(student, UserStatus.ACTIVE),
            3L, user(advisor, UserStatus.ACTIVE), 4L, user(staleAdmin, UserStatus.DISABLED));
    private final MemoryVault vault = new MemoryVault();
    private final AccessService access = new AccessService(null, null) {
        @Override public void requireLogin(Session session) {
            if (session == null) throw new AuthorizationException("AUTH-003", "请登录");
        }
    };
    private final AdminAiService service = new AdminAiService(vault, access, users::get,
            (id, action) -> { assertEquals(1L, id); actions.add(action); });

    @Test
    void allManagementActionsFailForStudentTeacherForgedAndDisabledAdmin() {
        for (var session : List.of(student, advisor, staleAdmin, forgedAdmin)) {
            assertThrows(AuthorizationException.class, () -> service.status(session));
            char[] value = "synthetic-not-real".toCharArray();
            assertThrows(AuthorizationException.class, () -> service.save(session, value));
            assertArrayEquals(new char[value.length], value);
            assertThrows(AuthorizationException.class, () -> service.setEnabled(session, true));
            assertThrows(AuthorizationException.class, () -> service.setEnabled(session, false));
            assertThrows(AuthorizationException.class, () -> service.clear(session));
        }
        assertTrue(actions.isEmpty());
        assertNull(vault.loadUnchecked());
    }

    @Test
    void configuredOnceRetainsStateAcrossServicesAndCanRotateDisableOrClear() {
        assertFalse(service.status(admin).configured());
        assertThrows(ValidationException.class, () -> service.setEnabled(admin, true));
        assertNull(service.activeClient());
        char[] first = "test-vault-only-first".toCharArray();
        assertFalse(service.save(admin, first).enabled());
        assertArrayEquals(new char[first.length], first);
        assertTrue(service.status(admin).configured());
        assertFalse(service.available());
        assertNull(service.activeClient());

        assertTrue(service.setEnabled(admin, true).enabled());
        assertTrue(service.available());
        assertEquals("deepseek-flash", service.activeClient().name());
        assertTrue(service.save(admin, "test-vault-only-next".toCharArray()).enabled());
        try (var result = vault.loadUnchecked()) {
            assertArrayEquals("test-vault-only-next".toCharArray(), result.key());
        }
        var restarted = new AdminAiService(vault, access, users::get, (id, action) -> actions.add(action));
        assertTrue(restarted.status(admin).enabled());
        assertFalse(restarted.setEnabled(admin, false).enabled());
        assertNull(service.activeClient());
        assertTrue(restarted.status(admin).configured());
        assertFalse(restarted.clear(admin).configured());
        assertNull(service.activeClient());
        assertEquals(List.of("AI_KEY_SAVE", "AI_ENABLE", "AI_KEY_ROTATE", "AI_DISABLE", "AI_KEY_CLEAR"), actions);
        assertFalse(service.status(admin).toString().contains("test-vault"));
    }

    @Test
    void failsClosedOnUnsupportedOrUnreadableStorage() {
        vault.support = false;
        assertFalse(service.status(admin).supported());
        assertNull(service.activeClient());
        assertThrows(ValidationException.class, () -> service.save(admin, "test-not-real".toCharArray()));
        vault.support = true;
        vault.failed = true;
        assertFalse(service.status(admin).readable());
        assertFalse(service.available());
        assertNull(service.activeClient());
        assertThrows(ValidationException.class, () -> service.setEnabled(admin, true));
        assertTrue(actions.isEmpty());
    }

    private static User user(Session session, UserStatus status) {
        return new User(session.userId(), session.username(), session.role(), "", "", "", status);
    }

    private static final class MemoryVault implements AiCredentialVault {
        private Entry saved;
        boolean support = true;
        boolean failed;
        public boolean supported() { return support; }
        Entry loadUnchecked() { return saved == null ? null : new Entry(saved.enabled(), saved.key().clone()); }
        public Entry load() throws IOException {
            if (!support || failed) throw new IOException("test");
            return loadUnchecked();
        }
        public void store(Entry entry) { saved = new Entry(entry.enabled(), entry.key().clone()); }
        public void clear() { saved = null; }
    }
}
