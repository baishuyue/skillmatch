package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.ui.component.RouteIcon;
import com.dgut.skillmatch.ui.component.Skyrail;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.fxml.FXML;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 主布局控制器:顶栏(页标题/模式横幅/用户)+ 左侧角色导航(代码构建)+
 * 内容区(由 Navigator 切换)。
 *
 * <p>导航结构(E.21):
 * 学生:首页 / 数据看板(匿名统计,E.19)/ 能力画像(基本信息/技能/项目/实习/证书/求职偏好)/
 * 岗位库 / 智能推荐 / 推荐历史 / 学习路径 / AI 助手;
 * 老师:数据看板 / 岗位库,进入学生后为「学生工作区」(同学生数据组,只读);
 * 管理员:数据看板 / 岗位库 / 岗位管理 / 技能与专业管理 / 用户管理 / 收藏与意向,
 * 学生工作区可代维护(横幅「测试模式」)。
 */
public class MainLayoutController {
    private final AppContext ctx;
    private final SessionManager sessions;

    @FXML
    private Label pageTitle;
    @FXML
    private Button backButton;
    private ScrollPane pageScroll;
    @FXML
    private Label modeBanner;
    @FXML
    private Button exitStudentButton;
    @FXML
    private Label userLabel;
    @FXML
    private VBox navBox;
    @FXML
    private ScrollPane navScroll;
    @FXML
    private StackPane contentPane;

    private Navigator nav;
    private final Map<String, ToggleButton> navButtons = new LinkedHashMap<>();

    public MainLayoutController(AppContext ctx, SessionManager sessions) {
        this.ctx = ctx;
        this.sessions = sessions;
    }

    @FXML
    private void initialize() {
        Tooltip fullName = new Tooltip();
        fullName.textProperty().bind(userLabel.textProperty());
        userLabel.setTooltip(fullName);
        Tooltip fullMode = new Tooltip();
        fullMode.textProperty().bind(modeBanner.textProperty());
        modeBanner.setTooltip(fullMode);
    }

    /** 登录成功或切换学生工作区后调用:重建导航、用户信息与横幅。 */
    public void bind(Navigator navigator) {
        this.nav = navigator;
        Session s = sessions.session();
        String who = s.realName() == null || s.realName().isBlank()
                ? s.username() : s.realName();
        userLabel.setText(who + " · " + roleName(s.role()));
        buildNav();
        updateModeBanner();
    }

    /** The logout control is deliberately outside navBox. */
    void updateRouteControls(boolean saving) {
        String target = nav.backTitle();
        navBox.setDisable(saving);
        backButton.setDisable(saving || target == null);
        String hint = saving ? "正在保存自评，完成后可返回" :
                target == null ? "已经是起始页" : "返回" + target + "（Alt + ←）";
        backButton.setTooltip(new Tooltip(hint));
        backButton.setAccessibleText(hint);
    }

    /** 标题 + 内容 + 导航高亮(由 Navigator 调用)。 */
    public void setPage(String title, String route, Page page, double scroll) {
        updateRouteControls(false);
        pageTitle.setText(title);
        pageTitle.setTooltip(new Tooltip(title));
        if (!"home".equals(route)) {
            int station = 1;
            for (String key : navButtons.keySet()) {
                if (key.equals(route)) break;
                station++;
            }
            page.getChildren().add(0, Skyrail.chapter(title, route, station));
        }
        pageScroll = Navigator.scrollable(page);
        pageScroll.setVvalue(scroll);
        contentPane.getChildren().setAll(pageScroll);
        highlight(route);
    }

    double scrollPosition() {
        return pageScroll == null ? 0 : pageScroll.getVvalue();
    }

    @FXML
    private void back() {
        nav.back();
    }

    /** 导航按钮高亮(由 Navigator 调用)。 */
    public void highlight(String route) {
        for (Map.Entry<String, ToggleButton> entry : navButtons.entrySet()) {
            entry.getValue().setSelected(entry.getKey().equals(route));
        }
    }

    private void buildNav() {
        navScroll.setVvalue(0);
        navBox.getChildren().clear();
        navButtons.clear();
        navBox.getChildren().add(Skyrail.pass());
        Role role = sessions.role();
        boolean workspace = role != Role.STUDENT && sessions.targetStudentId() != null;
        if (workspace) {
            addGroup("学生数据");
        } else if (role == Role.STUDENT) {
            addNav("home", "首页", nav::home);
            addNav("dashboard", "数据看板", nav::dashboard);
            addGroup("能力画像");
        } else if (role == Role.ADVISOR) {
            addNav("dashboard", "数据看板", nav::dashboard);
            addNav("jobs", "岗位库", nav::jobs);
            return;
        } else {
            addNav("dashboard", "数据看板", nav::dashboard);
            addNav("jobs", "岗位库", nav::jobs);
            addNav("job-admin", "岗位管理", nav::jobAdmin);
            addNav("dict-admin", "技能与专业管理", nav::dictAdmin);
            addNav("user-admin", "用户管理", nav::userAdmin);
            addNav("interest", "收藏与意向", nav::interests);
            // F-01:审计与 AI 用量(管理员专用,页面 Tabs:审计日志/AI 用量)。
            addNav("audit-usage", "审计与 AI 用量", nav::auditUsage);
            if (role == Role.ADMIN) {
                addNav("ai-settings", "AI 服务配置", nav::adminAi);
                Button monitor = new Button("数据库监控", station("admin-db"));
                monitor.setId("route-admin-db");
                monitor.getStyleClass().add("nav-item");
                monitor.setMaxWidth(Double.MAX_VALUE);
                monitor.setTooltip(new Tooltip("在独立窗口中只读查看数据库状态"));
                monitor.setOnAction(event -> nav.databaseMonitor());
                monitor.disableProperty().bind(nav.databaseBusy());
                monitor.textProperty().bind(javafx.beans.binding.Bindings.when(nav.databaseBusy())
                        .then("正在检查…").otherwise("数据库监控"));
                navBox.getChildren().add(monitor);
            }
            return;
        }
        // 学生数据页组(本人或工作区目标学生共用;老师只读、横幅提示)
        addNav("profile", "基本信息", nav::profile);
        addNav("skills", "技能画像", nav::skills);
        addNav("projects", "项目经历", nav::projects);
        addNav("experiences", "实习经历", nav::experiences);
        addNav("certificates", "证书荣誉", nav::certificates);
        addNav("preference", "求职偏好", nav::preference);
        if (role == Role.STUDENT) {
            addGroup("探索岗位");
            addNav("jobs", "岗位库", nav::jobs);
            // F-04:我的岗位订阅(岗位库「保存为订阅」的配套页 + 首页提醒)。
            addNav("job-alerts", "我的订阅", nav::jobAlerts);
            addNav("applications", "求职进度", () -> nav.applicationTracker(null));
            addNav("recommendation", "智能推荐", nav::recommendation);
            addNav("competitiveness", "竞争力分析", nav::competitiveness);
            addGroup("求职工具");
            addNav("resume-analysis", "简历诊断", nav::resumeAnalysis);
            // F-03:简历导出(画像 → Markdown/HTML,下载到本地文件)。
            addNav("resume-export", "简历导出", nav::resumeExport);
            addNav("history", "推荐历史", nav::history);
            addNav("path", "学习路径", nav::learningPath);
            addNav("ai", "AI 助手", nav::aiAssistant);
        } else {
            addNav("recommendation", "推荐结果", nav::recommendation);
            addNav("competitiveness", "竞争力分析", nav::competitiveness);
            addNav("resume-analysis", "简历诊断", nav::resumeAnalysis);
            addNav("history", "推荐历史", nav::history);
            addNav("path", "学习路径", nav::learningPath);
            addNav("ai", "AI 助手", nav::aiAssistant);
        }
    }

    private void addGroup(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("nav-group");
        navBox.getChildren().add(label);
    }

    private HBox station(String route) {
        Label number = new Label(Skyrail.number(navButtons.size() + 1));
        number.getStyleClass().add("station-number");
        HBox stop = new HBox(9, number, new RouteIcon(route));
        stop.setAlignment(Pos.CENTER_LEFT);
        stop.setMouseTransparent(true);
        return stop;
    }

    private void addNav(String route, String text, Runnable action) {
        ToggleButton button = new ToggleButton(text, station(route));
        button.setId("route-" + route);
        button.getStyleClass().add("nav-item");
        button.setMaxWidth(Double.MAX_VALUE);
        button.setOnAction(event -> action.run());
        navBox.getChildren().add(button);
        navButtons.put(route, button);
    }

    private void updateModeBanner() {
        String banner = sessions.modeBanner();
        boolean visible = banner != null;
        boolean demo = "demo".equals(System.getenv().getOrDefault("SKILLMATCH_DB_MODE", "demo"));
        modeBanner.setText(demo ? (visible ? "演示 · " + banner : "演示环境 · 非真实招聘")
                : (visible ? banner : ""));
        modeBanner.setVisible(demo || visible);
        modeBanner.setManaged(demo || visible);
        exitStudentButton.setVisible(visible);
        exitStudentButton.setManaged(visible);
    }

    @FXML
    private void exitStudent() {
        nav.exitStudent();
    }

    @FXML
    private void logout() {
        nav.showLogin();
    }

    private static String roleName(Role role) {
        return switch (role) {
            case STUDENT -> "学生";
            case ADVISOR -> "老师";
            case ADMIN -> "管理员";
        };
    }
}