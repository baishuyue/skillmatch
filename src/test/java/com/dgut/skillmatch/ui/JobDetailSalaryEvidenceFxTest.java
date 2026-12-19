package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import static com.dgut.skillmatch.ui.PeerEvidenceBoundaryTest.await;
import static com.dgut.skillmatch.ui.PeerEvidenceBoundaryTest.fx;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Open a real job detail and competition tab; only repositories and unrelated services are fixtures. */
@EnabledIfEnvironmentVariable(named = "SKILLMATCH_FX_TEST", matches = "1")
class JobDetailSalaryEvidenceFxTest {
    @ParameterizedTest
    @CsvSource({
        "8000,,sample,下限 8000 元/月,上限未列明,不作同类比较",
        ",8000,sample,上限 8000 元/月,下限未列明,不作同类比较",
        ",,sample,未列明月薪,不作同类比较,''",
        "8000,12000,sample,区间中点 10000 元/月,高于,9000 元/月",
        "4000,6000,sample,区间中点 5000 元/月,低于,9000 元/月",
        "9000,9000,sample,标明月薪 9000 元/月,等于,9000 元/月",
        "8000,12000,empty,区间中点 10000 元/月,没有完整区间样本,不作同类比较",
        "8000,12000,zero,区间中点 10000 元/月,样本中位数为 0,不作同类比较"
    })
    void compareOnlyWhatThePostingStates(Integer low, Integer high, String pool,
                                          String first, String second, String third) throws Exception {
        Job job = job(low,high);
        var rows = switch (pool) {
            case "sample" -> List.of(row(3,4000,6000),row(4,10000,16000),row(5,null,40000));
            case "zero" -> List.of(row(6,0,0));
            default -> List.of(row(5,null,40000));
        };
        View view = openDetail(job,job,rows);
        if (low == null && high == null) assertEquals("未列明",view.header());
        if (low != null && low.equals(high)) assertEquals(low + " 元/月",view.header());
        String text = view.comparison();
        assertAll(() -> assertTrue(text.contains(first),text), () -> assertTrue(text.contains(second),text),
                () -> assertTrue(text.contains(third),text), () -> assertFalse(text.contains("面议"),text));
        if (pool.equals("sample") && low != null && high != null) {
            assertTrue(text.contains("2 条") && text.contains("区间中点的中位数"),text);
        }
    }

    @Test void anEditBetweenReadsDoesNotRenderTwoDifferentSalariesOrAnIndex() throws Exception {
        var view = openDetail(job(6900,6900),job(11900,11900),List.of(row(3,4000,6000)));
        assertAll(() -> assertEquals("6900 元/月", view.header()),
                () -> assertTrue(view.comparison().contains("重新打开") && !view.comparison().contains("11900"),view.comparison()),
                () -> assertEquals("待刷新",view.index()),
                () -> assertFalse(view.matched().isBlank() || view.matched().equals("—")));
    }

    @Test void reversedPrimaryIntervalIsNotSalaryEvidence() throws Exception {
        var invalid = job(18000,8000);
        var view = openDetail(invalid,invalid,List.of(row(3,4000,6000)));
        assertAll(() -> assertEquals("待核对",view.header()),
                () -> assertTrue(view.comparison().contains("记录异常") && view.comparison().contains("不作同类比较"), view.comparison()),
                () -> assertFalse(view.comparison().contains("13000"), view.comparison()));
    }

    @Test void reversedCategoryIntervalIsExcludedFromSample() throws Exception {
        var job = job(9500,11500);
        var view = openDetail(job,job,List.of(row(7,7000,9000),row(8,20000,10000)));
        assertTrue(view.comparison().contains("高于") && view.comparison().contains("1 条")
                && view.comparison().contains("（8000 元/月）"),view.comparison());
    }

    private record View(String header, String comparison, String index, String matched) { }

    private View openDetail(Job job, Job analysisJob, List<JobSummary> rows) throws Exception {
        Session student = new Session(71, "fixture", Role.STUDENT, "合成学生");
        var ctx = mock(AppContext.class);
        var nav = mock(Navigator.class);
        var jobDetails = mock(JobService.class);
        var dao = mock(JobDao.class);
        var majors = mock(MajorDao.class);
        var categories = mock(JobCategoryDao.class);
        var skills = mock(JobSkillDao.class);
        var required = new JobSkill(10,1,"合成技能",RequirementType.REQUIRED,3,BigDecimal.ONE);
        when(skills.listByJob(10L)).thenReturn(List.of(required));
        var analysis = new JobCompetitionService(mock(AccessService.class),dao,
                skills,mock(StudentDao.class),majors,mock(StudentSkillDao.class),categories);
        when(majors.list()).thenReturn(List.of(new Major(2,"专业","组")));
        when(categories.list()).thenReturn(List.of(new JobCategory(3,"分类","")));
        when(dao.findById(10L)).thenReturn(Optional.of(analysisJob));
        var query = new JobDao.JobSearch(null,3L,null,null,null,"published_at","DESC",1,200);
        when(dao.searchPublished(query)).thenReturn(rows);
        when(ctx.navigator()).thenReturn(nav);
        when(nav.isCurrent(any())).thenReturn(true);
        when(ctx.jobService()).thenReturn(jobDetails);
        when(ctx.interestService()).thenReturn(mock(JobInterestService.class));
        when(ctx.jobCompetitionService()).thenReturn(analysis);
        when(jobDetails.getJobDetail(student,10)).thenReturn(
                new JobService.JobDetail(job,"测试分类",List.of(required),List.of()));
        Stage stage = fx(() -> {
            Platform.setImplicitExit(false);
            var sessions = new SessionManager(); sessions.login(student);
            var page = new JobDetailPage(ctx,sessions,10); page.build();
            var s = new Stage(); s.setScene(new Scene(page,960,740)); s.show();
            page.refresh(); return s;
        });
        try {
            JobDetailPage page = fx(() -> (JobDetailPage) stage.getScene().getRoot());
            await(() -> page.lookupAll(".label").stream().anyMatch(n -> n instanceof Label l
                    && "合成设备岗位".equals(l.getText())));
            var view = fx(() -> {
                String header = ((Label)page.lookup(".fare-value")).getText();
                page.lookupAll(".button").stream().filter(n -> n instanceof Button b
                        && "竞争分析".equals(b.getText())).map(Button.class::cast)
                        .findFirst().orElseThrow().fire();
                String comparison = page.lookupAll(".label").stream().map(Label.class::cast).map(Label::getText)
                        .filter(t -> t != null && t.startsWith("薪资水平")).findFirst().orElseThrow();
                String index = ((Label)page.lookup("#competition-index")).getText();
                String matched = ((com.dgut.skillmatch.ui.component.StatCard)page.lookup("#competition-matched"))
                        .lookupAll(".label").stream().map(Label.class::cast).map(Label::getText)
                        .filter(t -> t.contains(" / ")).findFirst().orElse("");
                return new View(header,comparison,index,matched);
            });
            verify(dao).searchPublished(query); // no new reads or external salary data
            return view;
        } finally { fx(() -> { stage.close(); return null; }); }
    }

    private static Job job(Integer low,Integer high) {
        return new Job(10,"合成设备岗位",3,"合成机构","测试城市",low,high,
                EducationRequirement.ANY,null,null,"职责","说明",EmploymentType.INTERNSHIP,
                WorkMode.ONSITE,JobStatus.PUBLISHED,"SEED",null);
    }

    private static JobSummary row(long id,Integer low,Integer high) {
        return new JobSummary(id,"合成岗位","测试分类","合成机构","测试城市",low,high,
                EmploymentType.INTERNSHIP,WorkMode.ONSITE,JobStatus.PUBLISHED,null);
    }
}
