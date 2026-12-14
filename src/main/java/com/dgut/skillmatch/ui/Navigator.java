package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.llm.AiTask;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.service.JobAlertService;
import com.dgut.skillmatch.service.Session;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

/**
 * 页面路由(E.21):
 * - 登录前:登录页 / 注册页(整场景);
 * - 登录后:主布局(顶栏 + 左侧角色导航 + 内容区),内容页按角色切换;
 * - 老师/管理员的「学生工作区」:从数据看板进入学生数据页,
 *   切换目标学生后由 MainLayoutController 显示模式横幅。
 */
public final class Navigator {
    private final AppContext ctx;
    private final SessionManager sessions;
    private final DatabaseMonitorWindow databaseWindow;
    /** 场景根:登录页/主布局都替换这唯一节点,样式表不丢。 */
    private final StackPane root = new StackPane();
    private MainLayoutController main;
    private Page currentPage;

    public Navigator(AppContext ctx, SessionManager sessions, Stage stage) {
        this.ctx = ctx;
        this.sessions = sessions;
        this.databaseWindow = new DatabaseMonitorWindow(stage, sessions, ctx.databaseMonitorService());
        sessions.onContextChange(databaseWindow::close);
        Scene scene = stage.getScene();
        if (scene == null) {
            scene = new Scene(root, 1200, 780);
            stage.setScene(scene);
        } else {
            // 沿用启动页的窗口尺寸与位置（包括用户手动调整的大小）。
            scene.setRoot(root);
        }
        SkillMatchApp.applyTheme(scene);
    }

    public AppContext context() {
        return ctx;
    }

    public SessionManager sessions() {
        return sessions;
    }

    public Session session() {
        return sessions.session();
    }

    // ------------------------------------------------------------ 场景切换

    /** 登录页(同时清空会话)。 */
    public void showLogin() {
        sessions.logout();
        ViewLoader.Loaded loaded = ViewLoader.load("login.fxml", ctx, sessions);
        root.getChildren().setAll(loaded.root());
        main = null;
        currentPage = null;
    }

    /** 注册页(不登录)。 */
    public void showRegister() {
        ViewLoader.Loaded loaded = ViewLoader.load("register.fxml", ctx, sessions);
        root.getChildren().setAll(loaded.root());
        main = null;
        currentPage = null;
    }

    /** 登录成功 → 主布局 + 角色默认页。 */
    public void openMain() {
        ViewLoader.Loaded loaded = ViewLoader.load("main-layout.fxml", ctx, sessions);
        main = (MainLayoutController) loaded.controller();
        root.getChildren().setAll(loaded.root());
        main.bind(this);
        if (sessions.role() == Role.STUDENT) {
            home();
        } else {
            dashboard();
        }
    }

    /** 学生工作区:老师/管理员从看板进入某个学生的数据页。 */
    public void openStudent(long studentId, String studentNo, String name) {
        sessions.openStudent(studentId, studentNo, name);
        main.bind(this);
        profile();
    }

    /** 退出学生工作区,回到数据看板。 */
    public void exitStudent() {
        sessions.clearTarget();
        main.bind(this);
        dashboard();
    }

    // ------------------------------------------------------------ 内容页路由

    public void home() {
        swap("首页", "home", new HomePage(ctx, sessions));
    }

    public void profile() {
        swap("基本信息", "profile", new ProfilePage(ctx, sessions));
    }

    public void skills() {
        swap("技能画像", "skills", new SkillsPage(ctx, sessions));
    }

    public void projects() {
        swap("项目经历", "projects", new ProjectsPage(ctx, sessions));
    }

    public void experiences() {
        swap("实习经历", "experiences", new ExperiencesPage(ctx, sessions));
    }

    public void certificates() {
        swap("证书荣誉", "certificates", new CertificatesPage(ctx, sessions));
    }

    public void preference() {
        swap("求职偏好", "preference", new PreferencePage(ctx, sessions));
    }

    public void jobs() {
        swap("岗位库", "jobs", new JobListPage(ctx, sessions));
    }

    /** 岗位库(带订阅条件预填,F-04 首页提醒/我的订阅跳转用)。 */
    public void jobs(JobAlertService.AlertConditions conditions) {
        swap("岗位库", "jobs", new JobListPage(ctx, sessions, conditions));
    }

    /** 我的岗位订阅(F-04,仅学生导航;服务层 AUTH-004 兜底)。 */
    public void jobAlerts() {
        swap("我的订阅", "job-alerts", new JobAlertPage(ctx, sessions));
    }

    /** 私人记录入口；岗位详情带入岗位，侧栏直接打开列表。 */
    public void applicationTracker(com.dgut.skillmatch.model.Job job) {
        if (sessions.role() == Role.STUDENT) {
            swap("求职进度", "applications", new ApplicationTrackerPage(ctx, sessions, job));
        }
    }

    void jobComparison() {
        if (sessions.role() == Role.STUDENT && !viewingStudent()) {
            swap("岗位对比", "jobs", new JobComparisonPage(ctx, sessions));
        }
    }

    public void jobDetail(long jobId) {
        swap("岗位详情", "jobs", new JobDetailPage(ctx, sessions, jobId));
    }

    public void recommendation() {
        swap("智能推荐", "recommendation", new RecommendationPage(ctx, sessions));
    }

    /** 简历诊断(P8-D):学生本人可诊断,老师经学生工作区只读。 */
    public void resumeAnalysis() {
        swap("简历诊断", "resume-analysis", new ResumeAnalysisPage(ctx, sessions));
    }

    /** 简历导出(F-03,仅学生导航;服务层限学生本人)。 */
    public void resumeExport() {
        swap("简历导出", "resume-export", new ResumeExportPage(ctx, sessions));
    }

    public void competitiveness() {
        swap("竞争力分析", "competitiveness", new CompetitivenessPage(ctx, sessions));
    }

    public void matchDetail(long runId, long jobId) {
        swap("匹配详情", "recommendation",
                new MatchDetailPage(ctx, sessions, runId, jobId));
    }

    public void learningPath() {
        swap("学习路径", "path", new LearningPathPage(ctx, sessions));
    }

    public void aiAssistant() {
        swap("AI 助手", "ai", new AiAssistantPage(ctx, sessions, null, null, null));
    }

    /** 从匹配详情等入口带上下文进入 AI 助手。 */
    public void aiAssistant(Long runId, Long jobId, AiTask task) {
        swap("AI 助手", "ai", new AiAssistantPage(ctx, sessions, runId, jobId, task));
    }

    public void history() {
        swap("推荐历史", "history", new HistoryPage(ctx, sessions));
    }

    public void dashboard() {
        swap("数据看板", "dashboard", new DashboardPage(ctx, sessions));
    }

    public void jobAdmin() {
        swap("岗位管理", "job-admin", new JobAdminPage(ctx, sessions));
    }

    public void dictAdmin() {
        swap("技能与专业管理", "dict-admin", new DictionaryAdminPage(ctx, sessions));
    }

    public void userAdmin() {
        swap("用户管理", "user-admin", new UserAdminPage(ctx, sessions));
    }

    /** 审计与 AI 用量(F-01,仅管理员导航;服务层 AUTH-004 兜底)。 */
    public void auditUsage() {
        swap("审计与 AI 用量", "audit-usage", new AuditAdminPage(ctx, sessions));
    }

    /** 独立窗口不替换当前页面，也不延续学生工作区。 */
    public void databaseMonitor() {
        if (main != null && sessions.role() == Role.ADMIN && !viewingStudent()) databaseWindow.open();
    }

    javafx.beans.property.ReadOnlyBooleanProperty databaseBusy() {
        return databaseWindow.busyProperty();
    }

    public void interests() {
        swap("收藏与意向", "interest", new InterestPage(ctx, sessions));
    }

    // ------------------------------------------------------------ 工具

    /**
     * 当前查看学生的 id:工作区目标学生优先,否则学生本人。
     * 会访问数据库,只允许在 UI.db 的后台任务里调用。
     */
    public long workingStudentId() {
        Long target = sessions.targetStudentId();
        if (target != null) {
            return target;
        }
        if (sessions.role() == Role.ADMIN) {
            throw new ValidationException("请先从数据看板选择学生");
        }
        return ctx.studentDao().findByUserId(sessions.session().userId())
                .map(Student::id)
                .orElseThrow(() -> new ValidationException("当前账号没有学生档案"));
    }

    /** 老师/管理员是否在学生工作区(决定页面横幅与按钮可见性)。 */
    public boolean viewingStudent() {
        return sessions.targetStudentId() != null;
    }

    /** 切页:标题 + 内容 + 导航高亮,再让页面异步加载。 */
    private void swap(String title, String route, Page page) {
        if (main == null) {
            return;
        }
        page.build();
        main.setPage(title, route, page);
        currentPage = page;
        page.refresh();
    }

    /** 新页面可能还没挂到 ScrollPane 的 Scene，不能用 getScene() 判断快速查询是否仍然有效。 */
    boolean isCurrent(Page page) {
        return currentPage == page;
    }

    /** 页面内部局部刷新后仍需高亮的路由名(默认当前页路由)。 */
    void highlight(String route) {
        if (main != null) {
            main.highlight(route);
        }
    }

    /** 把节点换成可滚动的(长页面用)。 */
    static ScrollPane scrollable(Node content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        pane.setFitToHeight(false);
        pane.setMinSize(0, 0);
        pane.getStyleClass().add("page-scroll");
        return pane;
    }
}