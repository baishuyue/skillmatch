package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.InterestType;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobInterestDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.util.ValidationUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * 收藏与求职意向(E.12/E.22):
 * 写入仅学生本人(对自己的数据);读取 STUDENT 本人或 ADMIN(辅导员被拒,2.4)。
 */
public class JobInterestService {
    private final AccessService access;
    private final TransactionManager tx;
    private final JobDao jobDao;
    private final JobInterestDao interestDao;
    private final StudentDao studentDao;

    public JobInterestService(AccessService access, TransactionManager tx, JobDao jobDao,
                              JobInterestDao interestDao, StudentDao studentDao) {
        this.access = access;
        this.tx = tx;
        this.jobDao = jobDao;
        this.interestDao = interestDao;
        this.studentDao = studentDao;
    }

    /** 收藏岗位(仅 PUBLISHED)。重复收藏 → BIZ-004。 */
    public void addFavorite(Session session, long jobId) {
        access.requireRole(session, Role.STUDENT);
        long own = ownStudentId(session);
        tx.inTransaction(conn -> {
            requirePublished(conn, jobId);
            if (interestDao.existsActive(conn, own, jobId, InterestType.FAVORITE)) {
                throw new BusinessException("BIZ-004", "已收藏该岗位");
            }
            interestDao.insertFavorite(conn, own, jobId, null);
            return null;
        });
    }

    public void removeFavorite(Session session, long jobId) {
        access.requireRole(session, Role.STUDENT);
        long own = ownStudentId(session);
        tx.inTransaction(conn -> {
            interestDao.deleteFavorite(conn, own, jobId);
            return null;
        });
    }

    /** 提交求职意向(仅 PUBLISHED;撤回后再次提交会重新激活)。 */
    public void submitIntention(Session session, long jobId, String note) {
        access.requireRole(session, Role.STUDENT);
        ValidationUtils.requireMaxLength(note, "意向备注", 200);
        long own = ownStudentId(session);
        tx.inTransaction(conn -> {
            requirePublished(conn, jobId);
            interestDao.insertIntention(conn, own, jobId,
                    note == null ? null : note.trim());
            return null;
        });
    }

    /** 撤回求职意向(状态置 WITHDRAWN,保留痕迹)。 */
    public void withdrawIntention(Session session, long jobId) {
        access.requireRole(session, Role.STUDENT);
        long own = ownStudentId(session);
        tx.inTransaction(conn -> {
            interestDao.withdrawIntention(conn, own, jobId);
            return null;
        });
    }

    /** 学生的收藏/意向列表(STUDENT 本人或 ADMIN;辅导员被拒)。 */
    public List<JobInterestDao.InterestItem> listInterests(Session session, long studentId) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        return interestDao.listByStudent(studentId);
    }

    /** 管理端只读总览(E.22)。 */
    public List<JobInterestDao.AdminInterestItem> listAllForAdmin(Session session) {
        access.requireRole(session, Role.ADMIN);
        return interestDao.listAllForAdmin();
    }

    /** 学生是否已收藏/已提交意向(岗位详情页按钮状态)。 */
    public record InterestState(boolean favorited, boolean intended) {
    }

    public InterestState getInterestState(Session session, long jobId) {
        access.requireRole(session, Role.STUDENT);
        long own = ownStudentId(session);
        return new InterestState(
                interestDao.existsActive(own, jobId, InterestType.FAVORITE),
                interestDao.existsActive(own, jobId, InterestType.INTENTION));
    }

    private void requirePublished(Connection conn, long jobId) throws SQLException {
        JobStatus status = jobDao.lockStatusForShare(conn, jobId)
                .orElseThrow(() -> new ValidationException("岗位不存在"));
        if (status != JobStatus.PUBLISHED) {
            throw new BusinessException("BIZ-003", "当前岗位状态不允许此操作");
        }
    }

    private long ownStudentId(Session session) {
        return studentDao.findByUserId(session.userId())
                .orElseThrow(() -> new ValidationException("学生档案不存在"))
                .id();
    }
}