package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仅用独立、已初始化的本机 demo 测试库。向 student01 写入多轮推荐以区分历史和当前选择。
 * 手动指定 SKILLMATCH_NAV_DB_TEST=127.0.0.1:端口/库名，必须与 SKILLMATCH_DB_URL 完全一致。
 * 运行 mvn -Dtest=NavigationFxIntegrationTest test。使用实际 FXML、控制器和数据库，不弹出演示窗口。
 */
@EnabledIfEnvironmentVariable(named = "SKILLMATCH_NAV_DB_TEST", matches = "127\\.0\\.0\\.1:[0-9]+/skillmatch_[a-z0-9_]+")
class NavigationFxIntegrationTest {
    private final SessionManager sessions = new SessionManager();
    private Navigator nav;
    private Parent root;

    private static <T> T fx(Callable<T> body) throws Exception {
        FutureTask<T> task = new FutureTask<>(body);
        Platform.runLater(task);
        return task.get(20, TimeUnit.SECONDS);
    }

    private void onFx(Runnable action) throws Exception {
        fx(() -> {
            action.run();
            pulse();
            return null;
        });
    }

    private void pulse() {
        root.applyCss();
        root.layout();
    }

    private void waitFor(String goal, BooleanSupplier done) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            if (fx(() -> {
                pulse();
                return done.getAsBoolean();
            })) return;
            Thread.sleep(40);
        } while (System.nanoTime() < until);
        fail(goal);
    }

    private static Session seed(AppContext ctx, String name, Role role) {
        var user = ctx.userDao().list(role.name(), "ACTIVE", name).stream()
                .filter(row -> row.username().equals(name)).findFirst().orElseThrow();
        return new Session(user.id(), user.username(), user.role(), user.realName());
    }

    private Button back() {
        return (Button) root.lookup("#backButton");
    }

    private void title(String expected) {
        assertEquals(expected, ((Label) root.lookup("#pageTitle")).getText());
    }

    private void altLeft() {
        root.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.LEFT,
                false, false, true, false));
    }

    private void checkSizes(String name) {
        for (int width : new int[]{804, 820, 1024, 1240, 1920, 820}) {
            root.resize(width, width > 1250 ? 1080 : 540);
            var scroll = (ScrollPane) root.lookup(".page-scroll");
            var sizes = new HashSet<Double>();
            for (int i = 0; i < 10; i++) {
                scroll.requestLayout();
                pulse();
                if (i >= 5) sizes.add(scroll.getViewportBounds().getWidth());
            }
            assertEquals(1, sizes.size(), name + "/" + width + " " + sizes);
            assertTrue(scroll.getViewportBounds().getWidth() > 530);
            assertTrue(scroll.getViewportBounds().getHeight() > 360);
            for (var node : root.lookupAll(".top-bar .button")) {
                if (node.isManaged()) {
                    var bounds = node.localToScene(node.getLayoutBounds());
                    assertTrue(bounds.getMinX() >= 0 && bounds.getMaxX() <= width, name + " " + bounds);
                }
            }
        }
        System.out.println("Stable viewport and header controls: " + name);
    }

    private TableView<?> results() {
        return (TableView<?>) root.lookup("#recommendationResults");
    }

    private Label guidance() {
        return (Label) root.lookup("#selectedJobGuidance");
    }

    private Button detail() {
        return (Button) root.lookup("#requirementsDetail");
    }

    private void assertNoAdvice() {
        assertTrue(guidance().getText().isEmpty());
        assertFalse(guidance().isVisible());
        assertFalse(guidance().isManaged());
        assertTrue(detail().isDisabled());
    }

    private void assertSelected(MatchDetail row) {
        var audit = RequirementAudit.read(row).orElseThrow();
        assertTrue(guidance().isVisible());
        assertFalse(detail().isDisabled());
        assertEquals(SelectedJobGuidance.summary(audit), guidance().getText());
        assertTrue(((Label) root.lookup("#requirementsSummary")).getText().contains(RequirementsReport.summary(audit)));
    }

    private void checkGroups(GenerationResult current) {
        var toggle = (CheckBox) root.lookup("#intentFirst");
        var group = (ComboBox<?>) root.lookup("#intentGroup");
        var expected = IntentShortlist.partition(current.results(), row -> RequirementAudit.read(row).orElseThrow(),
                row -> IntentShortlist.read(row).orElseThrow());
        toggle.fire();
        int index = 0;
        for (var band : List.of(expected.focus(), expected.review(), expected.other(), expected.conflict())) {
            group.getSelectionModel().select(index++);
            assertEquals(band.size(), results().getItems().size());
            if (band.isEmpty()) assertNoAdvice();
            for (int i = 0; i < band.size(); i++) {
                results().getSelectionModel().select(i);
                assertSelected(band.get(i));
                assertTrue(((Label) root.lookup("#requirementsSummary")).getText().contains("目标类别"));
            }
        }
        toggle.fire();
        results().getSelectionModel().clearSelection();
        assertNoAdvice();
        detail().fire();
        title("智能推荐");
        for (int i = 0; i < current.results().size(); i++) {
            results().getSelectionModel().select(i);
            assertSelected(current.results().get(i));
        }
    }

    private void checkAction(MatchDetail row) throws Exception {
        var expected = ActionGuidance.plan(RequirementAudit.read(row).orElseThrow());
        waitFor("匹配详情中的行动依据", () -> root.lookup("#action-kind") != null);
        onFx(() -> {
            assertEquals(expected.kind(), root.lookup("#action-kind").getUserData());
            assertFalse(((Label) root.lookup("#action-reason")).getText().isBlank());
            assertTrue(((Label) root.lookup("#task-example")).getText().endsWith(expected.next()));
            back().fire();
            title("智能推荐");
        });
        waitFor("返回推荐页", () -> guidance().isVisible());
    }

    private static MatchDetail javaJob(GenerationResult run) {
        return run.results().stream().filter(row -> row.jobId() == 1).findFirst().orElseThrow();
    }

    /** 不改已有历史。只在测试库中临时将一项自评补到目标，生成另一轮后先恢复，再验界面。 */
    private void checkSameJobNewRun(AppContext ctx, Session student, long id, GenerationResult current)
            throws Exception {
        var oldRow = javaJob(current);
        var prior = ActionGuidance.plan(RequirementAudit.read(oldRow).orElseThrow());
        assertEquals(ActionGuidance.Kind.PRACTICE, prior.kind());
        assertEquals("Redis", prior.focus().name());
        onFx(() -> {
            checkGroups(current);
            results().getSelectionModel().select(current.results().indexOf(oldRow));
            assertSelected(oldRow);
        });
        var saved = ctx.studentSkillDao().listByStudent(id).stream()
                .filter(skill -> skill.skillId() == prior.focus().id()).findFirst().orElseThrow();
        GenerationResult next;
        try {
            ctx.tx().inTransaction(conn -> {
                ctx.studentSkillDao().upsert(conn, id, saved.skillId(), prior.focus().target(), saved.evidence());
                return null;
            });
            next = ctx.recommendationService().generate(student, id);
        } finally {
            ctx.tx().inTransaction(conn -> {
                ctx.studentSkillDao().upsert(conn, id, saved.skillId(), saved.level(), saved.evidence());
                return null;
            });
        }
        var newRow = javaJob(next);
        assertNotEquals(current.runId(), next.runId());
        assertEquals(ActionGuidance.Kind.PORTFOLIO, ActionGuidance.plan(RequirementAudit.read(newRow).orElseThrow()).kind());
        onFx(() -> {
            var previous = guidance();
            var open = detail();
            open.fire();  // 即使数据库已有更新的一轮，仍要打开画面中选中的旧轮、旧岗
            assertTrue(previous.getText().isEmpty());
            assertTrue(open.isDisabled());
        });
        checkAction(oldRow);
        onFx(() -> {
            results().getSelectionModel().select(next.results().indexOf(newRow));
            assertSelected(newRow);
            detail().fire();
        });
        checkAction(newRow);
        onFx(() -> {
            assertEquals(next.results().indexOf(newRow), results().getSelectionModel().getSelectedIndex());
            assertSelected(newRow);
        });
        var historical = ctx.recommendationService().getMatchDetail(student, current.runId(), oldRow.jobId());
        assertEquals(RequirementAudit.read(oldRow), RequirementAudit.read(historical));
        assertEquals(oldRow.totalScore(), historical.totalScore());
        assertNull(historical.insights().effectiveVersion());
    }

    @Test
    void returnsToActualPageAndForgetsOldAccountAndStudentWorkspace() throws Exception {
        String db = "jdbc:mysql://" + System.getenv("SKILLMATCH_NAV_DB_TEST");
        assertTrue(System.getenv("SKILLMATCH_DB_URL").split("\\?")[0].equals(db), "测试库地址不匹配");
        try {
            Platform.startup(() -> Platform.setImplicitExit(false));
        } catch (IllegalStateException started) {
            fx(() -> { Platform.setImplicitExit(false); return null; });
        }
        var ctx = AppContext.create();
        try {
            var student = seed(ctx, "student01", Role.STUDENT);
            var admin = seed(ctx, "admin", Role.ADMIN);
            long id = ctx.studentDao().findByUserId(student.userId()).orElseThrow().id();
            var older = ctx.recommendationService().generate(student, id);
            var current = ctx.recommendationService().generate(student, id);
            assertTrue(older.results().size() >= 2);
            long job1 = older.results().get(0).jobId(), job2 = older.results().get(1).jobId();
            var first = ctx.jobComparisonService().published(student, job1);
            var second = ctx.jobComparisonService().published(student, job2);
            onFx(() -> {
                Stage stage = new Stage();
                nav = new Navigator(ctx, sessions, stage);
                ctx.setNavigator(nav);
                root = stage.getScene().getRoot();
                nav.showLogin();
                pulse();
                ((Hyperlink) root.lookup("#registerLink")).fire();
                assertEquals("登录", nav.backTitle());
                altLeft();
                assertNull(nav.backTitle());
                sessions.login(student);
                nav.openMain();
                pulse();
                assertTrue(back().isDisabled());
                checkSizes("home");
                ((ToggleButton) root.lookup("#route-jobs")).fire();
                nav.jobs(); // 重开同一页不能多压栈
            });
            waitFor("岗位库", () -> ((TableView<?>) root.lookup("#jobs-table")).getItems().size() > 1);
            long selected = fx(() -> {
                var table = (TableView<?>) root.lookup("#jobs-table");
                table.getSelectionModel().select(1);
                checkSizes("jobs");
                long selectedJob = ((JobSummary) table.getSelectionModel().getSelectedItem()).id();
                sessions.comparison().add(first);
                sessions.comparison().add(second);
                nav.jobComparison();
                return selectedJob;
            });
            waitFor("岗位对比", () -> root.lookup("#compare-detail-" + job1) != null);
            onFx(() -> {
                checkSizes("comparison");
                ((Button) root.lookup("#compare-detail-" + job1)).fire();
                title("岗位详情");
                assertEquals("岗位对比", nav.backTitle());
            });
            waitFor("岗位详情", () -> !root.lookup("#application-start").isDisabled());
            onFx(() -> {
                checkSizes("detail");
                ((Button) root.lookup("#job-skill-details")).fire();
                nav.jobDetail(job2);
                assertEquals("岗位详情", nav.backTitle());
                back().fire();
                pulse();
                assertTrue(((Button) root.lookup("#job-skill-details")).getText().startsWith("收起"));
                altLeft();
                title("岗位对比");
                back().fire();
                title("岗位库");
                assertEquals("首页", nav.backTitle());
            });
            waitFor("岗位选中行", () -> ((TableView<?>) root.lookup("#jobs-table")).getSelectionModel()
                    .getSelectedItem() instanceof JobSummary job && job.id() == selected);
            onFx(() -> {
                back().fire();
                assertTrue(back().isDisabled());
                nav.history();
            });
            waitFor("历史列表", () -> ((TableView<?>) root.lookup("#history-runs")).getItems().size() >= 2);
            onFx(() -> ((TableView<?>) root.lookup("#history-runs")).getSelectionModel().select(1));
            waitFor("历史结果", () -> ((TableView<?>) root.lookup("#history-results")).getItems().size() >= 2);
            onFx(() -> {
                ((TableView<?>) root.lookup("#history-results")).getSelectionModel().select(1);
                nav.matchDetail(older.runId(), job2);
                assertEquals("推荐历史", nav.backTitle());
                pulse();
                ((Button) root.lookup("#match-expand")).fire();
                nav.jobDetail(job2);
                back().fire();
                pulse();
                assertTrue(root.lookup("#match-calculation").isVisible());
                back().fire();
                title("推荐历史");
            });
            waitFor("历史结果恢复", () -> ((TableView<?>) root.lookup("#history-runs")).getSelectionModel()
                    .getSelectedIndex() == 1 && ((TableView<?>) root.lookup("#history-results"))
                    .getSelectionModel().getSelectedIndex() == 1);
            onFx(nav::recommendation);
            waitFor("推荐结果", () -> ((TableView<?>) root.lookup("#recommendationResults")).getItems().size() >= 2);
            onFx(() -> {
                checkSizes("recommendation");
                var table = (TableView<?>) root.lookup("#recommendationResults");
                table.getSelectionModel().select(1);
                assertSelected(current.results().get(1));
                detail().fire();
            });
            checkAction(current.results().get(1));
            waitFor("推荐选中行", () -> ((TableView<?>) root.lookup("#recommendationResults")).getSelectionModel()
                    .getSelectedIndex() == 1);
            checkSameJobNewRun(ctx, student, id, current);
            onFx(() -> {
                var prior = guidance();
                var open = detail();
                nav.showLogin();
                assertTrue(prior.getText().isEmpty());
                assertTrue(open.isDisabled());
                assertNull(nav.backTitle());
                altLeft();
                assertNull(sessions.session());
                sessions.login(admin);
                nav.openMain();
                pulse();
                title("数据看板");
                assertTrue(back().isDisabled());
                nav.openStudent(id, "001", "学生");
                assertEquals("数据看板", nav.backTitle());
                pulse();
                checkSizes("student-workspace");
                nav.skills();
                back().fire();
                title("基本信息");
                back().fire();
                title("数据看板");
                assertNull(sessions.targetStudentId());
                assertTrue(back().isDisabled());
            });
            for (var reviewer : List.of(admin, seed(ctx, "advisor", Role.ADVISOR))) {
                onFx(() -> {
                    nav.showLogin();
                    sessions.login(reviewer);
                    nav.openMain();
                    nav.openStudent(id, "001", "学生");
                    nav.recommendation();
                });
                waitFor("他人工作区推荐列表", () -> !results().getItems().isEmpty());
                onFx(() -> {
                    results().getSelectionModel().selectFirst();
                    assertNoAdvice();
                });
            }
            Thread.sleep(400);
            onFx(nav::showLogin);
        } finally {
            ctx.shutdown();
        }
    }
}
