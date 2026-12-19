package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real read service + real recommendation page; synthetic DAOs only, no external services. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class RecommendationSnapshotFxTest {
    static final Session SELF = new Session(99,"fixture",Role.STUDENT,"合成学生");
    static final Student STUDENT = new Student(7,99,"s-fixture","合成学生",null,null,EducationLevel.BACHELOR,2028,null,false);
    static final LocalDateTime TIME_A = LocalDateTime.of(2026,9,3,11,15), TIME_B = LocalDateTime.of(2026,9,4,9,35);
    static final long A=51,B=52;
    static StudentProfile profile(int level) {
        return new StudentProfile(STUDENT,null,level==0 ? List.of() : List.of(new StudentSkill(7,11,level,null)),List.of(),List.of(),List.of(),null);
    }
    static RecommendationRun run(long id, LocalDateTime stamp, String hash) {
        return new RecommendationRun(id,7,"INTERNAL-ENGINE",hash,1,1,stamp);
    }
    static MatchDetail row(long id, int savedLevel) {
        return row(id, 11L, savedLevel);
    }
    static MatchDetail row(long id, long skillId, int savedLevel) {
        var job = new Job(id,"日志验收岗 "+id,3,"合成单位","深圳",null,null,EducationRequirement.ANY,null,null,"","",
                EmploymentType.BOTH,WorkMode.ONSITE,JobStatus.PUBLISHED,"FIXTURE",null);
        var req=new JobRequirement(job,"研发",List.of(new JobSkill(id,skillId,"Java",RequirementType.REQUIRED,3,BigDecimal.ONE)),List.of());
        var saved = new StudentProfile(STUDENT,null,savedLevel==0 ? List.of() : List.of(new StudentSkill(7,skillId,savedLevel,null)),
                List.of(),List.of(),List.of(),null);
        var audit=RequirementAudit.capture(saved,req);
        String raw=JsonUtils.toJson(Map.of("enhance",Map.of("effectiveVersion","3.0","requirements",audit)));
        return new MatchDetail(id,job.title(),"合成单位","深圳",null,BigDecimal.valueOf(71),BigDecimal.valueOf(0.4),MatchLevel.GOOD,
                "[]","[]",raw,MatchInsights.fromExplanation(raw));
    }

    static <T>T fx(Callable<T> cmd) throws Exception {
        var task=new FutureTask<>(cmd);
        try { Platform.startup(task); } catch (IllegalStateException running) { Platform.runLater(task); }
        return task.get(15,TimeUnit.SECONDS);
    }
    static String labels(RecommendationPage p) {
        return p.lookupAll(".label").stream().filter(n->n.isVisible() && n instanceof Label)
                .map(n->((Label)n).getText()).filter(Objects::nonNull).collect(Collectors.joining("\n"));
    }
    static TableView<?> table(RecommendationPage p) { return (TableView<?>)p.lookup("#recommendationResults"); }
    static void await(Callable<Boolean> ok) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!fx(ok) && System.nanoTime()<end) Thread.sleep(15);
        assertTrue(fx(ok),"page did not show the requested read");
    }

    static class Fixture {
        final RecommendationRunDao runs=mock(RecommendationRunDao.class);
        final MatchResultDao details=mock(MatchResultDao.class);
        final AccessService access=mock(AccessService.class);
        final RecommendationService service=spy(new RecommendationService(access,null,null,null,null,null,null,null,null,
                null,null,null,null,null,runs,details,null));
        final AppContext ctx=mock(AppContext.class,RETURNS_DEEP_STUBS);
        final AtomicInteger level=new AtomicInteger(1);
        final SessionManager sessions=new SessionManager();
        final RecommendationPage page;
        Fixture(List<RecommendationRun> history,List<RecommendationRun> latest) throws Exception {
            this(history,latest,1,1);
        }
        Fixture(List<RecommendationRun> history,List<RecommendationRun> latest,int oldLevel,int now) throws Exception {
            level.set(now);
            when(runs.listByStudent(7,50)).thenReturn(history);
            when(runs.listByStudent(7,1)).thenReturn(latest);
            when(details.listByRun(A)).thenReturn(List.of(row(301,oldLevel)));
            when(details.listByRun(B)).thenReturn(List.of(row(302,oldLevel)));
            doReturn(false).when(service).canReviewSkills(SELF);
            when(ctx.recommendationService()).thenReturn(service);
            when(ctx.navigator().isCurrent(any())).thenReturn(true);
            when(ctx.navigator().workingStudentId()).thenReturn(7L);
            when(ctx.studentService().getProfileView(SELF,7)).thenReturn(new StudentService.ProfileView(
                    STUDENT,"",List.of(),List.of(),List.of(),List.of(),Optional.empty(),null));
            when(ctx.studentSkillDao().listByStudent(7)).thenAnswer(i->profile(level.get()).skills());
            when(ctx.interestService().listInterests(SELF,7)).thenReturn(List.of());
            page=fx(()->{
                sessions.login(SELF); var p=new RecommendationPage(ctx,sessions);
                p.build(); new Scene(p,1040,760); p.applyCss(); p.layout(); p.refresh(); return p;
            });
        }
        void rowsReady() throws Exception { await(()->table(page).getItems().size()==1 && page.lookup("#selectedJobGuidance").isVisible()); }
        String visible() throws Exception { return fx(()->labels(page)); }
        void noWrite() {
            verify(service,never()).generate(any(),anyLong());
            verify(service,never()).generate(any(),anyLong(),anyString());
        }
    }
    @Test void timestampAndSavedJobMustBelongToOneRunEvenWhenANewerRunAppears() throws Exception {
        var old=run(A,TIME_A,ProfileHasher.hash(profile(1)));
        var fresh=run(B,TIME_B,ProfileHasher.hash(profile(1)));
        var f=new Fixture(List.of(old),List.of(fresh));
        f.rowsReady();
        assertEquals("日志验收岗 302",fx(()->table(f.page).getColumns().get(1).getCellData(0)));
        String seen=f.visible();
        System.out.println("C43 displayed job=302, contains old date="+seen.contains("2026-09-03")+", correct date/time="+seen.contains("2026-09-04 09:35"));
        assertFalse(seen.contains("2026-09-03"),seen);
        assertTrue(seen.contains("2026-09-04 09:35"),seen);
        verify(f.runs,never()).listByStudent(7,50);
        verify(f.details).listByRun(B);
        f.noWrite();
    }
    @Test void editingSelfRatingDoesNotUpdateTheSavedScoreOrPresentTheOldActionAsNew() throws Exception {
        var old=run(A,TIME_A,ProfileHasher.hash(profile(1)));
        var f=new Fixture(List.of(old),List.of(old));
        f.rowsReady();
        String before=f.visible();
        assertFalse(before.contains("必需技能的自评与生成时不同") || before.contains("画像未变化"),before);
        assertTrue(before.contains("Java 自评低于参考目标"),before);
        f.level.set(5);
        fx(()->{f.page.refresh(); return null;});
        await(()->f.page.lookup("#selectedJobGuidance").isVisible());
        String after=f.visible();
        System.out.println("C43 edited Java 1->5; saved guidance present="+after.contains("Java 自评低于参考目标")+", changed-profile notice="+after.contains("必需技能的自评与生成时不同"));
        assertTrue(after.contains("必需技能的自评与生成时不同"),after);
        assertTrue(after.contains("Java 自评低于参考目标"),after);
        assertTrue(after.contains("生成推荐") && after.contains("不会自动更新"),after);
        assertTrue(after.contains("当前画像完整度"),after);
        assertEquals("生成时完整度",fx(()->table(f.page).getColumns().get(5).getText()));
        assertTrue(String.valueOf(fx(()->table(f.page).getColumns().get(3).getCellData(0))).startsWith("71"));
        assertFalse(after.contains("INTERNAL-ENGINE") || after.contains(old.profileHash()),after);
        f.noWrite();
    }
    @Test void missingOldProfileEvidenceAndMissingTimeMustNotBeGuessed() throws Exception {
        var old=run(A,null,"legacy");
        var f=new Fixture(List.of(old),List.of(old));
        f.rowsReady();
        String seen=f.visible();
        assertFalse(seen.contains("必需技能的自评与生成时不同") || seen.contains("画像未变化"),seen);
        assertTrue(seen.contains("生成时间未记录"),seen);
        assertTrue(seen.contains("不会自动更新"),seen);
        f.noWrite();
    }
    @Test void newlyAssessedSkillWasUnknownNotZeroWhenThisRunWasSaved() throws Exception {
        var old=run(A,TIME_A,ProfileHasher.hash(profile(0)));
        var f=new Fixture(List.of(old),List.of(old),0,5);
        f.rowsReady();
        String seen=f.visible();
        assertTrue(seen.contains("必需技能的自评与生成时不同"),seen);
        assertTrue(seen.contains("Java 未填自评，不代表不会"),seen);
        assertFalse(seen.contains("Java 自评已达到参考目标"),seen);
        f.noWrite();
    }
    @Test void contradictoryPriorRatingsAreNotAConfirmedChange() throws Exception {
        assertSavedRatingNotice(List.of(row(301,1),row(302,4)),profile(1).skills(),false);
        assertSavedRatingNotice(List.of(row(302,4),row(301,1)),profile(1).skills(),false);
    }

    @Test void savedUnratedAndSavedNumberDisagreeWithoutTreatingUnratedAsZero() throws Exception {
        assertSavedRatingNotice(List.of(row(301,0),row(302,4)),List.of(),false);
    }

    @Test void exactLongSkillIdsDoNotCollideAndCanStillProveAnIndependentChange() throws Exception {
        long highId = 4_294_967_307L; // same low 32 bits as skill 11
        assertSavedRatingNotice(List.of(row(301,11L,1),row(302,highId,4)),
                List.of(new StudentSkill(7,11L,1,null),new StudentSkill(7,highId,4,null)),false);
        assertSavedRatingNotice(List.of(row(301,11L,1),row(302,11L,4),row(303,highId,2)),
                List.of(new StudentSkill(7,11L,1,null),new StudentSkill(7,highId,5,null)),true);
    }

    @Test void repeatedConsistentPriorRatingsCanProveAChangeButAnInvalidCurrentRatingCannot() throws Exception {
        var matching = List.of(row(301,2),row(302,2));
        assertSavedRatingNotice(matching,profile(5).skills(),true);
        assertSavedRatingNotice(matching,profile(9).skills(),false);
        assertSavedRatingNotice(matching,List.of(new StudentSkill(7,11L,2,null),new StudentSkill(7,11L,5,null)),false);
    }

    private static void assertSavedRatingNotice(List<MatchDetail> rows,List<StudentSkill> current,boolean shouldShow)
            throws Exception {
        var old = run(A,TIME_A,ProfileHasher.hash(profile(1)));
        var f = new Fixture(List.of(old),List.of(old));
        f.rowsReady();
        var fullRun = new RecommendationRun(A,7,old.algorithmVersion(),old.profileHash(),rows.size(),rows.size(),TIME_A);
        when(f.runs.listByStudent(7,50)).thenReturn(List.of(fullRun));
        when(f.runs.listByStudent(7,1)).thenReturn(List.of(fullRun));
        when(f.details.listByRun(A)).thenReturn(rows);
        when(f.ctx.studentSkillDao().listByStudent(7)).thenReturn(current);
        fx(()->{f.page.refresh();return null;});
        await(()->table(f.page).getItems().size()==rows.size() && f.page.lookup("#selectedJobGuidance").isVisible());
        String seen = f.visible();
        assertEquals(shouldShow,seen.contains("必需技能的自评与生成时不同"),seen);
        assertTrue(seen.contains("分数和建议不会自动更新"),seen);
        assertFalse(seen.contains("画像未变化"),seen);
        f.noWrite();
    }

    @Test void anotherLoginDuringRefreshCannotRestoreThePreviousStudentsData() throws Exception {
        var old=run(A,TIME_A,ProfileHasher.hash(profile(1)));
        var f=new Fixture(List.of(old),List.of(old),1,4);
        f.rowsReady();
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        var finished=new CountDownLatch(1);
        doAnswer(i->{
            entered.countDown(); if (!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("not released");
            finished.countDown(); return List.of(row(301,1));
        }).when(f.details).listByRun(A);
        try {
            fx(()->{f.page.refresh();return null;});
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            assertTrue(fx(()->table(f.page).getItems().isEmpty()),"old rows visible during another authorized read");
            fx(()->{f.sessions.login(new Session(100,"other",Role.STUDENT,"另一个学生"));return null;});
        } finally { release.countDown(); }
        assertTrue(finished.await(5,TimeUnit.SECONDS));
        await(()->!table(f.page).isVisible() && labels(f.page).contains("重新打开推荐"));
        assertFalse(f.visible().contains("2026-09-03") || f.visible().contains("必需技能的自评与生成时不同"));
        f.noWrite();
    }
    @Test void noRunShowsNoCachedScoresOrStaleWarning() throws Exception {
        var f=new Fixture(List.of(),List.of());
        await(()->!table(f.page).isVisible() && labels(f.page).contains("还没有推荐结果"));
        String seen=f.visible();
        assertTrue(seen.contains("还没有推荐结果"),seen);
        assertFalse(seen.contains("必需技能的自评与生成时不同") || seen.contains("生成时间未记录"),seen);
        verifyNoInteractions(f.details);
        f.noWrite();
    }
}
