package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.dgut.skillmatch.model.EducationRequirement.ANY;
import static com.dgut.skillmatch.model.EducationRequirement.MASTER;
import static com.dgut.skillmatch.ui.JobThresholdDetailsTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** 使用学生页实际渲染方法和原生控件；只用合成快照，不连接数据库。 */
@EnabledIfEnvironmentVariable(named = "SKILLMATCH_FX_TEST", matches = "1")
class JobThresholdDetailsFxTest {
    private static <T> T fx(Callable<T> body) throws Exception {
        var task = new FutureTask<>(body);
        try {
            Platform.startup(task);
        } catch (IllegalStateException alreadyStarted) {
            Platform.runLater(task);
        }
        return task.get(20, TimeUnit.SECONDS);
    }

    private static void key(Node node, KeyCode code, boolean shift) {
        Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false, false));
        Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_RELEASED, "", "", code, shift, false, false, false));
    }

    private static boolean shown(Node node) {
        for (Node p = node; p != null; p = p.getParent()) {
            if (!p.isVisible()) return false;
        }
        return node.getScene() != null;
    }

    private static TitledPane details(Card card, long skillId) {
        return (TitledPane) card.lookup("#compare-practice-" + skillId).lookup(".compare-thresholds");
    }

    private static List<String> labels(TitledPane details) {
        return ((VBox) details.getContent()).getChildren().stream()
                .map(node -> ((Label) node).getText()).toList();
    }

    @Test
    void disjointStudentSelectionRendersActionsAndProofAtRealComparisonEntry() throws Exception {
        var snapshot = comparison(job(A, ANY, need(2, "Redis", 3)), job(B, ANY,
                new SkillCheck(5, "SQL", RequirementType.REQUIRED, 4, null, Status.UNKNOWN)));
        fx(() -> {
            Platform.setImplicitExit(false);
            var card = JobComparisonPage.targets(snapshot);
            var window = new Stage();
            try {
                var root = new VBox(card);
                window.setScene(new Scene(Navigator.scrollable(root), 480, 600));
                window.show(); root.applyCss(); root.layout();
                var fallback = (VBox) card.lookup("#compare-individual-next");
                assertNotNull(fallback);
                var first = (VBox) fallback.getChildren().get(1);
                var second = (VBox) fallback.getChildren().get(2);
                assertTrue(((Label) first.getChildren().getFirst()).getText().contains("单位甲"));
                assertTrue(((Label) first.getChildren().getLast()).getText().contains("下架"));
                assertTrue(((Label) second.getChildren().getFirst()).getText().contains("单位乙"));
                assertTrue(((Label) second.getChildren().getLast()).getText().contains("未评不代表不会"));
                assertTrue(fallback.lookupAll(".label").stream().map(Label.class::cast).allMatch(Label::isWrapText));
                assertNull(JobComparisonPage.targets(comparison(job(A, ANY, need(2, "Redis", 3)),
                        job(B, ANY, need(2, "Redis", 3)))).lookup("#compare-individual-next"));
                return null;
            } finally { window.close(); }
        });
    }

    @Test
    void actualStudentCardKeepsQualificationAndDisplaysEachThresholdWithNativeKeyboard() throws Exception {
        var sql = need(1, "SQL", 3);
        var redis = need(10, "Redis", 5);
        var snapshot = comparison(job(A, MASTER, sql), job(B, ANY, sql, redis),
                job(C, ANY, need(1, "SQL", 5), redis));
        Stage stage = fx(() -> {
            Platform.setImplicitExit(false);
            var card = JobComparisonPage.targets(snapshot);
            card.getStylesheets().add(JobComparisonPage.class.getResource("/css/comparison.css").toExternalForm());
            var next = new Button("下一项");
            next.setId("afterCard");
            var window = new Stage();
            var root = new VBox(8, card, next);
            var scene = new Scene(Navigator.scrollable(root), 550, 650);
            SkillMatchApp.applyTheme(scene);
            window.setScene(scene);
            window.show();
            window.requestFocus();
            root.applyCss();
            root.layout();
            return window;
        });
        try {
            fx(() -> {
                var scene = stage.getScene();
                var root = scene.getRoot();
                var card = (Card) root.lookup("#compare-targets");
                var first = details(card, 1L);
                var other = details(card, 10L);
                var more = (Button) card.lookup("#compare-more-practice");
                assertEquals("查看各岗门槛", first.getText());
                assertEquals("SQL · 查看各岗门槛", first.getAccessibleText());
                assertFalse(first.isExpanded());
                assertFalse(first.isAnimated());
                assertFalse(shown(first.getContent()));
                assertFalse(shown(other));
                assertTrue(card.lookupAll(".compare-below").stream().map(n -> ((Label) n).getText())
                        .anyMatch(line -> line.contains("单位甲") && line.contains("条件不符")));
                assertTrue(card.lookupAll(".compare-goal-note").stream().map(n -> ((Label) n).getText())
                        .anyMatch(line -> line.contains("2 / 3")));

                first.requestFocus();
                assertSame(first, scene.getFocusOwner());
                assertTrue(first.isFocused()); // 使用的正是原生 TitledPane 行为。
                root.applyCss();
                var focus = ((Region) first.lookup(".title")).getBorder().getStrokes().getFirst();
                assertEquals(Color.web("#153563"), focus.getTopStroke());
                assertEquals(2, focus.getWidths().getTop());
                key(first, KeyCode.ENTER, false);
                assertFalse(first.isExpanded());
                key(first, KeyCode.SPACE, false);
                assertTrue(first.isExpanded());
                assertSame(first, scene.getFocusOwner());
                assertEquals(List.of("本人自评：跟着做（第 2 档）", "共同练习目标：评估取舍（第 5 档）",
                                "B  同名研发岗（单位乙） · 此项最低要求：独立完成（第 3 档）",
                                "C  同名研发岗（单位丙） · 此项最低要求：评估取舍（第 5 档）",
                                "岗位条件按站内量表展示，具体要求请查看岗位详情。达到这一项不代表符合全部条件。"),
                        labels(first));
                assertTrue(shown(first.getContent()));
                assertTrue(((VBox) first.getContent()).getChildren().stream().map(Label.class::cast)
                        .allMatch(label -> label.isWrapText() && !label.isFocusTraversable()));
                key(first, KeyCode.SPACE, false);
                assertFalse(first.isExpanded());
                assertFalse(shown(first.getContent()));
                key(first, KeyCode.TAB, false);
                assertSame(more, scene.getFocusOwner());
                key(more, KeyCode.TAB, false);
                assertSame(root.lookup("#afterCard"), scene.getFocusOwner());

                more.fire();
                assertTrue(shown(other));
                assertFalse(other.isExpanded());
                other.requestFocus();
                key(other, KeyCode.SPACE, false);
                assertTrue(other.isExpanded());
                assertFalse(first.isExpanded());
                key(other, KeyCode.TAB, true);
                assertSame(more, scene.getFocusOwner());
                more.fire();
                assertFalse(shown(other));
                assertFalse(shown(other.getContent()));
                return null;
            });
        } finally {
            fx(() -> { stage.close(); return null; });
        }
    }

    @Test
    void longDetailsWrapInTheExistingPageScrollRatherThanAddingAnInnerScrollbar() throws Exception {
        var b = job(B, ANY, need(1, "SQL", 3));
        var l = b.listing();
        var longTitle = "高性能数据分析与跨平台检索工具研发实习岗".repeat(5);
        var longJob = new ComparedJob(new Listing(l.id(), longTitle, l.company(), l.city(),
                l.salaryMin(), l.salaryMax(), l.employment(), l.mode(), l.education(), null, null), b.skills(), false);
        var snapshot = comparison(longJob, job(C, ANY, need(1, "SQL", 4)));
        fx(() -> {
            var card = JobComparisonPage.targets(snapshot);
            card.getStylesheets().add(JobComparisonPage.class.getResource("/css/comparison.css").toExternalForm());
            var scroll = Navigator.scrollable(card);
            SkillMatchApp.applyTheme(new Scene(scroll, 640, 540));
            scroll.applyCss();
            var pane = details(card, 1L);
            pane.setExpanded(true);
            var label = (Label) ((VBox) pane.getContent()).getChildren().get(2);
            assertTrue(label.getText().contains(longTitle));
            double wideHeight = 0;
            for (int width : List.of(900, 480, 340)) {
                scroll.resize(width, 540);
                for (int i = 0; i < 4; i++) {
                    scroll.requestLayout();
                    scroll.layout();
                }
                assertEquals(0, pane.lookupAll(".scroll-pane").stream().filter(ScrollPane.class::isInstance).count());
                assertTrue(label.getWidth() > 0 && label.getWidth() <= scroll.getViewportBounds().getWidth());
                assertTrue(label.getHeight() >= label.prefHeight(label.getWidth()) - 1);
                if (width == 900) wideHeight = label.getHeight();
                else assertTrue(label.getHeight() > wideHeight, "窄窗口正文必须随文字折行增高");
            }
            return null;
        });
    }

    @Test
    void actualStudentCardKeepsMalformedExerciseNumbersOutAndAddsNoPaneWhenNoExerciseExists() throws Exception {
        var malformed = comparison(job(B, ANY, need(1, "SQL", 3)),
                job(C, ANY, need(1, "SQL", 5), new SkillCheck(1, "SQL", RequirementType.PREFERRED, 4, 2, Status.BELOW)));
        var noExercise = comparison(job(B, MASTER, need(1, "SQL", 3)),
                job(C, ANY, need(1, "SQL", 5)));
        fx(() -> {
            var card = JobComparisonPage.targets(malformed);
            var empty = JobComparisonPage.targets(noExercise);
            var root = new VBox(card, empty);
            new Scene(root, 450, 500);
            root.applyCss();
            root.layout();
            assertEquals(List.of("暂时无法核对各岗门槛，请查看岗位详情。"), labels(details(card, 1L)));
            assertTrue(empty.lookupAll(".compare-thresholds").isEmpty());
            return null;
        });
    }
}
