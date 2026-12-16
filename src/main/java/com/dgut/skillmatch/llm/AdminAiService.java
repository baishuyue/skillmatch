package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.Session;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.LongFunction;

/** 管理端只读状态；密钥只在保管器或发送过程可达。 */
public final class AdminAiService {
    public record Status(boolean supported, boolean readable, boolean configured, boolean enabled) {}
    private final AiCredentialVault vault;
    private final AccessService access;
    private final LongFunction<User> users;
    private final BiConsumer<Long, String> audit;

    public static AdminAiService forDatabase(String jdbcUrl, AccessService access, UserDao userDao,
                                              TransactionManager tx, AuditLogDao logs) {
        return new AdminAiService(WindowsDpapiVault.forDatabase(jdbcUrl), access,
                id -> userDao.findById(id).orElse(null),
                (id, action) -> tx.inTransaction(conn -> {
                    logs.insert(conn, id, action, "ai_provider", null, null);
                    return null;
                }));
    }

    AdminAiService(AiCredentialVault vault, AccessService access, LongFunction<User> users,
                   BiConsumer<Long, String> audit) {
        this.vault = vault;
        this.access = access;
        this.users = users;
        this.audit = audit;
    }

    public synchronized Status status(Session session) {
        requireAdmin(session);
        return readStatus();
    }

    /** 新配置默认为关闭；轮换不改变启停状态。调用方和服务端均不保留输入缓冲。 */
    public synchronized Status save(Session session, char[] newKey) {
        try {
            requireAdmin(session);
            if (newKey == null || newKey.length < 8 || newKey.length > 512) {
                throw new ValidationException("请输入有效的 DeepSeek API Key");
            }
            for (char character : newKey) {
                if (character < 33 || character > 126) {
                    throw new ValidationException("密钥不能含空白或不可打印字符");
                }
            }
            Status old = readStatus();
            if (!old.supported() || !old.readable()) {
                throw new ValidationException("Windows 保管不可用。若密文损坏，请清除旧配置再保存");
            }
            try (var entry = new AiCredentialVault.Entry(old.enabled(), newKey.clone())) {
                vault.store(entry);
            } catch (IOException e) {
                throw new ValidationException("未能保存 AI 配置");
            }
            record(session, old.configured() ? "AI_KEY_ROTATE" : "AI_KEY_SAVE");
            return new Status(true, true, true, old.enabled());
        } finally {
            if (newKey != null) Arrays.fill(newKey, '\0');
        }
    }

    public synchronized Status setEnabled(Session session, boolean enabled) {
        requireAdmin(session);
        try (var existing = vault.load()) {
            if (existing == null) throw new ValidationException("请先保存 DeepSeek 密钥");
            if (existing.enabled() != enabled) {
                try (var replacement = new AiCredentialVault.Entry(enabled, existing.key().clone())) {
                    vault.store(replacement);
                }
                record(session, enabled ? "AI_ENABLE" : "AI_DISABLE");
            }
            return new Status(true, true, true, enabled);
        } catch (IOException e) {
            throw new ValidationException("无法更新 AI 状态。密文无法读取时，AI 保持不可用");
        }
    }

    public synchronized Status clear(Session session) {
        requireAdmin(session);
        try {
            vault.clear();
        } catch (IOException e) {
            throw new ValidationException("未能清除 DeepSeek 密钥");
        }
        record(session, "AI_KEY_CLEAR");
        return new Status(true, true, false, false);
    }

    // 用于已获授权的请求而非管理界面，无公共读密钥 API。
    synchronized LlmClient activeClient() {
        if (!vault.supported()) return null;
        try (var entry = vault.load()) {
            if (entry == null || !entry.enabled()) return null;
            LlmConfig config = LlmConfig.deepSeek(new String(entry.key()));
            return config.ready() ? new OpenAiCompatibleLlmClient(config) : null;
        } catch (IOException e) {
            return null;
        }
    }

    synchronized boolean available() { return readStatus().enabled(); }

    private Status readStatus() {
        if (!vault.supported()) return new Status(false, false, false, false);
        try (var entry = vault.load()) {
            return entry == null ? new Status(true, true, false, false)
                    : new Status(true, true, true, entry.enabled());
        } catch (IOException e) {
            return new Status(true, false, false, false);
        }
    }

    private void requireAdmin(Session session) {
        access.requireRole(session, Role.ADMIN);
        User current = users.apply(session.userId());
        if (current == null || current.status() != UserStatus.ACTIVE || current.role() != Role.ADMIN) {
            throw new AuthorizationException("AUTH-004", "仅有效管理员账号可以管理 AI 配置");
        }
    }

    private void record(Session session, String action) {
        try {
            audit.accept(session.userId(), action);
        } catch (RuntimeException e) {
            // 两个独立的持久层不能共享事务；不得暗示配置因写日志失败而回滚。
            throw new ValidationException("本机配置已更新，但审计暂未写入；请刷新查看状态");
        }
    }
}
