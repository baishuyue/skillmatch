package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户管理服务(E.21):管理员查看/筛选用户、启用/停用账号。
 * 启停同事务写审计(USER_ENABLE / USER_DISABLE);不能修改自己的状态。
 */
public class UserService {
    private final AccessService access;
    private final TransactionManager tx;
    private final UserDao userDao;
    private final AuditLogDao auditLogDao;

    public UserService(AccessService access, TransactionManager tx, UserDao userDao,
                       AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.userDao = userDao;
        this.auditLogDao = auditLogDao;
    }

    /** 用户列表:角色/状态筛选 + 用户名/姓名关键字(关键字在 DAO 内 LIKE 转义)。 */
    public List<User> listUsers(Session session, String roleFilter, String statusFilter,
                                String keyword) {
        access.requireRole(session, Role.ADMIN);
        return userDao.list(roleFilter, statusFilter, keyword);
    }

    /** 启用/停用账号。审计与状态更新同事务(同败同回滚)。 */
    public void setUserStatus(Session session, long userId, UserStatus status) {
        access.requireRole(session, Role.ADMIN);
        if (status == null) {
            throw new ValidationException("请选择目标状态");
        }
        if (userId == session.userId()) {
            throw new ValidationException("不能修改自己账号的状态");
        }
        User target = userDao.findById(userId).orElse(null);
        if (target == null) {
            throw new ValidationException("用户不存在");
        }
        if (target.status() == status) {
            throw new ValidationException("该账号已是目标状态");
        }
        String action = status == UserStatus.ACTIVE ? "USER_ENABLE" : "USER_DISABLE";
        tx.inTransaction(conn -> {
            userDao.updateStatus(conn, userId, status);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("operatorRole", session.role().name());
            detail.put("targetUserId", userId);
            detail.put("targetUsername", target.username());
            detail.put("action",
                    status == UserStatus.ACTIVE ? "ENABLE" : "DISABLE");
            auditLogDao.insert(conn, session.userId(), action, "user", userId,
                    JsonUtils.toJson(detail));
            return null;
        });
    }
}