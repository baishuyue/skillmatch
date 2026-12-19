package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.ApplicationEvent;
import com.dgut.skillmatch.model.ApplicationStage;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.ApplicationEventDao;
import com.dgut.skillmatch.repository.StudentDao;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 学生本人维护的求职手账。无代填入口，不投递简历，不通知用人单位。
 * 允许中途开始记录、补记和改正阶段；已归档的岗位可继续已有记录，不能新建。
 */
public final class ApplicationTrackerService {
    public static final int NOTE_LIMIT = 240;
    private final AccessService access;
    private final TransactionManager tx;
    private final StudentDao students;
    private final ApplicationEventDao events;

    public ApplicationTrackerService(AccessService access, TransactionManager tx,
                                     StudentDao students, ApplicationEventDao events) {
        this.access = access;
        this.tx = tx;
        this.students = students;
        this.events = events;
    }

    /** 应用与本地数据库采用北京时间；不受运行机器默认时区影响。 */
    public static LocalDate today() {
        return LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
    }

    public List<ApplicationEvent> board(Session session) {
        return events.board(owner(session));
    }

    public long dueCount(Session session) {
        return events.dueCount(owner(session), today());
    }

    public List<ApplicationEvent> history(Session session, long jobId) {
        return events.history(owner(session), jobId);
    }

    /** expectedId 是页面所见的最新事件号，0 表示首次记录。完全相同的快照不重复写入。 */
    public boolean save(Session session, long jobId, long expectedId, ApplicationStage stage,
                        LocalDate followUpOn, String note) {
        long studentId = owner(session);
        String text = note == null || note.isBlank() ? null : note.strip();
        if (stage == null) {
            throw new ValidationException("请选择求职阶段");
        }
        if (text != null && text.codePointCount(0, text.length()) > NOTE_LIMIT) {
            throw new ValidationException("备注不能超过 " + NOTE_LIMIT + " 个字");
        }
        if (followUpOn != null && stage.finished()) {
            throw new ValidationException("已结束的求职记录不需要安排跟进");
        }
        return tx.inTransaction(conn -> {
            ApplicationEvent latest = checkVersion(conn, session, studentId, jobId, expectedId);
            if (latest == null && !events.published(conn, jobId)) {
                throw new ValidationException("只能为招聘中的岗位新建求职记录");
            }
            // Compare against the locked latest event, not the editor's copy: an existing
            // overdue reminder may stay due while its student updates the stage or notes.
            if (followUpOn != null && (followUpOn.getYear() > 9999
                    || (followUpOn.isBefore(today())
                    && (latest == null || !followUpOn.equals(latest.followUpOn()))))) {
                throw new ValidationException("新设或改期的跟进日期请选择今天或以后");
            }
            if (latest != null && latest.stage() == stage
                    && Objects.equals(latest.followUpOn(), followUpOn)
                    && Objects.equals(latest.note(), text)) {
                return false;
            }
            events.append(conn, studentId, jobId, stage, followUpOn, text);
            return true;
        });
    }

    /** 清除本人此岗位的所有记录及笔记，不影响收藏和校内求职意向。 */
    public void remove(Session session, long jobId, long expectedId) {
        long studentId = owner(session);
        tx.inTransaction(conn -> {
            if (expectedId <= 0) {
                throw new ValidationException("请先选择要删除的记录");
            }
            checkVersion(conn, session, studentId, jobId, expectedId);
            events.deleteAllForJob(conn, studentId, jobId);
            return null;
        });
    }

    private long owner(Session session) {
        access.requireRole(session, Role.STUDENT);
        return students.findByUserId(session.userId())
                .orElseThrow(() -> new ValidationException("请先创建学生档案"))
                .id();
    }

    private ApplicationEvent checkVersion(Connection conn, Session session, long studentId,
                                          long jobId, long expectedId) throws SQLException {
        if (!events.lockOwner(conn, studentId, session.userId())) {
            throw new ValidationException("学生档案已变更，请重新登录");
        }
        ApplicationEvent latest = events.latest(conn, studentId, jobId).orElse(null);
        if ((latest == null ? 0 : latest.id()) != expectedId) {
            throw new BusinessException("BIZ-TRACK-STALE", "进度已变更，请刷新后再试");
        }
        return latest;
    }
}
