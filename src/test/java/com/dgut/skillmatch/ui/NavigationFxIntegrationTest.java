package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.Role;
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
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仅用独立、已初始化的本机 demo 测试库。向 student01 写入两次推荐以区分历史选择。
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
            ctx.recommendationService().generate(student, id);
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
                nav.matchDetail(older.runId(), job2);
                back().fire();
                title("智能推荐");
            });
            waitFor("推荐选中行", () -> ((TableView<?>) root.lookup("#recommendationResults")).getSelectionModel()
                    .getSelectedIndex() == 1);
            onFx(() -> {
                nav.showLogin();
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
            Thread.sleep(400);
            onFx(nav::showLogin);
        } finally {
            ctx.shutdown();
        }
    }
}
