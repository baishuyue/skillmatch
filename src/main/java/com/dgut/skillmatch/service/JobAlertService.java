package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobAlert;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.JobAlertDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.ValidationUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 岗位订阅服务(F-04):学生把岗位库筛选条件存为订阅
 * (同用户同条件幂等,重复保存指向已有订阅);
 * 我的订阅列表带「新匹配岗位数」(自订阅时间起发布的已发布岗位);
 * 保存/取消/启停均限本人(STUDENT)并写审计;
 * 别人的订阅不可见、不可改(AUTH-005)。
 */
public class JobAlertService {
    private final AccessService access;
    private final TransactionManager tx;
    private final JobAlertDao jobAlertDao;
    private final JobCategoryDao jobCategoryDao;
    private final AuditLogDao auditLogDao;

    public JobAlertService(AccessService access, TransactionManager tx,
                           JobAlertDao jobAlertDao, JobCategoryDao jobCategoryDao,
                           AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.jobAlertDao = jobAlertDao;
        this.jobCategoryDao = jobCategoryDao;
        this.auditLogDao = auditLogDao;
    }

    /** 保存条件(岗位库筛选转存;空值 = 不限;salary 界面暂无输入位,API 可带)。 */
    public record AlertConditions(Long categoryId, String city, Integer salaryMin,
                                   Integer salaryMax, EmploymentType employmentType,
                                   RemotePreference remotePreference) {
    }

    /** 我的订阅行:订阅 + 类别名 + 新匹配岗位数(停用订阅不计数)。 */
    public record AlertView(JobAlert alert, String categoryName, long newMatchCount) {
    }

    /** 保存结果:created=true 新建;false 幂等命中已有订阅(不另起一行)。 */
    public record SaveResult(long alertId, boolean created) {
    }

    /** 保存订阅(仅学生)。同用户同条件已有订阅 → 直接返回该订阅,不另起一行。 */
    public SaveResult save(Session session, AlertConditions conditions) {
        access.requireRole(session, Role.STUDENT);
        AlertConditions safe = conditions == null
                ? new AlertConditions(null, null, null, null, null, null) : conditions;
        String city = normalizeCity(safe.city());
        ValidationUtils.requireSalaryRange(safe.salaryMin(), safe.salaryMax());
        Long categoryId = safe.categoryId();
        if (categoryId != null && categoryId <= 0) {
            throw new ValidationException("岗位类别不存在");
        }
        if (categoryId != null && jobCategoryDao.findById(categoryId).isEmpty()) {
            throw new ValidationException("岗位类别不存在");
        }
        RemotePreference remote = safe.remotePreference() == null
                ? RemotePreference.ANY : safe.remotePreference();
        Long finalCategoryId = categoryId;
        EmploymentType employment = safe.employmentType();
        Integer salaryMin = safe.salaryMin();
        Integer salaryMax = safe.salaryMax();
        return tx.inTransaction(conn -> {
            JobAlert existing = jobAlertDao
                    .findSameConditions(conn, session.userId(), finalCategoryId, city,
                            salaryMin, salaryMax, employment, remote)
                    .orElse(null);
            if (existing != null) {
                return new SaveResult(existing.id(), false);
            }
            long alertId = jobAlertDao.insert(conn, session.userId(), finalCategoryId,
                    city, salaryMin, salaryMax, employment, remote);
            auditSave(conn, session, alertId, finalCategoryId, city, salaryMin,
                    salaryMax, employment, remote);
            return new SaveResult(alertId, true);
        });
    }

    /** 我的订阅列表(仅学生本人;最新在前;停用订阅 newMatchCount=0)。 */
    public List<AlertView> myAlerts(Session session) {
        access.requireRole(session, Role.STUDENT);
        List<JobAlert> alerts = jobAlertDao.listByUser(session.userId());
        List<AlertView> views = new ArrayList<>();
        for (JobAlert alert : alerts) {
            long count = alert.enabled() ? jobAlertDao.countNewMatches(alert) : 0;
            views.add(new AlertView(alert, categoryNameOf(alert), count));
        }
        return views;
    }

    /** 取消订阅(仅本人;整行删除;审计 JOB_ALERT_CANCEL)。 */
    public void cancel(Session session, long alertId) {
        access.requireRole(session, Role.STUDENT);
        JobAlert alert = requireOwnAlert(session, alertId);
        tx.inTransaction(conn -> {
            jobAlertDao.delete(conn, alert.id());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("conditions", describe(alert, categoryNameOf(alert)));
            auditLogDao.insert(conn, session.userId(), "JOB_ALERT_CANCEL", "job_alert",
                    alert.id(), JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 启用/停用订阅(仅本人;停用后不参与首页提醒;审计 JOB_ALERT_TOGGLE)。 */
    public void setEnabled(Session session, long alertId, boolean enabled) {
        access.requireRole(session, Role.STUDENT);
        JobAlert alert = requireOwnAlert(session, alertId);
        tx.inTransaction(conn -> {
            jobAlertDao.updateEnabled(conn, alert.id(), enabled);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("enabled", enabled);
            auditLogDao.insert(conn, session.userId(), "JOB_ALERT_TOGGLE", "job_alert",
                    alert.id(), JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 订阅条件的界面文案(我的订阅列表/首页提醒共用)。 */
    public static String describe(JobAlert alert, String categoryName) {
        StringBuilder text = new StringBuilder();
        text.append("类别:").append(categoryName == null || categoryName.isBlank()
                ? "不限" : categoryName);
        text.append(" · 城市:").append(alert.city() == null || alert.city().isBlank()
                ? "不限" : alert.city());
        text.append(" · 月薪:").append(salaryText(alert.salaryMin(), alert.salaryMax()));
        text.append(" · 用工:").append(alert.employmentType() == null
                ? "不限" : alert.employmentType().label());
        text.append(" · 办公:").append(alert.remotePreference() == RemotePreference.ANY
                ? "不限" : alert.remotePreference().label());
        return text.toString();
    }

    private static String salaryText(Integer min, Integer max) {
        if (min == null && max == null) {
            return "不限";
        }
        if (max == null) {
            return min + " 元/月起";
        }
        if (min == null) {
            return "≤ " + max + " 元/月";
        }
        return min + "-" + max + " 元/月";
    }

    // ------------------------------------------------------------ 内部

    /** 订阅必须存在且属于本人,否则 AUTH-005(别人的订阅不可改)。 */
    private JobAlert requireOwnAlert(Session session, long alertId) {
        JobAlert alert = jobAlertDao.findById(alertId).orElse(null);
        if (alert == null) {
            throw new ValidationException("订阅不存在");
        }
        if (alert.userId() != session.userId()) {
            throw new AuthorizationException("AUTH-005", "你没有权限查看该学生的信息");
        }
        return alert;
    }

    private void auditSave(Connection conn, Session session, long alertId,
                           Long categoryId, String city, Integer salaryMin,
                           Integer salaryMax, EmploymentType employment,
                           RemotePreference remote) throws SQLException {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("operator", session.username());
        detail.put("categoryId", categoryId);
        detail.put("city", city);
        detail.put("salaryMin", salaryMin);
        detail.put("salaryMax", salaryMax);
        detail.put("employmentType", employment == null ? null : employment.name());
        detail.put("remotePreference", remote.name());
        auditLogDao.insert(conn, session.userId(), "JOB_ALERT_SAVE", "job_alert",
                alertId, JsonUtils.toJson(detail));
    }

    private String categoryNameOf(JobAlert alert) {
        if (alert.categoryId() == null) {
            return null;
        }
        return jobCategoryDao.findById(alert.categoryId())
                .map(JobCategory::name).orElse(null);
    }

    private static String normalizeCity(String city) {
        if (city == null || city.isBlank()) {
            return null;
        }
        String trimmed = city.trim();
        ValidationUtils.requireLength(trimmed, "城市", 2, 20);
        return trimmed;
    }
}