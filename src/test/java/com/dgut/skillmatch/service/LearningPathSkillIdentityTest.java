package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.ui.AppContext;
import com.dgut.skillmatch.ui.LearningPathPage;
import com.dgut.skillmatch.ui.Navigator;
import com.dgut.skillmatch.ui.SessionManager;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LearningPathSkillIdentityTest {
    private static final long STUDENT = 7, JOB = 31, RUN = 55, PATH = 92;
    private static final long LARGE = (1L << 32) + 17;
    private final Session actor = new Session(23, "student", Role.STUDENT, "学生");
    private final SkillDao skills = mock(SkillDao.class);
    private final StudentSkillDao ratings = mock(StudentSkillDao.class);
    private final LearningPathDao paths = mock(LearningPathDao.class);
    private final LearningResourceDao resources = mock(LearningResourceDao.class);
    private final MatchResultDao matches = mock(MatchResultDao.class);
    private final RecommendationRunDao runs = mock(RecommendationRunDao.class);
    private final ConnectionManager db = mock(ConnectionManager.class);
    private final Connection conn = mock(Connection.class);
    private final LearningPathService service = new LearningPathService(mock(AccessService.class),
            new TransactionManager(db), paths, resources, skills, ratings, runs, matches);

    @BeforeEach void setup() throws Exception {
        when(db.getConnection()).thenReturn(conn);
        when(conn.getAutoCommit()).thenReturn(true);
        when(runs.listByStudent(STUDENT, 1)).thenReturn(List.of(
                new RecommendationRun(RUN, STUDENT, "3.0", null, 1, 1, null)));
        var result = new LearningPath(PATH, STUDENT, JOB, "目标岗位 能力补齐计划", PathStatus.ACTIVE, null);
        when(paths.insert(eq(conn), eq(STUDENT), eq(JOB), anyString())).thenReturn(PATH);
        when(paths.findById(conn, PATH)).thenReturn(Optional.of(result));
    }

    private void catalog(Skill... rows) {
        var all = List.of(rows);
        when(skills.list(false)).thenReturn(all);
        when(skills.list(true)).thenReturn(all.stream().filter(k -> k.status() == SkillStatus.ACTIVE).toList());
    }
    private static Skill active(long id, String name) { return new Skill(id, name, null, null, SkillStatus.ACTIVE); }
    private static Skill disabled(long id, String name) { return new Skill(id, name, null, null, SkillStatus.DISABLED); }
    private static String item(String name) { return "[{\"skill\":\"" + name + "\"}]"; }
    private void recommendation(String gaps, String strengths, RequirementAudit audit) {
        var detail = new MatchDetail(JOB, "目标岗位", "单位", "", null, null, null, null,
                strengths, gaps, "{}", MatchInsights.empty(), audit, null);
        when(matches.findInRun(RUN, JOB)).thenReturn(Optional.of(detail));
    }

    @Test void standaloneUsesOnlyEnabledSkillsFromGapsStrengthsAndRatings() throws Exception {
        catalog(disabled(11,"已停差距"), disabled(12,"已停优势"), disabled(13,"已停自评"), active(14,"在用自评"));
        recommendation(item("已停差距"), item("已停优势"), null);
        when(ratings.listByStudent(STUDENT)).thenReturn(List.of(new StudentSkill(STUDENT,13,5,null),
                new StudentSkill(STUDENT,14,3,null)));
        assertEquals(PATH, service.generateFromLatest(actor, STUDENT, JOB).path().id());
        verify(paths).insertItem(conn, PATH, 14, null, 1, 8);
        verify(paths, times(1)).insertItem(eq(conn), eq(PATH), anyLong(), any(), anyInt(), anyInt());
        verify(resources).listBySkill(14);
        verifyNoMoreInteractions(resources);
    }

    @Test void savedRatingLooksUpItsEntireBigintNeverAnUnratedLowWordAlias() throws Exception {
        catalog(active(17,"同低位但未自评"), active(LARGE,"实际自评"));
        recommendation("[]", "[]", null);
        when(ratings.listByStudent(STUDENT)).thenReturn(List.of(new StudentSkill(STUDENT,LARGE,4,null)));
        service.generateFromLatest(actor, STUDENT, JOB);
        verify(paths).insertItem(conn, PATH, LARGE, null, 1, 8);
        verify(resources, never()).listBySkill(17);
    }

    @Test void disabledOnlyDoesNotWriteAnEmptyOrRetiredPlan() {
        catalog(disabled(11,"已停"));
        recommendation(item("已停"), "[]", null);
        assertThrows(ValidationException.class, () -> service.generateFromLatest(actor, STUDENT, JOB));
        verifyNoInteractions(db, resources);
    }

    @Test void staleRequiredSkillOnDetailIsNotSilentlySubstitutedByAnActiveAlternative() {
        var ok = new RequirementAudit.Check("不限", RequirementAudit.Status.UNLISTED);
        var audit = new RequirementAudit("Q1", JOB, ok, ok, ok, List.of(
                new RequirementAudit.Skill(11, "旧技能", 4, 2, BigDecimal.ONE)));
        catalog(disabled(11,"旧技能"), active(98,"备选"));
        recommendation(item("备选"), "[]", audit);
        assertThrows(ValidationException.class, () -> service.generateFromLatest(actor, STUDENT, JOB, RUN));
        verifyNoInteractions(db, resources);
    }

    @Test void existingPathKeepsItsRetiredStepsAndTheirCompletionEvidence() {
        var existing = new LearningPath(PATH, STUDENT, JOB, "历史计划", PathStatus.ACTIVE, null);
        var done = new LearningPathItem(8, PATH, 11,"已停",null, null, 1,8,true,null);
        when(paths.findActiveByStudent(STUDENT)).thenReturn(Optional.of(existing));
        when(paths.listItems(PATH)).thenReturn(List.of(done));
        when(paths.hasActivePath(STUDENT)).thenReturn(true);
        assertEquals(List.of(done), service.activePath(actor, STUDENT).items());
        assertEquals("BIZ-005", assertThrows(BusinessException.class, () ->
                service.generateFromLatest(actor, STUDENT, JOB)).getErrorCode());
        verifyNoInteractions(db, resources, skills);
    }

    @Test void archivedPathRemainsReadableWithOriginalSkillAndCompletion() {
        var archived = new LearningPath(PATH, STUDENT, JOB, "以前的路径", PathStatus.ARCHIVED, null);
        var done = new LearningPathItem(8, PATH, 11, "已停", null, null, 1, 8, true, null);
        when(paths.findById(PATH)).thenReturn(Optional.of(archived));
        when(paths.listItems(PATH)).thenReturn(List.of(done));
        var read = service.viewPath(actor, PATH);
        assertEquals(archived, read.path());
        assertEquals(List.of(done), read.items());
        verifyNoInteractions(db, resources, skills);
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var future = new FutureTask<>(action);
        try { Platform.startup(future); } catch (IllegalStateException running) { Platform.runLater(future); }
        return future.get(45, TimeUnit.SECONDS);
    }

    private static void awaitFx(BooleanSupplier ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!fx(ready::getAsBoolean)) {
            if (System.nanoTime() > deadline) fail("页面未显示预期状态");
            Thread.sleep(15);
        }
    }

    private static DialogPane dialog(String header) {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).filter(p -> header.equals(p.getHeaderText()))
                .findFirst().orElse(null);
    }

    @EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
    @Test void studentGeneratesThroughTheRealButtonAndSeesTheActualSavedSkill() throws Exception {
        catalog(active(17,"错误的低位同号技能"), active(LARGE,"实际自评技能"), disabled(11,"撤下的技能"));
        recommendation(item("撤下的技能"), "[]", null);
        when(ratings.listByStudent(STUDENT)).thenReturn(List.of(new StudentSkill(STUDENT,LARGE,4,null)));
        var saved = new CopyOnWriteArrayList<LearningPathItem>();
        doAnswer(inv -> {
            long id = inv.getArgument(2);
            String name = id == LARGE ? "实际自评技能" : id == 17 ? "错误的低位同号技能" : "撤下的技能";
            saved.add(new LearningPathItem(8, PATH, id, name, null, null,
                    inv.getArgument(4), inv.getArgument(5), false, null));
            return null;
        }).when(paths).insertItem(eq(conn), eq(PATH), anyLong(), any(), anyInt(), anyInt());
        when(paths.listItems(PATH)).thenAnswer(i -> List.copyOf(saved));
        when(paths.findActiveByStudent(STUDENT)).thenAnswer(i -> saved.isEmpty() ? Optional.empty()
                : Optional.of(new LearningPath(PATH, STUDENT, JOB, "新学习路径", PathStatus.ACTIVE, null)));
        var ctx = mock(AppContext.class);
        var nav = mock(Navigator.class);
        var recommendations = mock(RecommendationService.class);
        when(nav.workingStudentId()).thenReturn(STUDENT);
        when(ctx.navigator()).thenReturn(nav);
        when(ctx.learningPathService()).thenReturn(service);
        when(ctx.recommendationService()).thenReturn(recommendations);
        var row = matches.findInRun(RUN, JOB).orElseThrow();
        when(recommendations.latestRun(actor, STUDENT)).thenReturn(new RecommendationService.GenerationResult(
                RUN, null, "", 1, 1, List.of(row)));
        var sessions = new SessionManager();
        class ActualPage extends LearningPathPage {
            ActualPage(AppContext c, SessionManager sm) { super(c, sm); }
            void mount() { super.build(); }
            Button generateButton() { return lookupAll(".button").stream().filter(Button.class::isInstance)
                    .map(Button.class::cast).filter(b -> "生成学习路径".equals(b.getText())).findFirst().orElseThrow(); }
        }
        ActualPage page = fx(() -> {
            Platform.setImplicitExit(false); sessions.login(actor);
            var p = new ActualPage(ctx, sessions); p.mount();
            var stage = new Stage(); stage.setScene(new Scene(p, 900, 600)); stage.show(); p.refresh();
            return p;
        });
        try {
            awaitFx(() -> ((ComboBox<?>)page.lookup(".combo-box")).getValue() != null);
            Platform.runLater(() -> page.generateButton().fire());
            awaitFx(() -> dialog("生成学习路径") != null);
            Platform.runLater(() -> ((Button)dialog("生成学习路径").lookupButton(ButtonType.OK)).fire());
            awaitFx(() -> dialog("已生成") != null);
            fx(() -> { ((Button)dialog("已生成").lookupButton(ButtonType.OK)).fire(); return null; });
            awaitFx(() -> !page.lookupAll(".check-box").isEmpty());
            assertEquals(List.of("第 1 步 · 实际自评技能"), fx(() -> page.lookupAll(".check-box").stream()
                    .map(CheckBox.class::cast).map(CheckBox::getText).toList()));
            assertEquals(List.of(LARGE), saved.stream().map(LearningPathItem::skillId).toList());
        } finally {
            fx(() -> { for (var window : List.copyOf(Window.getWindows())) window.hide(); return null; });
        }
    }
}
