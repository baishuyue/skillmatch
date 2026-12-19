package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.JobAlertDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.service.JobAlertService.AlertView;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Production Home and subscription list, real aggregation service, synthetic repository (no DB). */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class SubscriptionCountsFxTest {
    private static final Session SELF = new Session(23, "fixture", Role.STUDENT, "合成学生");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 5, 1, 9, 0);

    private static JobAlert alert(long id, String city, Long category, boolean enabled) {
        return new JobAlert(id, SELF.userId(), category, city, null, null, null,
                RemotePreference.ANY, enabled, NOW);
    }
    private static <T>T fx(Callable<T> call) throws Exception {
        var task = new FutureTask<>(call);
        try { Platform.startup(task); } catch (IllegalStateException started) { Platform.runLater(task); }
        return task.get(15, TimeUnit.SECONDS);
    }
    private static void await(BooleanSupplier cond) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!fx(cond::getAsBoolean) && System.nanoTime() < end) Thread.sleep(20);
        assertTrue(fx(cond::getAsBoolean), "asynchronous page load");
    }
    private static List<Labeled> labels(Page p) {
        return java.util.stream.Stream.concat(p.lookupAll(".label").stream(), p.lookupAll(".hyperlink").stream()).filter(Labeled.class::isInstance)
                .map(Labeled.class::cast).toList();
    }
    private static class Fixture {
        final AppContext ctx = mock(AppContext.class, RETURNS_DEEP_STUBS);
        final JobAlertDao dao = mock(JobAlertDao.class);
        final JobAlert wide = alert(41, "东莞", null, true), narrow = alert(42, "东莞", 9L, true),
                empty = alert(43, "深圳", null, true), paused = alert(44, "东莞", null, false);
        final SessionManager sessions = new SessionManager();
        Fixture() {
            var cats = mock(JobCategoryDao.class);
            when(cats.findById(9L)).thenReturn(Optional.of(new JobCategory(9, "机器人", null)));
            // The same two job IDs qualify for both the city subscription and its category subset.
            Map<Long, Set<Long>> matches = Map.of(41L, Set.of(101L, 102L), 42L, Set.of(101L, 102L),
                    43L, Set.of(), 44L, Set.of(101L));
            when(dao.listByUser(SELF.userId())).thenReturn(List.of(wide, narrow, empty, paused));
            when(dao.countNewMatches(any())).thenAnswer(i -> (long) matches.get(i.<JobAlert>getArgument(0).id()).size());
            var service = new JobAlertService(mock(AccessService.class), null, dao, cats, null);
            when(ctx.jobAlertService()).thenReturn(service);
            when(ctx.navigator().workingStudentId()).thenReturn(7L);
            when(ctx.recommendationService().latestRun(SELF, 7)).thenReturn(null);
            when(ctx.learningPathService().activePath(SELF, 7)).thenReturn(null);
            sessions.login(SELF);
        }
        HomePage home() throws Exception {
            return fx(()->{ var p = new HomePage(ctx, sessions); p.build(); new Scene(p, 960, 640);
                p.refresh(); return p; });
        }
    }

    @Test void overlappingJobsAreNotCountedAsUniqueVacanciesOnHome() throws Exception {
        var f = new Fixture();
        var page = f.home();
        await(()->labels(page).stream().anyMatch(n -> String.valueOf(n.getText()).contains("岗位订阅提醒 ·")));
        fx(()->{
            var text = labels(page).stream().map(Labeled::getText).filter(Objects::nonNull).toList();
            assertTrue(text.contains("岗位订阅提醒 · 3 条启用，2 条有新匹配"), text::toString);
            assertTrue(text.stream().anyMatch(s->s.contains("机器人") && s.contains("订阅以来新增 2 个")),text::toString);
            assertTrue(text.stream().anyMatch(s->s.contains("深圳") && s.contains("订阅以来新增 0 个")),text::toString);
            var open = labels(page).stream().filter(Hyperlink.class::isInstance).map(Hyperlink.class::cast)
                    .filter(link->link.getText().contains("机器人") && link.getText().contains("全部匹配岗位"))
                    .findFirst().orElseThrow();
            assertTrue(open.isFocusTraversable());
            open.fire();
            verify(f.ctx.navigator()).jobs(new JobAlertService.AlertConditions(9L, "东莞", null, null, null, RemotePreference.ANY));
            return null;
        });
        verify(f.dao,never()).countNewMatches(f.paused);
    }

    @Test void noMatchingActiveSubscriptionIsDifferentFromNoActiveSubscriptions() throws Exception {
        var f = new Fixture();
        when(f.dao.listByUser(SELF.userId())).thenReturn(List.of(f.empty, f.paused));
        var p=f.home();
        await(()->labels(p).stream().anyMatch(n->"岗位订阅提醒 · 1 条启用，0 条有新匹配".equals(n.getText())));
        var title=fx(()->labels(p).stream().filter(n->n.getText()!=null && n.getText().startsWith("岗位订阅提醒")).findFirst().orElseThrow());
        when(f.dao.listByUser(SELF.userId())).thenReturn(List.of(f.paused));
        fx(()->{p.refresh();return null;});
        await(()->!title.getParent().isVisible());
        assertFalse(fx(()->title.getParent().isManaged()));
        verify(f.dao, never()).countNewMatches(f.paused);
    }

    @Test void pausedIsNotMisrepresentedAsMeasuredZeroOnList() throws Exception {
        var f=new Fixture();
        when(f.ctx.navigator().isCurrent(any())).thenReturn(true);
        var p=fx(()->{var v=new JobAlertPage(f.ctx,f.sessions);v.build();new Scene(v,960,640);v.refresh();return v;});
        await(()->((TableView<?>)p.lookup(".table-view")).getItems().size()==4);
        fx(()->{
            @SuppressWarnings("unchecked") var table=(TableView<AlertView>)p.lookup(".table-view");
            var counts=table.getColumns().stream().filter(c->c.getText().equals("新匹配岗位")).findFirst().orElseThrow();
            assertEquals("2 个",counts.getCellData(0));
            assertEquals("2 个",counts.getCellData(1));
            assertEquals("0 个",counts.getCellData(2));
            assertEquals("不统计",counts.getCellData(3));
            return null;
        });
        verify(f.dao,never()).countNewMatches(f.paused);
    }
}
