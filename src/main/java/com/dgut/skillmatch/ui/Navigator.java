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
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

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
    private boolean registering;
    private static final int BACK_LIMIT = 40;
    private static final KeyCombination BACK = new KeyCodeCombination(KeyCode.LEFT, KeyCombination.ALT_DOWN);

    // 不缓存页面节点和数据库结果。返回时仍由原页面走服务校验，按书签恢复选中项。
    private record Route(String title, String section, Object parameter, Supplier<Page> create) {
        boolean sameAs(Route other) {
            return section.equals(other.section) && title.equals(other.title)
                    && Objects.equals(parameter, other.parameter);
        }
    }
    private record Visit(Route route, Consumer<Page> restore, double scroll) {}
    private final Deque<Visit> previous = new ArrayDeque<>();
    private Route current;
    private boolean routeChangeHeld;

    public Navigator(AppContext ctx, SessionManager sessions, Stage stage) {
        this.ctx = ctx;
        this.sessions = sessions;
        this.databaseWindow = new DatabaseMonitorWindow(stage, sessions, ctx.databaseMonitorService());
        sessions.onContextChange(() -> {
            databaseWindow.close();
            resetHistory();
        });
        root.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (BACK.match(event) && backTitle() != null) {
                back();
                event.consume();
            }
        });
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
        registering = false;
        ViewLoader.Loaded loaded = ViewLoader.load("login.fxml", ctx, sessions);
        root.getChildren().setAll(loaded.root());
        main = null;
        currentPage = null;
    }

    /** 注册页(不登录)。 */
    public void showRegister() {
        resetHistory();
        registering = true;
        ViewLoader.Loaded loaded = ViewLoader.load("register.fxml", ctx, sessions);
        root.getChildren().setAll(loaded.root());
        main = null;
        currentPage = null;
    }

    /** 登录成功 → 主布局 + 角色默认页。 */
    public void openMain() {
        resetHistory();
        registering = false;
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
        swap("首页", "home", () -> new HomePage(ctx, sessions));
    }

    public void profile() {
        swap("基本信息", "profile", () -> new ProfilePage(ctx, sessions));
    }

    public void skills() {
        swap("技能画像", "skills", () -> new SkillsPage(ctx, sessions));
    }

    void reviewMissingSkill(com.dgut.skillmatch.service.IndividualPreparation.MissingSkill skill, String roleLabel) {
        if (sessions.role() == Role.STUDENT && !viewingStudent()) {
            var review = new SkillsPage.Review(skill.id(), skill.name(), roleLabel);
            swap("技能画像", "skills", review, () -> new SkillsPage(ctx, sessions, review));
        }
    }

    public void projects() {
        swap("项目经历", "projects", () -> new ProjectsPage(ctx, sessions));
    }

    public void experiences() {
        swap("实习经历", "experiences", () -> new ExperiencesPage(ctx, sessions));
    }

    public void certificates() {
        swap("证书荣誉", "certificates", () -> new CertificatesPage(ctx, sessions));
    }

    public void preference() {
        swap("求职偏好", "preference", () -> new PreferencePage(ctx, sessions));
    }

    public void jobs() {
        jobs(null);
    }

    /** 岗位库(带订阅条件预填,F-04 首页提醒/我的订阅跳转用)。 */
    public void jobs(JobAlertService.AlertConditions conditions) {
        swap("岗位库", "jobs", conditions, () -> new JobListPage(ctx, sessions, conditions));
    }

    /** 我的岗位订阅(F-04,仅学生导航;服务层 AUTH-004 兜底)。 */
    public void jobAlerts() {
        swap("我的订阅", "job-alerts", () -> new JobAlertPage(ctx, sessions));
    }

    /** 私人记录入口；岗位详情带入岗位，侧栏直接打开列表。 */
    public void applicationTracker(com.dgut.skillmatch.model.Job job) {
        if (sessions.role() == Role.STUDENT) {
            swap("求职进度", "applications", job == null ? null : job.id(), () -> new ApplicationTrackerPage(ctx, sessions, job));
        }
    }

    void practiceJournal(ApplicationTrackerPage.PracticeEntry entry) {
        if (sessions.session() != null && sessions.role() == Role.STUDENT && !viewingStudent())
            swap("求职进度", "applications", entry,
                    () -> new ApplicationTrackerPage(ctx, sessions, null, entry));
    }

    void jobComparison() {
        if (sessions.role() == Role.STUDENT && !viewingStudent()) {
            swap("岗位对比", "jobs", () -> new JobComparisonPage(ctx, sessions));
        }
    }

    public void jobDetail(long jobId) {
        swap("岗位详情", "jobs", jobId, () -> new JobDetailPage(ctx, sessions, jobId));
    }

    public void recommendation() {
        swap("智能推荐", "recommendation", () -> new RecommendationPage(ctx, sessions));
    }

    /** 简历诊断(P8-D):学生本人可诊断,老师经学生工作区只读。 */
    public void resumeAnalysis() {
        swap("简历诊断", "resume-analysis", () -> new ResumeAnalysisPage(ctx, sessions));
    }

    /** 简历导出(F-03,仅学生导航;服务层限学生本人)。 */
    public void resumeExport() {
        swap("简历导出", "resume-export", () -> new ResumeExportPage(ctx, sessions));
    }

    public void competitiveness() {
        swap("竞争力分析", "competitiveness", () -> new CompetitivenessPage(ctx, sessions));
    }

    public void matchDetail(long runId, long jobId) {
        swap("匹配详情", "recommendation", Arrays.asList(runId, jobId),
                () -> new MatchDetailPage(ctx, sessions, runId, jobId));
    }

    public void learningPath() {
        swap("学习路径", "path", () -> new LearningPathPage(ctx, sessions));
    }

    public void aiAssistant() {
        aiAssistant(null, null, null);
    }

    /** 从匹配详情等入口带上下文进入 AI 助手。 */
    public void aiAssistant(Long runId, Long jobId, AiTask task) {
        swap("AI 助手", "ai", Arrays.asList(runId, jobId, task), () -> new AiAssistantPage(ctx, sessions, runId, jobId, task));
    }

    public void history() {
        swap("推荐历史", "history", () -> new HistoryPage(ctx, sessions));
    }

    public void dashboard() {
        swap("数据看板", "dashboard", () -> new DashboardPage(ctx, sessions));
    }

    public void jobAdmin() {
        swap("岗位管理", "job-admin", () -> new JobAdminPage(ctx, sessions));
    }

    public void dictAdmin() {
        swap("技能与专业管理", "dict-admin", () -> new DictionaryAdminPage(ctx, sessions));
    }

    public void userAdmin() {
        swap("用户管理", "user-admin", () -> new UserAdminPage(ctx, sessions));
    }

    /** 审计与 AI 用量(F-01,仅管理员导航;服务层 AUTH-004 兜底)。 */
    public void auditUsage() {
        swap("审计与 AI 用量", "audit-usage", () -> new AuditAdminPage(ctx, sessions));
    }

    public void adminAi() {
        if (main != null && sessions.role() == Role.ADMIN && !viewingStudent()) {
            swap("AI 服务配置", "ai-settings", () -> new AdminAiPage(ctx, sessions));
        }
    }

    /** 独立窗口不替换当前页面，也不延续学生工作区。 */
    public void databaseMonitor() {
        if (main != null && sessions.role() == Role.ADMIN && !viewingStudent()) databaseWindow.open();
    }

    javafx.beans.property.ReadOnlyBooleanProperty databaseBusy() {
        return databaseWindow.busyProperty();
    }

    public void interests() {
        swap("收藏与意向", "interest", () -> new InterestPage(ctx, sessions));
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

    /** An in-flight write may hold ordinary navigation, never logout or workspace/account reset. */
    void holdRouteChanges(Page owner, boolean hold) {
        if (!isCurrent(owner)) return;
        routeChangeHeld = hold;
        main.updateRouteControls(hold);
    }

    private void resetHistory() {
        routeChangeHeld = false;
        if (currentPage != null) currentPage.onLeave();
        previous.clear();
        current = null;
        currentPage = null;
    }

    private void swap(String title, String section, Supplier<Page> create) {
        swap(title, section, null, create);
    }

    private void swap(String title, String section, Object parameter, Supplier<Page> create) {
        if (main == null || sessions.session() == null || routeChangeHeld) return;
        Route next = new Route(title, section, parameter, create);
        // 同一导航项重开可刷新数据，但不产生重复的“返回”；同栏不同详情仍分别入栈。
        if (current != null && !next.sameAs(current)) {
            if (previous.size() == BACK_LIMIT) previous.removeLast();
            previous.push(new Visit(current, currentPage.bookmark(), main.scrollPosition()));
        }
        show(next, page -> {}, 0);
    }

    String backTitle() {
        if (registering) return "登录";
        if (current == null) return null;
        if (!previous.isEmpty()) return previous.peek().route().title();
        if (viewingStudent()) return "数据看板";
        boolean student = sessions.role() == Role.STUDENT;
        if (current.section().equals(student ? "home" : "dashboard")) return null;
        return student ? "首页" : "数据看板";
    }

    /** 返回不会再次压栈，也不能越过账号或学生工作区边界。 */
    public void back() {
        if (routeChangeHeld || backTitle() == null) return;
        if (registering) {
            showLogin();
        } else if (!previous.isEmpty()) {
            Visit last = previous.pop();
            show(last.route(), last.restore(), last.scroll());
        } else if (viewingStudent()) {
            exitStudent();
        } else {
            resetHistory();
            if (sessions.role() == Role.STUDENT) home();
            else dashboard();
        }
    }

    private void show(Route route, Consumer<Page> restore, double scroll) {
        Page page = route.create().get();
        page.build();
        restore.accept(page);
        if (currentPage != null) currentPage.onLeave();
        current = route;
        currentPage = page;
        main.setPage(route.title(), route.section(), page, scroll);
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
        // 窗口宽度不变时，预览/筛选区换行会改变高度。固定纵向占位，避免滚动条
        // 出现又消失，把内容来回推过 960px 等响应式断点。横向仍可按需滚动。
        pane.setVbarPolicy(ScrollPane.ScrollBarPolicy.ALWAYS);
        pane.setFitToWidth(true);
        pane.setFitToHeight(false);
        pane.setMinSize(0, 0);
        pane.getStyleClass().add("page-scroll");
        return pane;
    }
}