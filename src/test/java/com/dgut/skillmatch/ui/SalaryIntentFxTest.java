package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic saved run and production recommendation screen. No MySQL, external API or real account. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class SalaryIntentFxTest {
    private static final Session SELF = new Session(99,"salary-fixture",Role.STUDENT,"合成甲");
    private static final Student STUDENT = new Student(7,99,"fixture","合成甲",null,null,EducationLevel.BACHELOR,2028,null,false);
    private static final StudentProfile PROFILE = new StudentProfile(STUDENT,null,List.of(new StudentSkill(7,11,3,null)),
            List.of(),List.of(),List.of(),new CareerPreference(7,3L,null,10000,null,EmploymentType.BOTH,RemotePreference.ANY,null));

    private static MatchDetail row(long id, String title, Integer ceiling, boolean historical) {
        var job = new Job(id,title,3,"合成单位","深圳",null,ceiling,EducationRequirement.ANY,null,null,"","",
                EmploymentType.BOTH,WorkMode.ONSITE,JobStatus.PUBLISHED,"FIXTURE",null);
        var req = new JobRequirement(job,"研发",List.of(new JobSkill(id,11,"Java",RequirementType.REQUIRED,3,BigDecimal.ONE)),List.of());
        var audit = RequirementAudit.capture(PROFILE,req);
        var intent = IntentShortlist.capture(PROFILE,req);
        if (historical) intent=new IntentShortlist.Snapshot("I1",id,intent.category(),intent.city(),
                IntentShortlist.Signal.UNKNOWN,intent.employment(),intent.workMode());
        String json = JsonUtils.toJson(Map.of("enhance",Map.of("effectiveVersion","3.0","requirements",audit,"intent",intent)));
        return new MatchDetail(id,title,"合成单位","深圳",null,BigDecimal.valueOf(80),BigDecimal.ONE,MatchLevel.GOOD,
                "[]","[]",json,MatchInsights.fromExplanation(json));
    }

    private static <T>T fx(Callable<T> action) throws Exception {
        var task=new FutureTask<>(action);
        try { Platform.startup(task); } catch(IllegalStateException alreadyRunning) { Platform.runLater(task); }
        return task.get(15,TimeUnit.SECONDS);
    }

    @Test void studentCanTellProvedSalaryDifferenceFromUnknownWithoutLosingOriginalRank() throws Exception {
        var ctx=mock(AppContext.class,RETURNS_DEEP_STUBS);
        when(ctx.navigator().workingStudentId()).thenReturn(7L);
        when(ctx.navigator().isCurrent(any())).thenReturn(true);
        when(ctx.studentService().getProfileView(SELF,7)).thenReturn(new StudentService.ProfileView(
                STUDENT,"",List.of(),List.of(),List.of(),List.of(),Optional.empty(),null));
        when(ctx.studentSkillDao().listByStudent(7)).thenReturn(PROFILE.skills());
        when(ctx.recommendationService().listRuns(SELF,7)).thenReturn(List.of());
        when(ctx.interestService().listInterests(SELF,7)).thenReturn(List.of());
        var rows=List.of(row(31,"区间未定",12000,false),row(32,"已知上限",8000,false),row(33,"历史未核",8000,true));
        when(ctx.recommendationService().latestRun(SELF,7)).thenReturn(
                new RecommendationService.GenerationResult(15,"3.0","fixture",3,3,rows));
        var page=fx(()->{
            var sessions=new SessionManager(); sessions.login(SELF);
            var p=new RecommendationPage(ctx,sessions); p.build(); new Scene(p,1000,720); p.applyCss(); p.layout();
            p.refresh(); return p;
        });
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!fx(()->page.lookup("#intentFirst").isVisible()) && System.nanoTime()<deadline) Thread.sleep(25);
        fx(()->{
            var toggle=(CheckBox)page.lookup("#intentFirst");
            var table=(TableView<?>)page.lookup("#recommendationResults");
            var groups=(ComboBox<?>)page.lookup("#intentGroup");
            var summary=(Label)page.lookup("#requirementsSummary");
            assertTrue(toggle.isVisible(),"recommended evidence run finished");
            var original=List.copyOf(table.getItems());
            assertEquals(3,original.size());
            toggle.fire(); groups.getSelectionModel().select(2);
            assertEquals(List.of(original.get(1)),List.copyOf(table.getItems()));
            assertTrue(summary.getText().contains("月薪区间无交集"),summary::getText);
            assertTrue(((Label)page.lookup("#intentSummary")).getText().contains("不同偏好不是应聘限制"));
            groups.getSelectionModel().select(1);
            assertEquals(List.of(original.get(0),original.get(2)),List.copyOf(table.getItems()));
            table.getSelectionModel().select(1);
            assertTrue(summary.getText().contains("历史未核"));
            assertTrue(summary.getText().contains("月薪信息不足，需核对"),summary::getText);
            groups.getSelectionModel().select(3);
            assertTrue(table.getItems().isEmpty(),"not an eligibility conflict");
            toggle.fire();
            assertEquals(original,List.copyOf(table.getItems()),"no jobs, scores or ranks rewritten");
            return null;
        });
    }
}
