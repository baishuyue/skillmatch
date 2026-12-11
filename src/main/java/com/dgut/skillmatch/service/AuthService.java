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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 认证服务:登录(AUTH-001/002)与学生注册(BIZ-001)。
 * 注册只创建 STUDENT;辅导员/管理员由管理员侧维护。
 * P8-B(P1-4/GAP-02 关闭,2026-12-11):登录失败锁定——同一用户名连续失败
 * {@link #MAX_LOGIN_FAILURES} 次锁定 {@link #DEFAULT_LOCK_DURATION},
 * 锁定期内即使口令正确也拒绝(AUTH-006);锁定键取数据库规范用户名,
 * 大小写变体共享同一计数(D-07/GAP-23);内存 ConcurrentHashMap 计数,
 * 进程重启即失效(不落库,单机课程口径)。
 */
public class AuthService {
    /** 连续失败锁定阈值(P1-4):同一用户名连续失败达到该次数即锁定。 */
    public static final int MAX_LOGIN_FAILURES = 5;
    /** 默认锁定时长(P1-4)。 */
    public static final Duration DEFAULT_LOCK_DURATION = Duration.ofMinutes(5);

    private final UserDao userDao;
    private final StudentDao studentDao;
    private final TransactionManager tx;
    private final LoginLockout lockout;

    public AuthService(UserDao userDao, StudentDao studentDao, TransactionManager tx) {
        this(userDao, studentDao, tx, DEFAULT_LOCK_DURATION, Clock.systemDefaultZone());
    }

    /** 可注入锁定时长与 Clock 的构造器(测试确定性口径:P8-B,不真实 sleep)。 */
    public AuthService(UserDao userDao, StudentDao studentDao, TransactionManager tx,
                        Duration lockDuration, Clock clock) {
        this.userDao = userDao;
        this.studentDao = studentDao;
        this.tx = tx;
        this.lockout = new LoginLockout(clock, lockDuration);
    }

    public Session login(String username, String password) {
        String user = safe(username);
        // D-07(GAP-23):锁定键用数据库里的规范用户名——MySQL utf8mb4_0900_ai_ci
        // 用户名比较不区分大小写,student01/Student01/STUDENT01 命中同一账号;
        // 若按原始输入记键,大小写变体各自独立计数即可绕过连续失败锁定。
        Optional<AuthUser> found = userDao.findAuthByUsername(user);
        String lockKey = found.map(AuthUser::username).orElse(user);
        lockout.checkLocked(lockKey);
        // v2.0(P0-1):密码按原始输入参与哈希校验,与注册统一不 trim。
        AuthUser auth = found.orElse(null);
        if (auth == null || !PasswordHasher.verify(rawPassword(password), auth.passwordHash())) {
            lockout.onFailure(lockKey);
            throw new AuthenticationException("AUTH-001", "账号或密码错误");
        }
        lockout.clear(lockKey);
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
        // P8-B(P1-6/GAP-12):年级 ≤20、个人简介 ≤1000,超长在注册路径即拒。
        ValidationUtils.requireMaxLength(grade, "年级", ValidationUtils.GRADE_MAX_LENGTH);
        ValidationUtils.requireMaxLength(bio, "个人简介", ValidationUtils.BIO_MAX_LENGTH);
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
            // QA(P8b):grade/bio 落库前 trim——requireMaxLength 按 trim 后长度放行,
            // 若原样落库,「上界+尾随空格」会以 21/1001 字符撞 students.grade
            // VARCHAR(20) / 破坏简介 ≤1000 口径;与 updateOwnProfile 的 trim 落库口径对齐。
            return studentDao.insert(conn, userId, studentNo.trim(), name.trim(),
                    majorId, grade == null ? null : grade.trim(), educationLevel,
                    graduationYear, bio == null ? null : bio.trim());
        });
    }

    /** v2.0(P0-1):密码按原始输入参与哈希校验(仅 null 转空串,不 trim),与注册侧 hash(password) 口径一致。 */
    private static String rawPassword(String password) {
        return password == null ? "" : password;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * 登录失败锁定(P8-B P1-4,GAP-02 关闭):同一用户名连续失败达到阈值后,
     * 锁定时长内拒绝一切登录尝试(口令正确也拒,AUTH-006);到期自动解锁并清零计数。
     * 内存 ConcurrentHashMap 计数,进程重启即失效(不落库);线程安全(并发登录)。
     * 时间经 {@link Clock} 读取,测试注入可推进的 Clock 实现确定性验证(不真实 sleep)。
     */
    static final class LoginLockout {
        private final Clock clock;
        private final Duration lockDuration;
        private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

        /** 某用户名的失败计数;lockedUntil 非空表示锁定中。 */
        private record Attempt(int failures, Instant lockedUntil) {
        }

        LoginLockout(Clock clock, Duration lockDuration) {
            this.clock = clock;
            this.lockDuration = lockDuration;
        }

        /** 锁定期内抛 AUTH-006;已到期则清除锁定与计数(下次从零开始)。 */
        void checkLocked(String username) {
            Attempt attempt = attempts.get(username);
            if (attempt == null || attempt.lockedUntil() == null) {
                return;
            }
            if (clock.instant().isBefore(attempt.lockedUntil())) {
                throw new AuthenticationException("AUTH-006",
                        "密码连续输错 " + MAX_LOGIN_FAILURES
                                + " 次,账号已临时锁定,请稍后再试");
            }
            attempts.remove(username, attempt);
        }

        /** 一次校验失败后计数;达到阈值即锁定(本次尝试仍按 AUTH-001 报错,锁定作用于下次尝试)。 */
        void onFailure(String username) {
            attempts.compute(username, (k, current) -> {
                if (current != null && current.lockedUntil() != null) {
                    // QA(P8b):并发窗口——失败可能落在锁定条目上(另一线程已落锁,
                    // 本线程在落锁之前就通过了 checkLocked)。锁定期内保持条目不动:
                    // 不累计、更不能用「0+1」的新计数条目覆盖掉活跃锁
                    // (否则第 6 次并发失败即清锁,正确口令立即可登);
                    // 已过期(正常由 checkLocked 清除,此处兜底)按新计数起步。
                    return clock.instant().isBefore(current.lockedUntil())
                            ? current : new Attempt(1, null);
                }
                int failures = (current == null ? 0 : current.failures()) + 1;
                if (failures >= MAX_LOGIN_FAILURES) {
                    return new Attempt(0, clock.instant().plus(lockDuration));
                }
                return new Attempt(failures, null);
            });
        }

        /** 登录成功清零计数。 */
        void clear(String username) {
            attempts.remove(username);
        }
    }
}