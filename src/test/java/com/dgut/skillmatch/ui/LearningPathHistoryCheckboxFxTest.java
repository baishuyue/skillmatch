package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.LearningPathService;
import com.dgut.skillmatch.service.Session;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Window;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A real checkbox loses to an already-completed path; refresh must be read-only. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class LearningPathHistoryCheckboxFxTest {
    private static <T> T fx(Callable<T> call) throws Exception {
        var task = new FutureTask<>(call);
        try { Platform.startup(task); } catch (IllegalStateException started) { Platform.runLater(task); }
        return task.get(12, TimeUnit.SECONDS);
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!fx(condition::getAsBoolean) && System.nanoTime() < end) Thread.sleep(15);
        assertTrue(fx(condition::getAsBoolean));
    }
    private static DialogPane error() {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).filter(p -> "勾选失败".equals(p.getHeaderText()))
                .findFirst().orElse(null);
    }
    @Test void rejectedCheckboxShowsPriorValueThenRefreshesWithoutAnotherWrite() throws Exception {
        var session = new Session(37, "learner", Role.STUDENT, "学习者");
        var sessions = new SessionManager();
        sessions.login(session);
        AppContext ctx = mock(AppContext.class, RETURNS_DEEP_STUBS);
        var service = mock(LearningPathService.class);
        when(ctx.learningPathService()).thenReturn(service);
        when(ctx.navigator().workingStudentId()).thenReturn(71L);
        when(ctx.navigator().isCurrent(any())).thenReturn(true);
        when(ctx.recommendationService().latestRun(session, 71L)).thenReturn(null);
        var path = new LearningPath(11, 71, 4, "合成计划", PathStatus.ACTIVE, LocalDateTime.now());
        var item = new LearningPathItem(81,11,3,"合成技能",null,null,1,1,false,null);
        when(service.listPaths(session,71L)).thenReturn(List.of(path));
        when(service.activePath(session,71L)).thenReturn(
                new LearningPathService.PathView(path,List.of(item))).thenReturn(null);
        doThrow(new BusinessException("BIZ-003","学习路径已结束")).when(service).markItemDone(session,81L,true);
        var page = fx(() -> {
            // No primary stage in Monocle: closing the only alert must not stop the toolkit.
            Platform.setImplicitExit(false);
            var p = new LearningPathPage(ctx,sessions); p.build(); new Scene(p,960,700);
            p.refresh(); return p;
        });
        await(() -> page.lookup(".check-box") != null);
        var box = fx(() -> (CheckBox) page.lookup(".check-box"));
        fx(() -> { box.fire(); return null; });
        await(() -> error() != null);
        try {
            assertFalse(fx(box::isSelected), "failed tick must not appear saved");
        } finally {
            fx(() -> { var pane=error(); if (pane!=null) ((Button)pane.lookupButton(ButtonType.OK)).fire(); return null; });
        }
        await(() -> page.lookup(".check-box") == null);
        verify(service,times(1)).markItemDone(session,81L,true);
    }
}
