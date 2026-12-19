package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.service.CompetitivenessService.CompetitivenessResult;
import com.dgut.skillmatch.service.CompetitivenessService.PeerFilter;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.stream.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PeerEvidenceBoundaryTest {
    final StudentDao students = mock(StudentDao.class);
    final StudentSkillDao skills = mock(StudentSkillDao.class);
    final JobSkillDao requirements = mock(JobSkillDao.class);
    final MajorDao majors = mock(MajorDao.class);
    final JobCategoryDao categories = mock(JobCategoryDao.class);
    final JobDao jobs = mock(JobDao.class);
    final AccessService access = mock(AccessService.class);
    final CompetitivenessService svc = new CompetitivenessService(access, null, students, majors, skills,
            mock(ProjectDao.class), mock(ExperienceDao.class), mock(CertificateDao.class),
            mock(CareerPreferenceDao.class), jobs, requirements, mock(JobMajorDao.class), categories, null);
    final Session actor = new Session(15, "qa", Role.STUDENT, "测试");
    static final PeerFilter EMPTY = new PeerFilter(1L, null, "2023级");
    static final PeerFilter EIGHT = new PeerFilter(6L, null, null);
    static Student person(long id, Long major) {
        return new Student(id, id + 10, "synthetic", "测试", major, "2023级", EducationLevel.BACHELOR, null, "", false);
    }
    static JobSkill required(long id, String name) { return new JobSkill(7,id,name,RequirementType.REQUIRED,3,BigDecimal.ONE); }
    @BeforeEach void setup() {
        when(students.findById(5L)).thenReturn(Optional.of(person(5,null)));
        when(majors.list()).thenReturn(IntStream.rangeClosed(1,12).mapToObj(i -> new Major(i,"方向"+i,"合成")).toList());
        when(categories.list()).thenReturn(List.of(new JobCategory(1,"测试","")));
        when(jobs.findById(7L)).thenReturn(Optional.of(new Job(7,"测试岗位",1,"测试单位","",null,null,
                EducationRequirement.ANY,null,null,"","",EmploymentType.INTERNSHIP,WorkMode.ONSITE,JobStatus.PUBLISHED,"SEED",null)));
    }
    CompetitivenessResult analyze(PeerFilter f) {return svc.analyze(actor,5,7,f);}

    @Test void zeroPeersIsNotSixDimensionsAtOrAboveTheMedian() {
        var r=analyze(EMPTY);
        assertEquals(1,r.percentile().sampleSize()); assertTrue(r.percentile().insufficient());
        assertFalse(r.suggestions().toString().contains("达到或超过"), r.suggestions().toString());
        assertNull(r.percentile().value()); assertTrue(r.advantages().isEmpty() && r.gaps().isEmpty());
        assertTrue(r.suggestions().toString().contains("未列明必需技能")); assertEquals(6,r.dimensionValues().size());
    }

    @Test void eightPeersCannotProduceRelativeAdviceButCanExplainRequiredSkills() {
        when(requirements.listByJob(7L)).thenReturn(List.of(required(1,"质检"),required(2,"测量"),
            new JobSkill(7,3,"绘图",RequirementType.PREFERRED,3,BigDecimal.ONE)));
        when(skills.listByStudent(5L)).thenReturn(List.of(new StudentSkill(5,1,1,"")));
        var r=analyze(EIGHT); assertEquals(9,r.percentile().sampleSize()); assertTrue(r.percentile().insufficient());
        assertTrue(r.gaps().isEmpty(), r.gaps().toString()); assertTrue(r.advantages().isEmpty());
        assertNull(r.percentile().value()); String advice = String.join(" ",r.suggestions());
        assertTrue(advice.contains("质检") && advice.contains("1 级") && advice.contains("3 级"), advice);
        assertTrue(advice.contains("测量") && advice.contains("尚未自评"), advice);
        assertFalse(advice.contains("绘图") || advice.contains("同伴中位数"), advice);
        assertEquals(analyze(null).score(), r.score()); assertEquals(analyze(null).dimensionValues(),r.dimensionValues());
    }

    @Test void exactlyNineOtherPeopleEnablesTheExistingSimulatedComparison() {
        when(students.listAll()).thenReturn(List.of(new StudentDao.StudentListItem(50,"202442330101","合成","方向6","2023级",2028,false)));
        when(students.findById(50L)).thenReturn(Optional.of(person(50,6L)));
        var r=analyze(EIGHT);
        assertEquals(1,r.demoPeerCount()); assertEquals(8,r.syntheticPeerCount()); assertEquals(10,r.percentile().sampleSize());
        assertFalse(r.percentile().insufficient()); assertNotNull(r.percentile().value()); assertFalse(r.gaps().isEmpty());
    }

    @Test void roleSpecificEvidenceRemainsActionableWhenAllListedRequirementsAreMet(){
        when(requirements.listByJob(7L)).thenReturn(List.of(required(1,"质检")));
        when(skills.listByStudent(5L)).thenReturn(List.of(new StudentSkill(5,1,4,"")));
        String advice=analyze(EMPTY).suggestions().toString();
        assertTrue(advice.contains("必需技能") && advice.contains("自评") && !advice.contains("中位数"),advice);
    }

    static <T>T fx(Callable<T> action)throws Exception {
        var f=new FutureTask<>(action);
        try { Platform.startup(f); } catch (IllegalStateException running) { Platform.runLater(f); }
        return f.get(50,TimeUnit.SECONDS);
    }
    static void await(BooleanSupplier condition)throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!fx(condition::getAsBoolean)){ if(System.nanoTime()>until) fail("未观察到预期界面"); Thread.sleep(20); }
    }
    static String labels(CompetitivenessPage page) {
        return page.lookupAll(".label").stream().filter(Label.class::isInstance).map(Label.class::cast)
                .map(Label::getText).collect(Collectors.joining(" / "));
    }
    @Test @EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
    @SuppressWarnings("unchecked")
    void studentUsesRealAnalyzeButtonWithAnEmptyFilteredCohort() throws Exception {
        var ctx=mock(AppContext.class);var nav=mock(Navigator.class);var js=mock(JobService.class);
        when(ctx.navigator()).thenReturn(nav); when(nav.workingStudentId()).thenReturn(5L);
        when(ctx.jobService()).thenReturn(js);when(ctx.competitivenessService()).thenReturn(svc);
        when(ctx.majorDao()).thenReturn(majors);when(ctx.jobCategoryDao()).thenReturn(categories);
        var job=new JobSummary(7,"测试岗位","测试","测试单位","",null,null,EmploymentType.INTERNSHIP,
                WorkMode.ONSITE,JobStatus.PUBLISHED,null);
        when(js.searchPublishedJobs(eq(actor),any())).thenReturn(new JobService.JobPage(List.of(job),1,1,100));
        Stage stage=fx(()->{Platform.setImplicitExit(false);var sessions=new SessionManager();sessions.login(actor);
            var page=new CompetitivenessPage(ctx,sessions);page.build();var s=new Stage();s.setScene(new Scene(page,1000,720));
            s.show();page.refresh();return s;});
        try {
            var page=fx(()->(CompetitivenessPage)stage.getScene().getRoot());
            await(()->labels(page).contains("还没有分析结果"));
            fx(()->{for(var n:page.lookupAll(".combo-box")) if(n instanceof ComboBox<?> box && box.getItems().size()>1){
                    if(box.getItems().get(1) instanceof Major)box.getSelectionModel().select(1);
                    if(box.getItems().contains("2023级")) ((ComboBox<String>)box).getSelectionModel().select("2023级");
                }
                ((Button)page.lookupAll(".button").stream().filter(n->n instanceof Button b && "开始分析".equals(b.getText())).findFirst().orElseThrow()).fire();
                return null;});
            await(()->labels(page).contains("目标岗位:测试岗位"));
            String text=fx(()->labels(page));
            assertFalse(text.contains("各维度均不落后") || text.contains("达到或超过模拟同伴") || text.contains("暂无领先模拟同伴"),text);
            assertTrue(text.contains("本人 1") && text.contains("不作同伴比较") && text.contains("未列明必需技能"),text);
            verify(access).checkStudentAccess(actor,5,AccessLevel.READ);
        } finally {fx(()->{stage.close();return null;});}
    }
}
