package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.service.*;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import java.util.concurrent.*;


import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Student diagnosis entry, actual parsing/redaction/score/advice; synthetic records only. */
class ResumeEvidenceGuidanceTest {
    private static final String CONTEXT = "自我评价\n" + "我习惯在完成工作后整理操作记录，保留遇到的问题、尝试过的方法以及可供同伴复核的记录。".repeat(4);
    private static final String PROJECT = "复核装配工序并交接检验记录";

    private ResumeAnalysisService fixture(String desiredSkill) {
        StudentDao students = mock(StudentDao.class);
        Student student = new Student(12, 13, "SYNTHETIC", "合成人员", null, null, EducationLevel.BACHELOR, 2027, "", false);
        when(students.findById(12)).thenReturn(Optional.of(student));
        when(students.findByUserId(13)).thenReturn(Optional.of(student));
        UserDao users = mock(UserDao.class);
        when(users.findById(13)).thenReturn(Optional.of(new User(13, "synthetic", Role.STUDENT, "合成人员", null, null, UserStatus.ACTIVE)));
        JobDao jobs = mock(JobDao.class);
        Job job = new Job(31, "工艺实习", 1, "测试单位", "深圳", null, null, EducationRequirement.ANY, null, null,
                "", "", EmploymentType.INTERNSHIP, WorkMode.ONSITE, JobStatus.PUBLISHED, "FIXTURE", null);
        when(jobs.findById(31)).thenReturn(Optional.of(job));
        JobSkillDao reqs = mock(JobSkillDao.class);
        when(reqs.listByJob(31)).thenReturn(List.of(new JobSkill(31, 79, desiredSkill, RequirementType.REQUIRED, 3, BigDecimal.ONE)));
        TransactionManager tx = mock(TransactionManager.class);
        when(tx.<Long>inTransaction(any())).thenReturn(77L);
        return new ResumeAnalysisService(new AccessService(users, students), tx, students, mock(MajorDao.class),
                mock(StudentSkillDao.class), mock(ProjectDao.class), mock(ExperienceDao.class), mock(CertificateDao.class),
                mock(CareerPreferenceDao.class), jobs, reqs, mock(JobMajorDao.class), mock(JobCategoryDao.class),
                mock(SkillDao.class), mock(ResumeAnalysisDao.class), mock(AuditLogDao.class));
    }

    private static final Session SELF = new Session(13, "synthetic", Role.STUDENT, "合成人员");
    private ResumeAnalysisService.AnalysisOutcome diagnose(String resume, String desiredSkill) {
        return fixture(desiredSkill).analyze(SELF, 12, 31, resume);
    }

    @Test void quotationSurvivesButJobOnlySkillAndMeasurementsCannotBecomeCandidateExperience() {
        String resume = "项目经历\n" + PROJECT + "。\n" + CONTEXT;
        var first = diagnose(resume, "PLC");
        var second = diagnose(resume, "Kubernetes");
        assertEquals(PROJECT, first.rewriteOriginal());
        assertEquals(first.rewriteExample(), second.rewriteExample(), "changing only the job must not invent another project history");
        assertEquals(List.of("PLC"), first.missingKeywords(), "a missing job keyword remains visible as a comparison, not a claim");
        assertFalse(first.rewriteExample().matches("(?s).*(800ms|220ms|RESTful|独立设计|PLC).*"));
        assertTrue(first.rewriteExample().contains("记录"));
        assertFalse(String.join(" ", first.suggestions()).contains("提升机器筛选通过率"));
    }

    @Test void noProjectIsNotReplacedByInventedQuotation() {
        var result = diagnose(CONTEXT, "PLC");
        assertEquals("", result.rewriteOriginal());
        assertFalse(result.rewriteExample().contains("800ms"));
    }

    @Test void measuredProjectIsNotReplacedByUnrelatedBackendProject() {
        var result = diagnose("项目经历\n复核了 14 项工序的检验记录。\n" + CONTEXT, "Kubernetes");
        assertEquals("", result.rewriteOriginal());
        assertFalse(result.rewriteExample().contains("RESTful"));
    }

    @Test void excerptUsesOnlyRedactedSourceAndDoesNotBorrowOtherProjectsMetric() {
        var result = diagnose("项目经历\n" + PROJECT + "，发送给合成人员。\n另一个项目检验了 85 项。\n" + CONTEXT, "PLC");
        assertEquals(PROJECT + "，发送给[NAME]", result.rewriteOriginal());
        assertFalse(result.rewriteExample().contains("85"));
        assertFalse(result.rewriteExample().contains("合成人员"));
    }

    @Test void emptyLinesBulletsOrPrivateIdentifiersDoNotDisplaceTheActualProjectExcerpt() {
        for (String noise : List.of("\u00a0\u202f", "•", "person@example.org", "• 合成人员", "合成人员 13800000000")) {
            var result = diagnose("项目经历\n" + noise + "\n" + PROJECT + "。\n" + CONTEXT, "PLC");
            assertEquals(PROJECT, result.rewriteOriginal(), noise);
            var missing = diagnose("项目经历\n" + noise + "\n" + CONTEXT, "PLC");
            assertEquals("", missing.rewriteOriginal(), noise);
        }
    }

    @Test void mixedRedactionAndMultilingualEvidenceStaysVerbatim() {
        for (String excerpt : List.of("• [NAME] 完成复核", "नैदानिक रिपोर्ट की समीक्षा", "𠮷作業を確認")) {
            var result = diagnose("项目经历\n" + excerpt.replace("[NAME]", "合成人员") + "。\n" + CONTEXT, "PLC");
            assertEquals(excerpt, result.rewriteOriginal());
        }
    }

    @Test void contactFieldsCannotBecomeAnExcerptEvenWhenLabeled() {
        for (String field : List.of("邮箱：qa@example.invalid", "E-mail: qa@example.invalid",
                "姓名：合成人员", "Mobile: 13800000000", "联系方式：qa@example.invalid", "2、联系电话：13800000000",
                "邮箱：qa@example.invalid，电话：13800000000")) {
            assertEquals(PROJECT, diagnose("项目经历\n" + field + "\n" + PROJECT + "。\n" + CONTEXT, "PLC").rewriteOriginal(), field);
            assertEquals("", diagnose("项目经历\n" + field + "\n" + CONTEXT, "PLC").rewriteOriginal(), field);
        }
    }

    @Test void sameLineEvidenceFollowsContactWithoutRewritingGenuineContactRelatedWork() {
        assertEquals(PROJECT, diagnose("项目经历\n邮箱：qa@example.invalid。" + PROJECT + "。\n" + CONTEXT, "PLC").rewriteOriginal());
        assertEquals(PROJECT, diagnose("项目经历\nqa@example.invalid。" + PROJECT + "。\n" + CONTEXT, "PLC").rewriteOriginal());
        String mixed = "邮箱：[EMAIL]是我管理的支持渠道";
        assertEquals(mixed, diagnose("项目经历\n" + mixed.replace("[EMAIL]", "qa@example.invalid") + "。\n" + CONTEXT, "PLC").rewriteOriginal());
        String concrete = "邮箱迁移：完成用户迁移校验";
        assertEquals(concrete, diagnose("项目经历\n" + concrete + "。\n" + CONTEXT, "PLC").rewriteOriginal());
    }

    @Test void listMarkersAreNotQuantifiedEvidenceButRealNumbersStillAre() {
        for (String decorated : List.of("1. " + PROJECT, "１２、" + PROJECT, "(3) " + PROJECT, "（４）" + PROJECT)) {
            assertEquals(decorated, diagnose("项目经历\n" + decorated + "。\n" + CONTEXT, "PLC").rewriteOriginal(), decorated);
        }
        for (String quantified : List.of("1. 核对 14 项工序的检验记录", "1.2 秒内完成记录落盘", "２、核对 １４ 项工序的检验记录")) {
            assertEquals("", diagnose("项目经历\n" + quantified + "。\n" + CONTEXT, "PLC").rewriteOriginal(), quantified);
        }
        assertEquals("", diagnose("项目经历\n1.\n（２）\n" + CONTEXT, "PLC").rewriteOriginal());
    }

    static <T> T fx(Callable<T> task) throws Exception {
        var f = new FutureTask<>(task);
        try { Platform.startup(f); } catch (IllegalStateException started) { Platform.runLater(f); }
        // Includes cold toolkit and first scene/layout in headless CI, not a product latency budget.
        return f.get(60, TimeUnit.SECONDS);
    }

    static void until(Callable<Boolean> ready, ResumeAnalysisPage page, String transition) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        while (!fx(ready)) {
            if (System.nanoTime() > limit) fail("Timed out: " + transition + "; visible synthetic labels: " + fx(()->captions(page)));
            Thread.sleep(20);
        }
    }

    static List<String> captions(ResumeAnalysisPage page) {
        return page.lookupAll(".label").stream().filter(Label.class::isInstance)
                .map(Label.class::cast).map(Label::getText).toList();
    }

    @Test @EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
    void studentCanInspectAuthenticExcerptAndRunAgainWithoutStaleOrFabricatedQuote() throws Exception {
        var svc = fixture("PLC");
        var ctx = mock(AppContext.class);
        var nav = mock(Navigator.class);
        var jobs = mock(JobService.class);
        var job = new JobSummary(31,"工艺实习","制造","测试单位","深圳",null,null,EmploymentType.INTERNSHIP,
                WorkMode.ONSITE,JobStatus.PUBLISHED,null);
        when(ctx.navigator()).thenReturn(nav);
        when(nav.workingStudentId()).thenReturn(12L);
        when(ctx.jobService()).thenReturn(jobs);
        when(ctx.resumeAnalysisService()).thenReturn(svc);
        when(jobs.searchPublishedJobs(eq(SELF),any())).thenReturn(new JobService.JobPage(List.of(job),1,1,100));
        var sessions = new SessionManager();
        record View(Stage stage, ResumeAnalysisPage page, TextArea text, Button run, ComboBox<?> targets) {}
        var view = fx(()->{
            Platform.setImplicitExit(false);
            sessions.login(SELF);
            var page = new ResumeAnalysisPage(ctx,sessions);
            page.build();
            Stage stage = new Stage();
            stage.setScene(new Scene(page,920,720)); stage.show();
            var button = page.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b->"开始诊断".equals(b.getText())).findFirst().orElseThrow();
            var v = new View(stage,page,(TextArea)page.lookup(".text-area"),button,(ComboBox<?>)page.lookup(".combo-box"));
            page.refresh();return v;
        });
        try {
            until(()->view.targets().getValue()!=null, view.page(), "job list loaded");
            fx(()->{view.text().setText("项目经历\n邮箱：qa@example.invalid\n"+PROJECT+"。\n"+CONTEXT);view.run().fire();return null;});
            until(()->captions(view.page()).contains("简历原句："+PROJECT),view.page(),"first result");
            var visible = fx(()->captions(view.page()));
            assertTrue(visible.stream().anyMatch(t->t.startsWith("写作提示：") && t.contains("验收")));
            assertFalse(visible.stream().anyMatch(t->t.contains("800ms") || t.contains("独立设计")));
            assertFalse(visible.stream().anyMatch(t->t.startsWith("简历原句：邮箱")));
            fx(()->{view.text().setText(CONTEXT);view.run().fire();return null;});
            until(()->captions(view.page()).stream().anyMatch(t->t.startsWith("写作提示：未识别到项目段落")),view.page(),"second result");
            assertFalse(fx(()->captions(view.page()).stream().anyMatch(t->t.startsWith("简历原句："))));
        } finally { fx(()->{view.stage().close();return null;}); }
    }
}
