package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.service.Session;

/**
 * 会话状态(UI 层):
 * - 当前登录者(登录后非空);
 * - 老师/管理员「学生工作区」的目标学生(从数据看板明细行进入,
 *   E.15/E.21:横幅显示 辅导模式/测试模式 + 学生姓名与学号)。
 */
public final class SessionManager {
    private Session session;
    private AccountStatusEdits accountStatusEdits;
    private JobComparisonSelection comparison;
    private JobBookmark jobBookmark;
    private Long targetStudentId;
    private String targetStudentNo;
    private String targetStudentName;
    private final java.util.Set<Runnable> scopedViewClosers = new java.util.LinkedHashSet<>();
    private Runnable clearIndependentViews = () -> {};

    /** 独立窗口不在主场景树内，切换账号或工作区时必须主动清空。 */
    void onContextChange(Runnable clearViews) {
        clearIndependentViews = clearViews;
    }

    /** Keep short-lived private dialogs scoped to their original session/workspace. FX thread only. */
    Runnable whileContextActive(Runnable closeView) {
        scopedViewClosers.add(closeView);
        return () -> scopedViewClosers.remove(closeView);
    }

    private void clearViews() {
        for (Runnable close : java.util.List.copyOf(scopedViewClosers)) close.run();
        clearIndependentViews.run();
    }

    public void login(Session session) {
        this.jobBookmark = null;
        this.session = session;
        // A new login never inherits pending writes or receipts, even for the same account.
        this.accountStatusEdits = role() == Role.ADMIN ? new AccountStatusEdits() : null;
        this.comparison = role() == Role.STUDENT ? new JobComparisonSelection() : null;
        clearTarget();
    }

    public void logout() {
        this.jobBookmark = null;
        this.session = null;
        this.accountStatusEdits = null;
        this.comparison = null;
        clearTarget();
    }

    /** 每次登录均换一个新对比栏，避免跨账号保留选择，旧异步任务也不会修改新会话。 */
    JobComparisonSelection comparison() {
        return targetStudentId == null ? comparison : null;
    }

    /** 仅学生本次登录的最后一次成功查询及定位行。不留存岗位内容、收藏或未提交的输入。 */
    record JobBookmark(JobSearch search, Long selectedId) {}

    JobBookmark jobBookmark() {
        return comparison() == null ? null : jobBookmark;
    }

    void rememberJobs(JobComparisonSelection owner, JobSearch search, Long selectedId) {
        if (owner != null && owner == comparison()) {
            jobBookmark = new JobBookmark(search, selectedId);
        }
    }

    AccountStatusEdits accountStatusEdits(Session owner) {
        return owner == session ? accountStatusEdits : null;
    }

    public Session session() {
        return session;
    }

    public Role role() {
        return session == null ? null : session.role();
    }

    public Long targetStudentId() {
        return targetStudentId;
    }

    /** 打开学生工作区(老师辅导 / 管理员测试)。 */
    public void openStudent(long studentId, String studentNo, String name) {
        clearViews();
        this.targetStudentId = studentId;
        this.targetStudentNo = studentNo;
        this.targetStudentName = name;
    }

    public void clearTarget() {
        clearViews();
        this.targetStudentId = null;
        this.targetStudentNo = null;
        this.targetStudentName = null;
    }

    /** E.15 模式横幅:老师=辅导模式,管理员=测试模式;无目标学生返回 null。 */
    public String modeBanner() {
        if (session == null || targetStudentId == null) {
            return null;
        }
        String who = targetStudentName + "(" + targetStudentNo + ")";
        return session.role() == Role.ADMIN ? "测试模式 — " + who : "辅导模式 — " + who;
    }
}