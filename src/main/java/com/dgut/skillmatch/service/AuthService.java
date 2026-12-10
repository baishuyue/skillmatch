package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AuthUser;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.PasswordHasher;
import com.dgut.skillmatch.util.ValidationUtils;

import java.util.Optional;

/**
 * 认证服务:登录(AUTH-001/002)与学生注册(BIZ-001)。
 * 注册只创建 STUDENT;辅导员/管理员由管理员侧维护。
 */
public class AuthService {
    private final UserDao userDao;
    private final StudentDao studentDao;
    private final TransactionManager tx;

    public AuthService(UserDao userDao, StudentDao studentDao, TransactionManager tx) {
        this.userDao = userDao;
        this.studentDao = studentDao;
        this.tx = tx;
    }

    public Session login(String username, String password) {
        Optional<AuthUser> found = userDao.findAuthByUsername(safe(username));
        // v2.0(P0-1):密码按原始输入参与哈希校验,与注册统一不 trim。
        AuthUser auth = found.orElse(null);
        if (auth == null || !PasswordHasher.verify(rawPassword(password), auth.passwordHash())) {
            throw new AuthenticationException("AUTH-001", "账号或密码错误");
        }
        if (auth.status() == UserStatus.DISABLED) {
            throw new AuthenticationException("AUTH-002", "账号被禁用");
        }
        return new Session(auth.id(), auth.username(), auth.role(), auth.realName());
    }

    /** 学生注册:用户与档案同一事务。返回学生 id。 */
    public long register(String username, String password, String studentNo, String name,
                         Long majorId, String grade, EducationLevel educationLevel,
                         Integer graduationYear, String bio) {
        ValidationUtils.requireUsername(username);
        ValidationUtils.requirePassword(password);
        ValidationUtils.requireStudentNo(studentNo);
        ValidationUtils.requireRealName(name);
        ValidationUtils.requireGraduationYear(graduationYear);
        if (educationLevel == null) {
            throw new ValidationException("请选择学历层次");
        }
        if (userDao.existsByUsername(username)) {
            throw new ValidationException("用户名已被占用,请更换用户名");
        }
        if (studentDao.existsByStudentNo(studentNo)) {
            throw new BusinessException("BIZ-001", "该学号已被注册");
        }
        String hash = PasswordHasher.hash(password);
        return tx.inTransaction(conn -> {
            long userId = userDao.insert(conn, username, hash, Role.STUDENT,
                    name.trim(), null, null);
            return studentDao.insert(conn, userId, studentNo.trim(), name.trim(),
                    majorId, grade, educationLevel, graduationYear, bio);
        });
    }

    /** v2.0(P0-1):密码按原始输入参与哈希校验(仅 null 转空串,不 trim),与注册侧 hash(password) 口径一致。 */
    private static String rawPassword(String password) {
        return password == null ? "" : password;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}