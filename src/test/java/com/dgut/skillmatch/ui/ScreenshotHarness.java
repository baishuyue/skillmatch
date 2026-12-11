package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AiTask;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.image.WritablePixelFormat;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * P8-C GUI 截图采集工具(交付材料:报告/PPT 插图来源,输出 docs/screenshots/ 18 张)。
 *
 * <p>类名刻意<b>不带 Test 后缀</b>:surefire 默认 include(*Test、Test*、
 * *Tests、TestCase 四种模式)不匹配本类,常规 {@code mvn test} 永不执行它
 * —— 371 全绿基线与「Skipped=0」口径不受影响。
 * 显式运行方式(P8-C 收尾已验证):
 * <pre>mvn test -Dtest=ScreenshotHarness -Dui.screenshots=true</pre>
 * {@code -Dtest} 显式指定会覆盖 include 过滤器,可选中无后缀类;
 * {@code ui.screenshots} 开关是双保险(若将来有人改过滤器,误扫也不会真跑)。
 *
 * <p>纯程序化驱动(无鼠标机器人):AppContext.create() → SchemaInitializer 幂等初始化
 * (老库自动补建第 23 表 resume_analyses,属预期行为)→ 按角色登录(演示账号见
 * DataSeeder)→ Navigator 逐页导航 → 每页等异步加载(UI.db 后台线程)→
 * {@code scene.snapshot} 截图写 PNG。所有 Scene/页面构建与导航都经 {@link #fx}
 * 同步到 JavaFX 线程执行并等待完成;PNG 转写不引入新依赖 —— javafx.swing 不在
 * classpath,用 PixelReader 读进 int[] 再 BufferedImage 落盘。
 * 截图连开发库(127.0.0.1:3307/skillmatch);LLM 默认关闭,AI 助手页展示的正是
 * 本地降级建议口径(「本地建议」徽标 + LLM-001)。窗口 1280x780(交付要求
 * ≥1280x720;场景原本 1200x780,show 后按窗口装饰宽度补偿到 1280,高 780 不动)。
 */
class ScreenshotHarness {

    /** 截图输出目录(相对仓库根,即 surefire 的 user.dir)。 */
    private static final Path OUT_DIR = Path.of("docs", "screenshots");

    /** 演示账号(DataSeeder;口令为课程演示口令,人物与数据全部虚构)。 */
    private static final String STUDENT_USER = "student01";
    private static final String STUDENT_PASS = "Student@123";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "Admin@123";

    /** 种子岗位 id(db/seed.sql):J01 Java 后端开发实习生、J09 全栈开发实习生。 */
    private static final long JOB_J01 = 1L;
    private static final long JOB_J09 = 9L;

    /** 每页异步加载的固定等待(UI.db 后台线程,宁多勿少)。 */
    private static final long SETTLE_MS = 2200;

    /**
     * 演示简历全文(人物/公司/联系方式全部虚构,用于 13 的输入态与 14 的
     * 诊断结果 + 脱敏演示:手机 13800138000、邮箱 zhangsan@example.com、
     * 18 位身份证号与张三本人档案学号 202442330101 均为虚构种子数据)。
     */
    private static final String DEMO_RESUME = """
            张三 · 求职 Java 后端开发实习生
            学号:202442330101 | 手机:13800138000 | 邮箱:zhangsan@example.com | 身份证号:441900200401011234

            教育经历
            2024.09 至今 东莞理工学院 计算机科学与技术 本科(2028 届),主修数据结构、操作系统、计算机网络、数据库原理,专业排名前 30%。

            专业技能
            1. 熟悉 Java 基础与集合框架,完成 Java 课程与两个后端项目;
            2. 掌握 MySQL 数据库设计、索引优化与事务处理,数据库课程设计成绩优秀;
            3. 熟悉 Spring Boot 后端框架,独立完成校园二手交易平台后端开发;
            4. 了解 Redis 缓存,课程学习并在项目中实践热点数据缓存;
            5. 熟练使用 Git 进行团队协作开发。

            项目经历
            校园二手交易平台 | 后端开发 | 2026.03 至 2026.06
            技术栈:Java、Spring Boot、MySQL、Redis。
            独立设计并实现 12 个 RESTful 接口,覆盖商品发布、检索、下单与支付回调全流程;
            引入 Redis 缓存热点商品查询,压测下 QPS 从 320 提升至 960,提升 3 倍;
            完成 8 张核心表的数据库设计,用事务与乐观锁保证订单一致性,上线一周服务 800 余名同学。

            实习经历
            星图科技 | Java 后端开发实习生 | 2026.07 至 2026.09
            参与订单模块接口开发与缺陷修复,编写单元测试与接口文档,熟悉企业级开发流程与协作规范。

            证书荣誉
            1. 软考初级程序员(工业和信息化部,2025.11);
            2. CET-4 500 分(2024.06)。

            自我评价
            热爱后端开发,正在系统学习分布式技术;做事踏实,乐于分享,期望在实习中快速成长。
            """;

    private static AppContext ctx;
    private static SessionManager sessions;
    private static Navigator nav;
    private static Stage stage;
    private static Scene scene;

    @BeforeAll
    static void boot() {
        // 双保险第二道闸:没有 -Dui.screenshots=true 就整类跳过。
        Assumptions.assumeTrue(Boolean.getBoolean("ui.screenshots"));
        // 非模块化 classpath 下也可用 Platform.startup 启动 FX(不用 Application.launch,
        // 避免 Maven 进程挂死;测完 Platform.exit 收尾)。
        Platform.startup(() -> {
        });
    }

    @AfterAll
    static void shutdown() {
        Platform.exit();
        if (ctx != null) {
            ctx.shutdown();
        }
    }

    @Test
    void captureAllPages() throws Exception {
        step("初始化 AppContext(开发库,SchemaInitializer 幂等)");
        ctx = AppContext.create();
        ctx.schemaInitializer().initialize();
        sessions = new SessionManager();
        Files.createDirectories(OUT_DIR);

        step("创建 1280x780 主窗口并显示登录页");
        stage = fx(() -> {
            Stage st = new Stage();
            st.setTitle("SkillMatch 学生能力画像与人岗智能匹配平台");
            Navigator navigator = new Navigator(ctx, sessions, st);
            ctx.setNavigator(navigator);
            navigator.showLogin();
            st.show();
            // Scene 由 Navigator 创建为 1200x780;窗口装饰条另占宽度,
            // 补偿后让场景内容区达到 1280 宽(高 780 不动,已满足 ≥720)。
            Scene sc = st.getScene();
            double decorW = st.getWidth() - sc.getWidth();
            double decorH = st.getHeight() - sc.getHeight();
            st.setWidth(1280 + Math.max(0, decorW));
            st.setHeight(780 + Math.max(0, decorH));
            return st;
        });
        scene = stage.getScene();
        nav = ctx.navigator();

        // ---- 01 登录页(未登录态,密码框留空) ----
        settle(1200);
        snap("01-login");

        // ---- student01(张三)登录 + 预置数据 ----
        step("student01 登录,预生成推荐 run / 学习路径,清理旧诊断历史(重跑幂等)");
        Session student = ctx.authService().login(STUDENT_USER, STUDENT_PASS);
        long zhang = ctx.studentDao().findByUserId(student.userId())
                .map(Student::id).orElseThrow();
        GenerationResult gen = ctx.recommendationService().generate(student, zhang);
        long runId = gen.runId();
        // 学习路径:无进行中路径才生成(BIZ-005 幂等避让)。
        if (ctx.learningPathService().activePath(student, zhang) == null) {
            ctx.learningPathService().generateFromLatest(student, zhang, JOB_J01);
        }
        // 简历诊断历史:删除本工具上一轮产生的记录,每次运行只留本轮一条。
        for (var row : ctx.resumeAnalysisService().listHistory(student, zhang)) {
            ctx.resumeAnalysisService().delete(student, row.id());
        }

        fx(() -> {
            sessions.login(student);
            nav.openMain();
            return null;
        });
        waitLabel("你好,", 10000);
        settle(600);
        snap("02-home");

        // ---- 03 技能画像(表格 + 雷达图同屏) ----
        fx(() -> {
            nav.skills();
            return null;
        });
        settle(SETTLE_MS);
        snap("03-skills");

        // ---- 04 岗位库列表 ----
        fx(() -> {
            nav.jobs();
            return null;
        });
        settle(SETTLE_MS);
        snap("04-jobs");

        // ---- 05 岗位详情(J01 页顶;§13.5 页签化后默认停在「岗位信息」页签,
        //      等填充完成的「月薪」行,竞争页签数据同一 fill 内回填) ----
        fx(() -> {
            nav.jobDetail(JOB_J01);
            return null;
        });
        waitLabel("月薪", 15000);
        settle(600);
        snap("05-job-detail");

        // ---- 06 智能推荐(最新 run 的 Top-N 表) ----
        fx(() -> {
            nav.recommendation();
            return null;
        });
        waitLabel("算法版本", 15000);
        settle(600);
        snap("06-recommendation");

        // ---- 07 匹配详情(最新 run 的 J01) ----
        fx(() -> {
            nav.matchDetail(runId, JOB_J01);
            return null;
        });
        settle(SETTLE_MS);
        snap("07-match-detail");

        // ---- 08 学习路径 ----
        fx(() -> {
            nav.learningPath();
            return null;
        });
        waitLabel("目标岗位 #", 10000);
        settle(600);
        snap("08-learning-path");

        // ---- 09 AI 助手(带上下文进入,fire「生成建议」出本地降级建议) ----
        fx(() -> {
            nav.aiAssistant(runId, JOB_J01, AiTask.MATCH_EXPLAIN);
            return null;
        });
        waitLabel("解释你与目标岗位", 10000);
        settle(400);
        fx(() -> {
            fireButton("生成建议");
            return null;
        });
        // LLM 默认关闭 → 本地降级「本地建议」徽标(fallback=true 时才可见)。
        waitLabel("本地建议", 20000);
        settle(600);
        scrollToLabel("本地建议", 0.15);
        snap("09-ai-assistant");

        // ---- 10 数据看板(学生角色,匿名统计口径 E.19) ----
        fx(() -> {
            nav.dashboard();
            return null;
        });
        waitUntil(() -> !hasLabelStarting("加载中"), 20000);
        settle(1200);
        snap("10-dashboard");

        // ---- admin 登录:11 岗位管理 / 12 用户管理 ----
        step("admin 登录");
        Session admin = ctx.authService().login(ADMIN_USER, ADMIN_PASS);
        fx(() -> {
            sessions.login(admin);
            nav.openMain();
            return null;
        });
        waitUntil(() -> !hasLabelStarting("加载中"), 20000);
        settle(600);
        fx(() -> {
            nav.jobAdmin();
            return null;
        });
        settle(SETTLE_MS);
        snap("11-job-admin");
        fx(() -> {
            nav.userAdmin();
            return null;
        });
        settle(SETTLE_MS);
        snap("12-user-admin");

        // ---- 回到 student01:13-16 简历诊断 / 竞争力分析 ----
        step("student01 重新登录(简历诊断 + 竞争力分析)");
        fx(() -> {
            sessions.login(student);
            nav.openMain();
            return null;
        });
        waitLabel("你好,", 10000);
        settle(400);

        // 13 输入态:填入演示简历 + 选 J01 + 隐私提示卡
        fx(() -> {
            nav.resumeAnalysis();
            return null;
        });
        waitJobsInComboBox(15000);
        settle(500);
        fx(() -> {
            first(TextArea.class).setText(DEMO_RESUME);
            selectTargetJob(JOB_J01);
            return null;
        });
        settle(400);
        snap("13-resume-analysis-input");

        // 14 结果态:fire「开始诊断」→ 总分/雷达/缺失关键词/建议/改写示例/脱敏预览
        fx(() -> {
            fireButton("开始诊断");
            return null;
        });
        waitLabel("总分", 20000);
        settle(600);
        scrollToLabel("总分", 0.08);
        snap("14-resume-analysis-result");

        // 15/16 竞争力分析:fire「开始分析」(目标岗位 J01,筛选用默认「不限」)
        fx(() -> {
            nav.competitiveness();
            return null;
        });
        waitJobsInComboBox(15000);
        settle(500);
        fx(() -> {
            selectTargetJob(JOB_J01);
            return null;
        });
        settle(300);
        fx(() -> {
            fireButton("开始分析");
            return null;
        });
        waitLabel("综合竞争力", 20000);
        settle(600);
        scrollToLabel("综合竞争力", 0.12);
        snap("15-competitiveness");
        scrollToLabel("优势维度", 0.16);
        snap("16-competitiveness-detail");

        // ---- 17/18 岗位竞争分析(§13.5 页签化:fire「竞争分析」切页签再截图) ----
        // 17:J01 竞争分析页签顶部(竞争指数大数字 + 进度条 + 3 个数据卡)。
        fx(() -> {
            nav.jobDetail(JOB_J01);
            return null;
        });
        waitLabel("月薪", 15000);
        fx(() -> {
            fireButton("竞争分析");
            return null;
        });
        waitLabel("竞争指数", 15000);
        settle(500);
        scrollToLabel("竞争分析", 0.06);
        snap("17-job-competition");
        // 18:J09 竞争分析页签下半(热门技能 chips/薪资对比/建议),
        // 与 17 互补呈现完整页签信息。
        fx(() -> {
            nav.jobDetail(JOB_J09);
            return null;
        });
        waitLabel("月薪", 15000);
        fx(() -> {
            fireButton("竞争分析");
            return null;
        });
        waitLabel("竞争指数", 15000);
        settle(500);
        scrollToLabel("热门技能", 0.10);
        snap("18-job-competition-2");

        fx(() -> {
            stage.hide();
            return null;
        });
        step("完成:" + OUT_DIR.toAbsolutePath());
    }

    // ------------------------------------------------------------ FX 线程调度

    /** 把代码提交到 FX 线程同步执行并等待结果(所有 Scene/页面操作都走这里)。 */
    private static <T> T fx(Callable<T> code) throws Exception {
        FutureTask<T> task = new FutureTask<>(code);
        Platform.runLater(task);
        return task.get(120, TimeUnit.SECONDS);
    }

    /** 轮询条件直到满足或超时(FX 线程上检查),200ms 间隔。 */
    private interface FxCheck {
        boolean ok();
    }

    private static boolean waitUntil(FxCheck check, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (fx(check::ok)) {
                return true;
            }
            Thread.sleep(200);
        }
        return false;
    }

    private static boolean waitLabel(String prefix, long timeoutMs) throws Exception {
        return waitUntil(() -> hasLabelStarting(prefix), timeoutMs);
    }

    /** 等「岗位下拉框」装好数据(异步加载完成的信号:出现 JobSummary 项)。 */
    private static boolean waitJobsInComboBox(long timeoutMs) throws Exception {
        return waitUntil(ScreenshotHarness::jobsInComboBox, timeoutMs);
    }

    private static void settle(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    private static void step(String message) {
        System.out.println("[screenshot-harness] " + message);
    }

    // ------------------------------------------------------------ 场景查找(FX 线程上调用)

    /** 深度遍历场景图收集指定类型的节点(不含弹窗,页面内容足够)。 */
    private static <T extends Node> List<T> nodes(Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(scene.getRoot(), type, found);
        return found;
    }

    private static <T extends Node> void collect(Node node, Class<T> type, List<T> out) {
        if (type.isInstance(node)) {
            out.add(type.cast(node));
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collect(child, type, out);
            }
        }
    }

    private static <T extends Node> T first(Class<T> type) {
        List<T> all = nodes(type);
        if (all.isEmpty()) {
            throw new IllegalStateException("场景里找不到 " + type.getSimpleName());
        }
        return all.get(0);
    }

    private static boolean hasLabelStarting(String prefix) {
        for (Label label : nodes(Label.class)) {
            String text = label.getText();
            if (text != null && !text.isBlank() && label.isVisible()
                    && text.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 页面内容区(Navigator.scrollable 加的 page-scroll 样式 ScrollPane)。 */
    private static ScrollPane pageScroll() {
        for (ScrollPane pane : nodes(ScrollPane.class)) {
            if (pane.getStyleClass().contains("page-scroll")) {
                return pane;
            }
        }
        return null;
    }

    private static boolean jobsInComboBox() {
        for (ComboBox<?> box : nodes(ComboBox.class)) {
            if (!box.getItems().isEmpty() && box.getItems().get(0) instanceof JobSummary) {
                return true;
            }
        }
        return false;
    }

    /** 在「目标岗位」下拉框(JobSummary 项)里选中指定岗位。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void selectTargetJob(long jobId) {
        for (ComboBox box : nodes(ComboBox.class)) {
            if (box.getItems() == null || box.getItems().isEmpty()) {
                continue;
            }
            if (!(box.getItems().get(0) instanceof JobSummary)) {
                continue;
            }
            for (Object item : box.getItems()) {
                if (item instanceof JobSummary js && js.id() == jobId) {
                    box.getSelectionModel().select(item);
                }
            }
        }
    }

    /** 按文字找按钮并 fire(页面私有字段不暴露,遍历场景图是最小的侵入方式)。 */
    private static void fireButton(String text) {
        for (Button button : nodes(Button.class)) {
            if (text.equals(button.getText()) && !button.isDisabled()) {
                button.fire();
                return;
            }
        }
        throw new IllegalStateException("场景里找不到可点击的按钮:" + text);
    }

    /**
     * 滚动页面内容,让文字以 prefix 开头的第一个 Label 的中心,
     * 落在视口高度 fraction(0=顶部)处;页内长卡片分段截图用。
     */
    private static void scrollToLabel(String prefix, double fraction) throws Exception {
        fx(() -> {
            ScrollPane pane = pageScroll();
            Label target = null;
            for (Label label : nodes(Label.class)) {
                if (label.getText() != null && label.getText().startsWith(prefix)
                        && label.isVisible()) {
                    target = label;
                    break;
                }
            }
            if (pane == null || target == null) {
                throw new IllegalStateException("找不到滚动目标:" + prefix);
            }
            Bounds view = pane.getViewportBounds();
            Point2D viewOrigin = pane.localToScene(0, 0);
            Bounds bounds = target.localToScene(target.getBoundsInLocal());
            double center = (bounds.getMinY() + bounds.getMaxY()) / 2;
            double viewH = view.getHeight();
            double contentH = pane.getContent().getBoundsInLocal().getHeight();
            // 场景坐标 → 内容坐标(当前滚动量补回去)→ 目标 vvalue。
            double contentY = (center - viewOrigin.getY()) + viewH * pane.getVvalue();
            double span = Math.max(1e-6, contentH - viewH);
            double vvalue = (contentY - viewH * fraction) / span;
            pane.setVvalue(Math.max(0, Math.min(1, vvalue)));
            pane.requestLayout();
            return null;
        });
        settle(250);
    }

    // ------------------------------------------------------------ 截图与 PNG 落盘

    /**
     * scene.snapshot 出 PNG:不引 javafx.swing —— PixelReader 读进 int[]
     * (非预乘 ARGB),BufferedImage(TYPE_INT_ARGB) setRGB 后 ImageIO 写盘。
     */
    private static void snap(String name) throws Exception {
        Path file = OUT_DIR.resolve(name + ".png");
        String size = fx(() -> {
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            int w = (int) Math.ceil(scene.getWidth());
            int h = (int) Math.ceil(scene.getHeight());
            WritableImage image = new WritableImage(w, h);
            image = scene.snapshot(image);
            BufferedImage png = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            int[] pixels = new int[w * h];
            PixelReader reader = image.getPixelReader();
            reader.getPixels(0, 0, w, h, WritablePixelFormat.getIntArgbInstance(),
                    pixels, 0, w);
            png.setRGB(0, 0, w, h, pixels, 0, w);
            ImageIO.write(png, "png", file.toFile());
            return w + "x" + h;
        });
        System.out.println("[screenshot-harness] " + name + ".png " + size
                + " " + Files.size(file) + " bytes");
    }
}