package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.ActionGuidance.Kind;
import com.dgut.skillmatch.recommendation.RequirementAudit;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 可选的个人七天记录。只接受三个自报标记；目标技能、动作、起止时间均不可由客户端提交。
 * 不进入画像、学习路径、LLM、导出或排名。时间均为 MySQL 的 UTC，非设备时钟。
 */
public final class ActionJournalService {
    public record Focus(Kind kind, long skillId, String skillName, String check) {}
    public record Proof(boolean work, boolean steps, boolean checked) {
        public boolean ready() { return work && steps && checked; }
        public int count() { return (work ? 1 : 0) + (steps ? 1 : 0) + (checked ? 1 : 0); }
    }

    public enum State { OPEN, OVERDUE, WITHIN_WEEK, AFTER_WEEK }
    public record Entry(long id, long revision, Kind kind, long skillId, Proof proof,
                        LocalDateTime startedUtc, LocalDateTime readyUtc, LocalDateTime nowUtc) {
        public LocalDateTime dueUtc() { return startedUtc.plusHours(168); }
        public State state() {
            if (readyUtc == null) return nowUtc.isAfter(dueUtc()) ? State.OVERDUE : State.OPEN;
            return readyUtc.isAfter(dueUtc()) ? State.AFTER_WEEK : State.WITHIN_WEEK;
        }
        public boolean matches(Focus focus) {
            return focus != null && focus.kind() == kind && focus.skillId() == skillId;
        }
    }

    public record View(boolean available, Focus focus, Entry entry) {}
    public record Summary(long runId, long jobId, String title, Entry entry) {}
    private record Target(long studentId, long runId, long jobId, Focus focus) {}
    private final AccessService access;
    private final TransactionManager tx;

    public ActionJournalService(AccessService access, TransactionManager tx) {
        this.access = access;
        this.tx = tx;
    }

    public View view(Session session, long runId, long jobId) {
        access.requireRole(session, Role.STUDENT);
        return tx.inTransaction(c -> {
            Target target = target(c, session, runId, jobId, false);
            if (!installed(c)) return new View(false, target.focus(), null);
            return new View(true, target.focus(), find(c, target));
        });
    }

    public Entry start(Session session, long runId, long jobId) {
        access.requireRole(session, Role.STUDENT);
        return tx.inTransaction(c -> {
            Target t = target(c, session, runId, jobId, true);
            if (t.focus() == null) throw new ValidationException("请先核对本次推荐的申请条件和必需技能");
            Entry current = find(c, t);
            if (current != null) {
                if (!current.matches(t.focus())) throw changed();
                return current; // 重试不会重置计时或覆盖自报
            }
            try (var ps = c.prepareStatement("""
                    INSERT INTO action_journal (run_id,job_id,student_id,action_kind,skill_id,started_utc)
                    VALUES (?,?,?,?,?,UTC_TIMESTAMP(6))
                    """)) {
                ps.setLong(1, runId);
                ps.setLong(2, jobId);
                ps.setLong(3, t.studentId());
                ps.setString(4, t.focus().kind().name());
                ps.setLong(5, t.focus().skillId());
                ps.executeUpdate();
            }
            return find(c, t);
        });
    }

    public Entry save(Session session, long runId, long jobId, long id, long revision, Proof proof) {
        access.requireRole(session, Role.STUDENT);
        if (proof == null) throw new ValidationException("请核对三个自报项目");
        return tx.inTransaction(c -> {
            Target t = target(c, session, runId, jobId, true);
            Entry current = find(c, t);
            if (current == null || current.id() != id || current.revision() != revision
                    || !current.matches(t.focus())) throw changed();
            if (current.proof().equals(proof)) return current;
            try (var ps = c.prepareStatement("""
                    UPDATE action_journal SET has_work=?, has_steps=?, has_check=?,
                        ready_utc=IF(?,COALESCE(ready_utc, UTC_TIMESTAMP(6)),NULL), revision=revision+1
                    WHERE id=? AND revision=? AND student_id=? AND run_id=? AND job_id=?
                    """)) {
                ps.setBoolean(1, proof.work());
                ps.setBoolean(2, proof.steps());
                ps.setBoolean(3, proof.checked());
                ps.setBoolean(4, proof.ready());
                ps.setLong(5, id);
                ps.setLong(6, revision);
                ps.setLong(7, t.studentId());
                ps.setLong(8, runId);
                ps.setLong(9, jobId);
                if (ps.executeUpdate() != 1) throw changed();
            }
            return find(c, t);
        });
    }

    /** 即使建议版本更新不再匹配，用户仍能删除原有记录。 */
    public void clear(Session session, long runId, long jobId, long id, long revision) {
        access.requireRole(session, Role.STUDENT);
        tx.inTransaction(c -> {
            Target t = target(c, session, runId, jobId, true);
            try (var ps = c.prepareStatement("""
                    DELETE FROM action_journal WHERE id=? AND revision=? AND student_id=? AND run_id=? AND job_id=?
                    """)) {
                ps.setLong(1, id);
                ps.setLong(2, revision);
                ps.setLong(3, t.studentId());
                ps.setLong(4, runId);
                ps.setLong(5, jobId);
                if (ps.executeUpdate() != 1) throw changed();
            }
            return null;
        });
    }

    /** 本人的历史记录从新到旧；仅收翻页游标，不收学生 ID。 */
    public List<Summary> history(Session session, long beforeId) {
        access.requireRole(session, Role.STUDENT);
        return tx.inTransaction(c -> {
            long owner = owner(c, session);
            if (!installed(c)) return List.of();
            try (var ps = c.prepareStatement("""
                    SELECT a.*,UTC_TIMESTAMP(6) AS now_utc,j.title FROM action_journal a
                    JOIN match_results m ON m.run_id=a.run_id AND m.job_id=a.job_id AND m.student_id=a.student_id
                    JOIN recommendation_runs r ON r.id=m.run_id AND r.student_id=m.student_id
                    JOIN jobs j ON j.id=m.job_id
                    WHERE a.student_id=? AND a.id<? ORDER BY a.id DESC LIMIT 6
                    """)) {
                ps.setLong(1, owner);
                ps.setLong(2, beforeId);
                var list = new ArrayList<Summary>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) list.add(new Summary(rs.getLong("run_id"), rs.getLong("job_id"),
                            rs.getString("title"), entry(rs)));
                }
                return List.copyOf(list);
            }
        });
    }

    // 不能用可授权给辅导员/管理员的 checkStudentAccess(READ)。同一事务内锁定有效角色与归属。
    private static long owner(Connection c, Session session) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT s.id FROM students s JOIN users u ON s.user_id=u.id
                WHERE u.id=? AND u.username=? AND u.role='STUDENT' AND u.status='ACTIVE' FOR SHARE
                """)) {
            ps.setLong(1, session.userId());
            ps.setString(2, session.username());
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) throw denied();
                return rs.getLong(1);
            }
        }
    }

    private static Target target(Connection c, Session session, long runId, long jobId, boolean write)
            throws SQLException {
        long student = owner(c, session);
        try (var ps = c.prepareStatement("""
                SELECT m.explanation FROM match_results m JOIN recommendation_runs r
                ON m.run_id=r.id AND m.student_id=r.student_id
                WHERE m.run_id=? AND m.job_id=? AND m.student_id=?
                """ + (write ? " FOR UPDATE" : " FOR SHARE"))) {
            ps.setLong(1, runId);
            ps.setLong(2, jobId);
            ps.setLong(3, student);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) throw denied();
                var focus = RequirementAudit.readStored(jobId, rs.getString(1)).map(ActionGuidance::plan)
                        .filter(p -> p.kind() == Kind.PRACTICE || p.kind() == Kind.PORTFOLIO)
                        .filter(p -> p.focus().id() > 0)
                        .map(p -> new Focus(p.kind(), p.focus().id(), p.focus().name(), p.check())).orElse(null);
                if (write && !installed(c)) throw new ValidationException("此数据库尚未启用个人记录");
                return new Target(student, runId, jobId, focus);
            }
        }
    }

    private static boolean installed(Connection c) throws SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery("""
                SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE()
                AND table_name='action_journal' AND table_type='BASE TABLE'
                """)) {
            return rs.next();
        }
    }

    private static Entry find(Connection c, Target t) throws SQLException {
        try (var ps = c.prepareStatement("""
                SELECT a.*,UTC_TIMESTAMP(6) AS now_utc FROM action_journal a
                WHERE a.run_id=? AND a.job_id=? AND a.student_id=?
                """)) {
            ps.setLong(1, t.runId());
            ps.setLong(2, t.jobId());
            ps.setLong(3, t.studentId());
            try (var rs = ps.executeQuery()) {
                return rs.next() ? entry(rs) : null;
            }
        }
    }

    private static Entry entry(ResultSet rs) throws SQLException {
        return new Entry(rs.getLong("id"), rs.getLong("revision"),
                Kind.valueOf(rs.getString("action_kind")), rs.getLong("skill_id"),
                new Proof(rs.getBoolean("has_work"), rs.getBoolean("has_steps"), rs.getBoolean("has_check")),
                rs.getObject("started_utc", LocalDateTime.class), rs.getObject("ready_utc", LocalDateTime.class),
                rs.getObject("now_utc", LocalDateTime.class));
    }

    private static AuthorizationException denied() {
        return new AuthorizationException("AUTH-005", "只能访问本人这次推荐的记录");
    }

    private static ValidationException changed() {
        return new ValidationException("记录或建议已变化，请重新打开核对");
    }
}
