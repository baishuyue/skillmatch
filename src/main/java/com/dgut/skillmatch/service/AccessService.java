package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;

import java.util.Optional;

/**
 * 权限校验(第 2 章 2.4):功能级(requireRole,AUTH-004)
 * 与数据级(checkStudentAccess,AUTH-005)。
 * 每次调用都重新查库(账号状态、授权开关不缓存)。
 */
public class AccessService {
    private final UserDao userDao;
    private final StudentDao studentDao;

    public AccessService(UserDao userDao, StudentDao studentDao) {
        this.userDao = userDao;
        this.studentDao = studentDao;
    }

    /** 未登录 → AUTH-003;账号被禁用 → AUTH-002。 */
    public void requireLogin(Session session) {
        if (session == null) {
            throw new AuthenticationException("AUTH-003", "请先登录");
        }
        requireActive(session);
    }

    /** 功能级权限:角色不在允许列表 → AUTH-004。 */
    public void requireRole(Session session, Role... allowedRoles) {
        requireLogin(session);
        for (Role role : allowedRoles) {
            if (session.role() == role) {
                return;
            }
        }
        throw new AuthorizationException("AUTH-004", "没有权限执行此操作");
    }

    /**
     * 数据级权限(校验顺序固定):
     * 未登录 → AUTH-003;被禁用 → AUTH-002;学生不存在 → AUTH-005;
     * 本人 → 放行;ADMIN → 放行;ADVISOR + 已授权(share=1)+ 非 EDIT → 放行;
     * 其余 → AUTH-005。ADVISOR 永远不能 EDIT(2.4)。
     */
    public void checkStudentAccess(Session session, long studentId, AccessLevel level) {
        requireLogin(session);
        Student student = studentDao.findById(studentId).orElse(null);
        if (student == null) {
            throw new AuthorizationException("AUTH-005", "你没有权限查看该学生的信息");
        }
        if (session.role() == Role.STUDENT) {
            Student own = studentDao.findByUserId(session.userId()).orElse(null);
            if (own != null && own.id() == studentId) {
                return;
            }
        }
        if (session.role() == Role.ADMIN) {
            return;
        }
        if (session.role() == Role.ADVISOR
                && level != AccessLevel.EDIT
                && student.shareWithAdvisor()) {
            return;
        }
        throw new AuthorizationException("AUTH-005", "你没有权限查看该学生的信息");
    }

    private void requireActive(Session session) {
        Optional<User> user = userDao.findById(session.userId());
        User current = user.orElse(null);
        if (current == null) {
            throw new AuthenticationException("AUTH-003", "请先登录");
        }
        if (current.status() != UserStatus.ACTIVE) {
            throw new AuthenticationException("AUTH-002", "账号被禁用");
        }
        // 会话角色是快照，不能凭过期的管理员会话读取策略、历史版本或审计记录。
        if (current.role() != session.role()
                || (current.role() == Role.ADMIN && !current.username().equals(session.username()))) {
            throw new AuthorizationException("AUTH-004", "账号权限已变更，请重新登录");
        }
    }
}