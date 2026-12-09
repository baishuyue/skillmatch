package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;

/**
 * 会话状态(UI 层):
 * - 当前登录者(登录后非空);
 * - 老师/管理员「学生工作区」的目标学生(从数据看板明细行进入,
 *   E.15/E.21:横幅显示 辅导模式/测试模式 + 学生姓名与学号)。
 */
public final class SessionManager {
    private Session session;
    private Long targetStudentId;
    private String targetStudentNo;
    private String targetStudentName;

    public void login(Session session) {
        this.session = session;
        clearTarget();
    }

    public void logout() {
        this.session = null;
        clearTarget();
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
        this.targetStudentId = studentId;
        this.targetStudentNo = studentNo;
        this.targetStudentName = name;
    }

    public void clearTarget() {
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