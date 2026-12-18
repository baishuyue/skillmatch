package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.repository.JobComparisonDao.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.function.Executable;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real login form, job list, comparison, navigation and comparison logic. No JDBC or paid services. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
class CommercialComparisonJourneyFxTest {
    private final Session alice = new Session(701,"qa-a",Role.STUDENT,"学生甲");
    private final Session bob = new Session(702,"qa-b",Role.STUDENT,"学生乙");
    private final SessionManager sessions = new SessionManager();
    private final Listing a = listing(111,"后端研发","云帆"), b = listing(222,"数据分析","松石");
    private final AtomicReference<Integer> sqlRating = new AtomicReference<>();
    private final AtomicBoolean sqlActive = new AtomicBoolean(true);
    private final AtomicBoolean mixed = new AtomicBoolean();
    private final AtomicBoolean preferredOnly = new AtomicBoolean();
    private final AtomicBoolean unlisted = new AtomicBoolean();
    private final AtomicBoolean withdrawn = new AtomicBoolean();
    private final AtomicReference<Double> forcedPeerCoverage = new AtomicReference<>();
    private final List<Executable> competitionChecks = new ArrayList<>();
    private Stage stage; private Parent root; private Navigator nav;
    private static Listing listing(long id,String title,String company) {
        return new Listing(id,title,company,"广州",null,null,EmploymentType.BOTH,WorkMode.ONSITE,
                EducationRequirement.ANY,null,null);
    }
    private static JobSummary row(Listing j) {
        return new JobSummary(j.id(),j.title(),"技术",j.company(),j.city(),null,null,
                j.employment(),j.mode(),JobStatus.PUBLISHED,null);
    }
    private JobService.JobDetail detail(Listing j) {
        return new JobService.JobDetail(new Job(j.id(),j.title(),1,j.company(),j.city(),null,null,
                j.education(),null,null,"描述","职责",j.employment(),j.mode(),JobStatus.PUBLISHED,
                "QA",null),"技术",roleSkills(j.id()),List.of());
    }
    private List<JobSkill> roleSkills(long jobId) {
        if(jobId==a.id()) return List.of(new JobSkill(jobId,1,"Redis",RequirementType.REQUIRED,3,BigDecimal.ONE),
                new JobSkill(jobId,4,"Git",RequirementType.PREFERRED,2,BigDecimal.ONE));
        if(jobId!=b.id() || unlisted.get()) return List.of();
        if(mixed.get()) return List.of(
                new JobSkill(jobId,1,"Redis",RequirementType.REQUIRED,3,BigDecimal.ONE),
                new JobSkill(jobId,2,"SQL",RequirementType.REQUIRED,4,BigDecimal.ONE),
                new JobSkill(jobId,3,"Linux",RequirementType.PREFERRED,2,BigDecimal.ONE));
        var type=preferredOnly.get()?RequirementType.PREFERRED:RequirementType.REQUIRED;
        return List.of(new JobSkill(jobId,2,"SQL",type,4,BigDecimal.ONE));
    }
    private Optional<Snapshot> read(long uid,List<Long> ids) {
        if(uid!=alice.userId() && uid!=bob.userId()) return Optional.empty();
        boolean profiled=uid==alice.userId(); Map<Long,Listing> jobs=new HashMap<>();
        Map<Long,List<Requirement>> skills=new HashMap<>();
        if(ids.contains(a.id())) {
            jobs.put(a.id(),a);
            skills.put(a.id(),List.of(new Requirement(1,"Redis",RequirementType.REQUIRED,3,profiled?1:null),
                    new Requirement(4,"Git",RequirementType.PREFERRED,2,null)));
        }
        if(ids.contains(b.id()) && !withdrawn.get()) {
            jobs.put(b.id(),b);
            skills.put(b.id(),roleSkills(b.id()).stream().map(skill->new Requirement(
                    skill.skillId(),skill.skillName(),skill.importance(),skill.minLevel(),
                    !profiled ? null : skill.skillId()==1 ? Integer.valueOf(1) : skill.skillId()==2 ? sqlRating.get() : null)).toList());
        }
        return Optional.of(new Snapshot(new Profile(profiled,profiled?EducationLevel.BACHELOR:null,
                profiled?2028:null,null),jobs,skills,Set.of()));
    }
    private static <T> T fx(Callable<T> job) throws Exception {
        var task=new FutureTask<>(job);
        try { Platform.startup(task); } catch(IllegalStateException running) { Platform.runLater(task); }
        return task.get(20,TimeUnit.SECONDS);
    }
    private void run(Runnable job) throws Exception { fx(()->{job.run();return null;}); }
    private void await(String name,BooleanSupplier ready) throws Exception {
        long end=System.nanoTime()+Duration.ofSeconds(10).toNanos();
        do { if(fx(()->{root.applyCss();root.layout();return ready.getAsBoolean();})) return; Thread.sleep(25); }
        while(System.nanoTime()<end); fail(name);
    }
    private ButtonBase button(String id) { return (ButtonBase)root.lookup("#"+id); }
    private boolean text(String s) {
        return root.lookupAll(".label").stream().map(Label.class::cast).anyMatch(l->l.getText()!=null && l.getText().contains(s));
    }
    private boolean visibleText(String s) {
        return root.lookupAll(".label").stream().map(Label.class::cast)
                .anyMatch(l->l.getText()!=null && l.getText().contains(s) && visible(l));
    }
    private static boolean visible(Node node) {
        for(Node n=node;n!=null;n=n.getParent()) if(!n.isVisible()) return false;
        return true;
    }
    private void openDetail(Listing listing) throws Exception {
        run(()->button("compare-detail-"+listing.id()).fire());
        await("selected comparison role opens its loaded job detail",
                ()->visibleText(listing.company()+" · "+listing.city()) && button("application-start")!=null);
        run(()->assertEquals("岗位对比",nav.backTitle()));
    }
    private void showCompetition() throws Exception {
        run(()->root.lookupAll(".tab-toggle").stream().map(Button.class::cast)
                .filter(btn->"竞争分析".equals(btn.getText())).findFirst().orElseThrow().fire());
        await("competition analysis tab visible",()->visibleText("竞争分析(模拟)"));
    }
    private String cardValue(String id) {
        return ((Label) root.lookup("#competition-"+id+" .stat-value")).getText();
    }
    private void checkNoRequiredMetrics() {
        assertEquals("暂不计分", ((Label)root.lookup("#competition-index")).getText());
        for (String card : List.of("matched","coverage","rank")) assertEquals("—", cardValue(card));
        assertFalse(visibleText("指数构成"));
        assertFalse(visibleText("你的覆盖率 "));
        assertTrue(visibleText("不展示个人覆盖率和排名"));
    }
    private void backToComparison() throws Exception {
        run(()->button("backButton").fire());
        await("detail back opens comparison",()->root.lookup("#compare-matrix")!=null);
    }
    private List<String> entryLabels(int index) {
        var group=(VBox)Objects.requireNonNull(root.lookup("#compare-individual-next"));
        assertEquals(3,group.getChildren().size(),"heading and exactly two individual roles");
        var entry=(VBox)group.getChildren().get(index+1);
        return entry.getChildren().stream().filter(Label.class::isInstance).map(Label.class::cast).map(Label::getText).toList();
    }
    private void login(Session s) throws Exception {
        run(()->{
            ((TextField)root.lookup("#usernameField")).setText(s.username());
            ((PasswordField)root.lookup("#passwordField")).setText("test-only");
            button("loginButton").fire();
        });
        await("student landing shell",()->sessions.session()==s && button("route-jobs")!=null);
        run(()->button("route-jobs").fire());
        await("two published listings",()->table()!=null && table().getItems().size()==2);
    }
    private TableView<?> table() { return (TableView<?>)root.lookup(".table-view"); }
    private void add(int row,int count) throws Exception {
        run(()->{table().getSelectionModel().select(row); button("compare-add").fire();});
        await("selection confirmed",()->sessions.comparison().ids().size()==count);
    }
    private void compare() throws Exception {
        run(()->{assertFalse(button("compare-open").isDisabled()); button("compare-open").fire();});
        await("fresh comparison",()->root.lookup("#compare-matrix")!=null);
    }
    /** Two controlled peer populations; each screen still uses the real service and scoring formula. */
    private void comparePeerExtremes(Listing role, String evidence, boolean allRequiredRated) throws Exception {
        try {
            for (boolean high : List.of(false, true)) {
                forcedPeerCoverage.set(high ? 1.0 : 0.0);
                openDetail(role); showCompetition();
                var labels=fx(()->root.lookupAll(".label").stream().map(Label.class::cast)
                        .filter(CommercialComparisonJourneyFxTest::visible).map(Label::getText)
                        .filter(Objects::nonNull).toList());
                var rank=fx(()->cardValue("rank"));
                var index=fx(()->((Label)root.lookup("#competition-index")).getText());
                var expectedRank=allRequiredRated ? (high ? "121 / 121" : "1 / 121") : "—";
                String id=sessions.session().username()+" "+role.title()+" "+(high?"high":"low");
                competitionChecks.add(()->assertAll(id,
                    ()->assertEquals(high ? "81.7" : "21.7",index,"raw simulation index unchanged"),
                    ()->assertTrue(labels.contains(high ? "高竞争" : "低竞争")),
                    ()->assertEquals(expectedRank,rank),
                    ()->assertTrue(labels.stream().anyMatch(x->x.contains(evidence))),
                    ()->assertFalse(labels.stream().anyMatch(x->x.contains("尽早投递") || x.contains("把握窗口期")
                            || x.contains("按既定节奏")),"simulation is not evidence of a real hiring window"),
                    ()->assertTrue(labels.contains("模拟样本内排名")),
                    ()->assertTrue(labels.stream().anyMatch(x->x.contains("不代表招聘方排名")))));
                backToComparison();
            }
        } finally { forcedPeerCoverage.set(null); }
    }
    private DialogPane selfCheckDialog() {
        return javafx.stage.Window.getWindows().stream().filter(w -> w!=stage && w.isShowing())
                .map(w -> (DialogPane)w.getScene().getRoot().lookup(".dialog-pane"))
                .filter(Objects::nonNull).filter(d -> d.lookup("#skillSelfSave")!=null).findFirst().orElse(null);
    }

    private DialogPane practiceDialog() {
        return javafx.stage.Window.getWindows().stream().filter(w -> w != stage && w.isShowing())
                .map(w -> w.getScene().getRoot().lookup(".dialog-pane")).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).filter(d -> d.lookup("#practice-action") != null).findFirst().orElse(null);
    }

    private void checkPracticeJournal(ApplicationTrackerService journal) throws Exception {
        var prior = new ApplicationEvent(53, a.id(), a.title(), a.company(), a.city(), JobStatus.PUBLISHED,
                ApplicationStage.INTERVIEW, null, "旧记录", java.time.LocalDateTime.of(2026,1,2,10,0));
        var readStarted = new CountDownLatch(1); var readRelease = new CountDownLatch(1);
        var firstRead = new AtomicBoolean(true);
        when(journal.board(alice)).thenAnswer(i -> {
            if (firstRead.getAndSet(false)) {
                readStarted.countDown();
                if (!readRelease.await(15,TimeUnit.SECONDS)) throw new AssertionError("held journal read");
            }
            return List.of(prior);
        });
        run(() -> {
            assertNull(button("compare-practice-journal-222"), "unknown SQL is not a confirmed gap");
            assertTrue(button("compare-practice-journal-111").getAccessibleText().contains(a.title()));
        });
        // A previously valid click must re-authorize before accessing the journal.
        mixed.set(true);
        run(() -> button("compare-practice-journal-111").fire());
        await("changed gap denied before reading the journal", () -> visibleText("未创建记录"));
        verifyNoInteractions(journal);
        mixed.set(false);
        backToComparison();
        run(() -> button("compare-practice-journal-111").fire());
        try {
            assertTrue(readStarted.await(8,TimeUnit.SECONDS));
            backToComparison();
        } finally {readRelease.countDown();}
        run(() -> assertNull(practiceDialog(),"a late board reply cannot open a dialog on another page"));
        run(() -> button("compare-practice-journal-111").fire());
        await("explicit click opens personal practice dialog", () -> practiceDialog()!=null);
        run(() -> {
            var d=practiceDialog();
            assertEquals("岗位对比",nav.backTitle());
            assertTrue(d.lookupAll(".label").stream().map(Label.class::cast).anyMatch(l -> (a.title()+" · "+a.company()).equals(l.getText())));
            var reflect=(CheckBox)d.lookup("#application-reflect");
            assertTrue(reflect.isSelected()); assertTrue(reflect.getText().contains("Redis"));
            assertEquals("",((TextField)d.lookup("#practice-action")).getText());
            assertEquals("",((TextField)d.lookup("#practice-observation")).getText());
            assertEquals(ApplicationStage.INTERVIEW, ((ComboBox<?>)d.lookup("#application-stage")).getValue());
            ((Button)d.lookup("#application-save")).fire();
            assertTrue(((Label)d.lookup("#application-error")).getText().contains("实际做过"));
            ((Button)d.lookupButton(ButtonType.CANCEL)).fire();
        });
        backToComparison();
        verify(journal,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        String note="我做了：检查两次查询\n我观察到：第二次命中缓存";
        when(journal.save(alice,a.id(),53,ApplicationStage.INTERVIEW,null,note)).thenAnswer(i -> {
            assertFalse(Platform.isFxApplicationThread()); entered.countDown();
            if (!release.await(15,TimeUnit.SECONDS)) throw new AssertionError("held journal write");
            return true;
        });
        run(() -> button("compare-practice-journal-111").fire());
        await("practice draft reopened for the same selected role", () -> practiceDialog()!=null);
        run(() -> {
            var d=practiceDialog();
            ((TextField)d.lookup("#practice-action")).setText("检查两次查询");
            ((TextField)d.lookup("#practice-observation")).setText("第二次命中缓存");
            ((Button)d.lookup("#application-save")).fire();
        });
        try {
            assertTrue(entered.await(8,TimeUnit.SECONDS));
            run(() -> {
                assertTrue(practiceDialog().isDisabled()); assertTrue(button("backButton").isDisabled());
                nav.back(); assertNotNull(practiceDialog());
            });
        } finally { release.countDown(); }
        await("journal saves once and releases navigation", () -> practiceDialog()==null && !button("backButton").isDisabled());
        verify(journal).save(alice,a.id(),53,ApplicationStage.INTERVIEW,null,note);
        backToComparison();
        run(() -> assertEquals(List.of(a.id(), b.id()), sessions.comparison().ids()));
    }

    private void checkDirectedSelfAssessment(StudentService profiles) throws Exception {
        compare();
        run(() -> {
            assertNotNull(button("compare-self-check-222"),"missing SQL must link directly to the self-assessment");
            assertNull(button("compare-self-check-111"),"Redis is already rated");
            assertTrue(button("compare-self-check-222").getAccessibleText().contains("数据分析"));
        });
        sqlActive.set(false);
        run(() -> button("compare-self-check-222").fire());
        await("inactive target never replaced with another skill", () -> visibleText("当前不可添加"));
        run(() -> {assertNull(button("comparison-review-start"));assertEquals("岗位对比",nav.backTitle());});
        backToComparison();
        sqlActive.set(true);
        run(() -> button("compare-self-check-222").fire());
        await("target reloaded from active catalog", () -> button("comparison-review-start")!=null
                && visibleText("数据分析（松石） · SQL"));
        var start=fx(() -> button("comparison-review-start"));
        Platform.runLater(start::fire);
        await("owned rating dialog", () -> selfCheckDialog()!=null);
        run(() -> {
            var d=selfCheckDialog();
            assertTrue(d.lookupAll(".label").stream().map(Label.class::cast)
                    .anyMatch(l -> l.getText()!=null && l.getText().contains("数据分析（松石） · SQL")));
            assertNull(d.lookup("#skillSelfChoice"),"no editable dictionary selector for a directed rating");
            assertTrue(d.lookup("#skillSelfSave").isDisabled(),"no default rating");
            ((Button)d.lookupButton(ButtonType.CANCEL)).fire();
        });
        backToComparison();
        run(() -> assertNotNull(button("compare-self-check-222"),"cancel leaves SQL unknown"));
        verify(profiles,never()).upsertSkill(any(),anyLong(),anyLong(),anyInt(),any());
        // Hold the service transaction open, first rejecting it, then accepting an explicit retry.
        // Separate latches make this independent of both machine speed and JavaFX pulse timing.
        for (boolean rejected : List.of(true, false)) {
            var started = new CountDownLatch(1);
            var finish = new CountDownLatch(1);
            doAnswer(call -> {
                assertFalse(Platform.isFxApplicationThread());
                started.countDown();
                if (!finish.await(15, TimeUnit.SECONDS)) throw new AssertionError("test did not release save");
                if (rejected) throw new IllegalStateException("private diagnostic");
                sqlRating.set(call.getArgument(3));
                return null;
            }).when(profiles).upsertSkill(alice,701L,2L,3,"用合成数据验证查询");
            if (rejected) run(() -> button("compare-self-check-222").fire());
            await("directed form available", () -> button("comparison-review-start") != null);
            Platform.runLater(fx(() -> button("comparison-review-start"))::fire);
            await("dialog reopened", () -> selfCheckDialog()!=null);
            run(() -> {
                var d=selfCheckDialog();
                ((ToggleButton)d.lookup("#skillSelfAction-3")).fire();
                ((TextArea)d.lookup("#skillSelfProof")).setText("用合成数据验证查询");
                ((Button)d.lookup("#skillSelfSave")).fire();
            });
            try {
                assertTrue(started.await(8, TimeUnit.SECONDS));
                run(() -> {
                    assertTrue(visibleText("正在保存"));
                    assertTrue(button("backButton").isDisabled());
                    assertTrue(button("route-jobs").isDisabled());
                    assertTrue(button("comparison-review-start").isDisabled());
                    nav.back(); nav.jobs(); // A keyboard shortcut/direct action cannot bypass disabled controls.
                    assertNotNull(root.lookup("#skillSelfList"));
                    assertEquals("岗位对比",nav.backTitle());
                });
            } finally { finish.countDown(); }
            if (rejected) {
                await("same student can retry after failure", () -> visibleText("保存失败")
                        && !button("comparison-review-start").isDisabled() && !button("backButton").isDisabled());
                run(() -> { assertFalse(visibleText("private diagnostic")); assertNull(sqlRating.get()); });
            }
        }
        await("profile refresh after explicit save", () -> visibleText("已有这项自评") && button("comparison-review-start")==null);
        verify(profiles,times(2)).upsertSkill(alice,701L,2L,3,"用合成数据验证查询");
        backToComparison();
        run(() -> {
            assertEquals(List.of(111L,222L),sessions.comparison().ids());
            assertNull(button("compare-self-check-222"));
            assertTrue(entryLabels(1).get(1).contains("SQL是该岗位必需项：你自评"));
        });
        run(() -> button("backButton").fire());
        await("back to original job list", () -> table()!=null && button("compare-open")!=null);
    }

    private void checkPracticeCatalogue(LearningResourceDao catalogue,
            AtomicReference<List<LearningResource>> rows, AtomicBoolean failRead) throws Exception {
        run(()->{
            assertNotNull(button("compare-resources-111"), "rated Redis gap has no direct practice resource");
            assertNull(button("compare-resources-222"), "unknown SQL is not a confirmed shortfall");
        });
        verifyNoInteractions(catalogue);
        rows.set(List.of(new LearningResource(81,1,"合成 Redis 练习资料",ResourceType.DOC,null,Difficulty.BEGINNER,null),
                new LearningResource(82,1,"合成缓存文档",ResourceType.DOC,"https://example.org/cache",null,2),
                new LearningResource(83,1,"仅有标题",null,"file:///private",null,0),
                new LearningResource(84,2,"其他技能资料",null,null,null,null)));
        run(()->button("compare-resources-111").fire());
        await("Redis resources stay in job context", () -> visibleText("合成 Redis 练习资料"));
        run(()->{
            assertTrue(visibleText("后端研发（云帆）"));
            assertTrue(visibleText("用查询日志证明重复请求命中缓存"));
            assertTrue(visibleText("未收录可用网址"));
            assertFalse(visibleText("其他技能资料"));
            var urls = root.lookupAll(".resource-address").stream().map(TextField.class::cast).toList();
            assertEquals(1, urls.size()); assertFalse(urls.getFirst().isEditable());
            assertEquals("https://example.org/cache",urls.getFirst().getText());
            button("compare-resources-111").fire();
            assertFalse(visibleText("合成 Redis 练习资料"));
            assertEquals(List.of(111L,222L),sessions.comparison().ids());
            assertEquals("岗位库",nav.backTitle());
        });
        rows.set(List.of());
        run(()->button("compare-resources-111").fire());
        await("empty resource catalog is explicit",()->visibleText("还没有收录这项技能的资料"));
        run(()->button("compare-resources-111").fire());
        failRead.set(true);
        run(()->button("compare-resources-111").fire());
        await("offline is distinct from empty",()->visibleText("资料暂时没能读到"));
        failRead.set(false);
        run(()->button("compare-resource-retry-111").fire());
        await("retry reads current catalog",()->visibleText("还没有收录这项技能的资料"));
        run(()->button("compare-resources-111").fire());
        verify(catalogue,times(4)).listBySkill(1L);

        // A fresh snapshot now makes Redis a shared exercise, not this job's individual next step.
        var oldToggle = fx(() -> button("compare-resources-111"));
        mixed.set(true);
        run(oldToggle::fire);
        await("outdated individual advice not sent to catalogue", () -> visibleText("优先练习已变化"));
        verifyNoMoreInteractions(catalogue);
        run(() -> button("compare-refresh-gap-111").fire());
        await("shared practice replaces stale action", () -> root.lookup("#compare-practice-1")!=null
                && button("compare-resources-111")==null);
        run(oldToggle::fire);
        verifyNoMoreInteractions(catalogue);
        mixed.set(false);
        run(() -> button("backButton").fire());
        await("safe return to originating selection", () -> table()!=null && button("compare-open")!=null);
        compare();

        // A delayed read cannot resurrect a closed drawer or overwrite a newer result.
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        var oldReadReturned=new CountDownLatch(1);
        doAnswer(i -> {
            entered.countDown();
            if (!release.await(10,TimeUnit.SECONDS)) throw new AssertionError("test release timeout");
            oldReadReturned.countDown();
            return List.of(new LearningResource(91,1,"旧请求资料",null,null,null,null));
        }).doReturn(List.of(new LearningResource(92,1,"新请求资料",null,null,null,null)))
                .when(catalogue).listBySkill(1L);
        try {
            run(() -> button("compare-resources-111").fire());
            assertTrue(entered.await(10,TimeUnit.SECONDS));
            run(() -> {button("compare-resources-111").fire(); button("compare-resources-111").fire();});
            await("latest request visible first", () -> visibleText("新请求资料"));
        } finally {release.countDown();}
        assertTrue(oldReadReturned.await(10,TimeUnit.SECONDS));
        run(() -> {assertFalse(visibleText("旧请求资料")); assertTrue(visibleText("新请求资料"));});
        run(() -> button("compare-resources-111").fire());
        verify(catalogue,times(6)).listBySkill(1L);
        verifyNoMoreInteractions(catalogue);
    }

    private void checkUnprofiledMissingSkillsInDetail() throws Exception {
        unlisted.set(true);
        run(()->button("backButton").fire());
        await("unprofiled student's job listing",()->table()!=null && button("compare-open")!=null);
        compare(); openDetail(b); showCompetition();
        run(()->{
            assertTrue(visibleText("当前岗位记录未列明技能要求"));
            assertFalse(visibleText("暂无必需技能要求"));
            assertFalse(visibleText("可把握窗口期投递"),
                    "missing job requirements cannot support a readiness recommendation");
        });
    }
    @Test void revokedStudentRoleFailsBeforeReadingAnySnapshot() {
        UserDao users=mock(UserDao.class);
        var changed=new User(alice.userId(),alice.username(),Role.ADVISOR,alice.realName(),null,null,UserStatus.ACTIVE);
        when(users.findById(alice.userId())).thenReturn(Optional.of(changed));
        try(var scoped=mockConstruction(JobComparisonDao.class)) {
            var service=new JobComparisonService(new AccessService(users,mock(StudentDao.class)),null);
            assertThrows(com.dgut.skillmatch.exception.AuthorizationException.class,
                    ()->service.compare(alice,List.of(a.id(),b.id())));
            assertThrows(com.dgut.skillmatch.exception.AuthenticationException.class,
                    ()->service.compare(null,List.of(a.id(),b.id())));
            verifyNoInteractions(scoped.constructed().getFirst());
        }
    }
    @Test void formsNavigationAndSnapshotIsolation() throws Exception {
        AppContext ctx=mock(AppContext.class);
        AuthService auth=mock(AuthService.class);
        DictionaryService dict=mock(DictionaryService.class);
        JobService jobs=mock(JobService.class);
        JobInterestService interests=mock(JobInterestService.class);
        UserDao users=mock(UserDao.class);
        when(ctx.authService()).thenReturn(auth); when(ctx.jobService()).thenReturn(jobs);
        when(ctx.dictionaryService()).thenReturn(dict); when(ctx.interestService()).thenReturn(interests);
        when(dict.listJobCategories()).thenReturn(List.of());
        for(Session s:List.of(alice,bob)) {
            when(auth.login(s.username(),"test-only")).thenReturn(s);
            when(users.findById(s.userId())).thenReturn(Optional.of(new User(s.userId(),s.username(),s.role(),
                    s.realName(),null,null,UserStatus.ACTIVE)));
        }
        when(jobs.searchPublishedJobs(any(),any())).thenAnswer(i->{
            var rows=withdrawn.get()?List.of(row(a)):List.of(row(a),row(b));
            return new JobService.JobPage(rows,rows.size(),1,20);
        });
        for(Listing j:List.of(a,b)) {
            when(jobs.getJobDetail(any(),eq(j.id()))).thenAnswer(i->detail(j));
        }
        JobDao jobDao=mock(JobDao.class);
        JobSkillDao skillDao=mock(JobSkillDao.class);
        StudentDao students=mock(StudentDao.class);
        MajorDao majors=mock(MajorDao.class);
        JobCategoryDao categories=mock(JobCategoryDao.class);
        StudentSkillDao studentSkills=mock(StudentSkillDao.class);
        when(jobDao.findById(anyLong())).thenAnswer(i->List.of(a,b).stream()
                .filter(j->j.id()==i.<Long>getArgument(0)).map(j->detail(j).job()).findFirst());
        when(skillDao.listByJob(anyLong())).thenAnswer(i->roleSkills(i.getArgument(0)));
        when(majors.list()).thenReturn(List.of(new Major(1,"技术","技术")));
        when(categories.list()).thenReturn(List.of(new JobCategory(1,"技术",null)));
        when(students.findByUserId(alice.userId())).thenReturn(Optional.of(new Student(701,alice.userId(),
                "test-only",alice.realName(),null,null,EducationLevel.BACHELOR,2028,null,false)));
        when(studentSkills.listByStudent(701)).thenReturn(List.of(new StudentSkill(701,1,1,null)));
        var profiles = mock(StudentService.class);
        when(ctx.studentService()).thenReturn(profiles);
        when(ctx.studentDao()).thenReturn(students);
        when(profiles.listActiveSkills()).thenAnswer(i -> sqlActive.get()
                ? List.of(new Skill(1,"Redis",null,null,SkillStatus.ACTIVE),new Skill(2,"SQL",null,null,SkillStatus.ACTIVE))
                : List.of(new Skill(1,"Redis",null,null,SkillStatus.ACTIVE)));
        when(profiles.getProfileView(alice,701L)).thenAnswer(i -> new StudentService.ProfileView(
                students.findByUserId(alice.userId()).orElseThrow(),null,
                sqlRating.get()==null ? List.of() : List.of(new SkillProficiency(2,"SQL",null,sqlRating.get(),null)),
                List.of(),List.of(),List.of(),Optional.empty(),StudentService.ViewMode.OWN));
        doAnswer(i -> {sqlRating.set(i.getArgument(3));return null;}).when(profiles)
                .upsertSkill(eq(alice),eq(701L),eq(2L),anyInt(),any());
        var competition=spy(new JobCompetitionService(new AccessService(users,students),
                jobDao,skillDao,students,majors,studentSkills,categories));
        doAnswer(invocation->{
            Double coverage=forcedPeerCoverage.get();
            if (coverage==null) return invocation.callRealMethod();
            var peers=java.util.stream.IntStream.range(0,PeerPool.SYNTHETIC_COUNT)
                    .mapToObj(i->new PeerPool.Peer("QA"+i,1L,1L,"测试",coverage,0,0,false,0,0)).toList();
            // Static fixtures are scoped to this analysis call on the JavaFX worker thread.
            try (var fixture=mockStatic(PeerPool.class)) {
                fixture.when(()->PeerPool.syntheticPeers(anyList(),anyList())).thenReturn(peers);
                return invocation.callRealMethod();
            }
        }).when(competition).analyze(any(),anyLong());
        when(ctx.jobCompetitionService()).thenReturn(competition);
        when(interests.getInterestState(any(),anyLong())).thenReturn(new JobInterestService.InterestState(false,false));
        // The real service enforces roles and computes unknown/gap/qualification from one DAO snapshot.
        var catalogue=mock(LearningResourceDao.class);
        var catalogueRows=new AtomicReference<List<LearningResource>>(List.of());
        var failRead=new AtomicBoolean();
        when(catalogue.listBySkill(1L)).thenAnswer(i->{
            if(failRead.get()) throw new IllegalStateException("test only");
            return catalogueRows.get();
        });
        when(ctx.learningResourceDao()).thenReturn(catalogue);
        JobComparisonService service;
        try(var scoped=mockConstruction(JobComparisonDao.class,(dao,args)->
                when(dao.read(anyLong(),anyList())).thenAnswer(i->read(i.getArgument(0),i.getArgument(1))))) {
            service=new JobComparisonService(new AccessService(users,mock(StudentDao.class)),null);
        }
        when(ctx.jobComparisonService()).thenReturn(service);
        try {
            run(()->{
                Platform.setImplicitExit(false);
                stage=new Stage();
                nav=spy(new Navigator(ctx,sessions,stage));
                // The home dashboard is not part of this scenario; keep the real main FXML and sidebar.
                doNothing().when(nav).home();
                when(ctx.navigator()).thenReturn(nav);
                nav.showLogin(); stage.show(); root=stage.getScene().getRoot();
            });
            login(alice); add(0,1); add(1,2); compare();
            run(()->{
                var redis=entryLabels(0); var unknown=entryLabels(1);
                assertEquals(4,redis.size()); assertTrue(redis.get(0).contains("后端研发（云帆）"));
                assertTrue(redis.get(1).contains("Redis是该岗位必需项"));
                assertTrue(redis.get(2).contains("给岗位查询加缓存，并在岗位下架时清掉旧缓存"));
                assertTrue(redis.get(3).startsWith("验收："));
                assertTrue(redis.get(3).contains("用查询日志证明重复请求命中缓存、下架后查不到旧岗位"));
                assertEquals(3,unknown.size(),"unknown self-rating must not acquire a practice proof");
                assertTrue(unknown.get(0).contains("数据分析（松石）"));
                assertTrue(unknown.get(1).contains("SQL是必需项，但你还没有自评"));
                assertTrue(unknown.get(2).contains("再到技能画像填写；未评不代表不会"));
                assertEquals("岗位库",nav.backTitle());
            });
            var journal=mock(ApplicationTrackerService.class);
            when(ctx.applicationTracker()).thenReturn(journal);
            checkPracticeJournal(journal);
            checkPracticeCatalogue(catalogue, catalogueRows, failRead);
            openDetail(b); showCompetition();
            run(()->{
                assertTrue(visibleText("必需技能「SQL」尚未自评"));
                assertTrue(visibleText("未填不代表不会"));
                assertFalse(visibleText("可优先学习「SQL」"));
                assertFalse(visibleText("你的覆盖率 "));
                assertEquals("—",cardValue("rank"));
                assertTrue(visibleText("有 1 项必需技能尚未自评"));
                assertNotEquals("—",cardValue("coverage"),"simulated aggregate is not an individual rank");
                assertFalse(visibleText("未列明必需技能"));
            });
            backToComparison();
            openDetail(a); showCompetition();
            run(()->{
                assertTrue(visibleText("已填自评中，「Redis」低于该岗位要求：当前 1 级，要求 3 级"));
                assertFalse(visibleText("再提升一步"));
                assertTrue(visibleText("你的覆盖率 33%"));
                assertTrue(visibleText("优先技能「Git」尚未自评"));
                var peers=com.dgut.skillmatch.competition.PeerPool.syntheticPeers(
                        List.of(new Major(1,"技术","技术")),List.of(new JobCategory(1,"技术",null)));
                long expectedRank=1+peers.stream().filter(peer->peer.targetJobCoverage()>1./3).count();
                assertEquals(expectedRank+" / 121",cardValue("rank"),"an optional unknown does not suppress a valid rank");
            });
            backToComparison();
            comparePeerExtremes(a,"已填自评中，「Redis」低于该岗位要求",true);
            comparePeerExtremes(b,"必需技能「SQL」尚未自评",false);
            mixed.set(true);
            openDetail(b); showCompetition();
            run(()->{
                assertTrue(visibleText("必需技能「SQL」尚未自评"));
                assertTrue(visibleText("已填自评中，「Redis」低于该岗位要求"));
                assertTrue(visibleText("优先技能「Linux」尚未自评"));
                assertFalse(visibleText("你的覆盖率 "));
                assertEquals("—",cardValue("rank"));
            });
            mixed.set(false);
            backToComparison();
            run(()->button("backButton").fire());
            await("back restores listing and selection",()->table()!=null && table().getSelectionModel().getSelectedItem() instanceof JobSummary j && j.id()==b.id());
            // Fresh snapshot on re-entry: a preferred-only listing can't support a shared must-have conclusion.
            preferredOnly.set(true);
            compare();
            run(() -> {
                assertNotNull(root.lookup("#compare-missing-requirements"));
                assertTrue(text("B  数据分析（松石）：目前仅列优先技能"));
                assertTrue(text("暂时无法确定共同练习"));
                assertFalse(text("不必为了共用一份作品"));
            });
            openDetail(b);
            run(()->{
                assertTrue(visibleText("当前记录仅列优先技能，未列明必需项"));
                assertTrue(visibleText("SQL"),"recorded preferred skill remains visible");
            });
            showCompetition();
            run(()->{
                assertTrue(visibleText("未列明必需技能"));
                assertTrue(visibleText("当前记录仅列优先技能，不能视为必需项"));
                assertTrue(visibleText("优先技能「SQL」尚未自评"),"unrated preference isn't a confirmed shortfall");
                assertFalse(visibleText("可再补「SQL」"));
                checkNoRequiredMetrics();
                assertFalse(visibleText("暂无必需技能要求"));
            });
            backToComparison();
            run(()->button("backButton").fire());
            await("back after checking preferred-only evidence", () -> table()!=null && button("compare-open")!=null);
            preferredOnly.set(false);
            unlisted.set(true);
            compare();
            run(()->assertTrue(visibleText("B  数据分析（松石）：目前没有技能记录")));
            openDetail(b);
            run(()->{
                assertTrue(visibleText("当前岗位记录未列明技能要求"));
                assertFalse(visibleText("暂无技能要求"));
            });
            showCompetition();
            run(()->{
                assertTrue(visibleText("未列明必需技能"));
                assertTrue(visibleText("当前岗位记录未列明技能要求"));
                checkNoRequiredMetrics();
                assertFalse(visibleText("暂无必需技能要求"));
            });
            backToComparison();
            run(()->button("backButton").fire());
            await("back after checking unlisted evidence", () -> table()!=null && button("compare-open")!=null);
            unlisted.set(false);
            checkDirectedSelfAssessment(profiles);
            // Revoked after being selected: revisit through the same visible button, never display stale preparation.
            withdrawn.set(true);
            run(()->button("compare-open").fire());
            await("unavailable role removed",()->text("已移除不再招聘的岗位") && sessions.comparison().ids().equals(List.of(a.id())));
            run(()->{assertNull(root.lookup("#compare-individual-next")); assertNull(root.lookup("#compare-matrix"));
                root.lookupAll(".button").stream().map(Button.class::cast).filter(x->"退出登录".equals(x.getText()))
                        .findFirst().orElseThrow().fire(); });
            await("logout clears account selection",()->sessions.comparison()==null && button("loginButton")!=null);
            withdrawn.set(false); login(bob);
            run(()->{assertTrue(sessions.comparison().ids().isEmpty()); assertTrue(button("compare-open").isDisabled());});
            add(0,1); add(1,2); compare();
            run(()->{assertTrue(text("暂无学生档案")); assertTrue(text("不能判断个人练习需求")); assertNull(root.lookup("#compare-individual-next"));
                assertFalse(text("Redis是该岗位必需项"));});
            comparePeerExtremes(b,"可用项目或练习说明你如何使用「SQL」",false);
            checkUnprofiledMissingSkillsInDetail();
            assertAll("actual detail tab: three evidence states × two simulation populations",competitionChecks);
            // Explicit synthetic boundary: all job/interest/dictionary access is read-only. No JDBC claim.
            verify(jobs,atLeastOnce()).searchPublishedJobs(any(),any());
            verify(jobs,atLeastOnce()).getJobDetail(any(),eq(b.id()));
            verify(jobs,atLeastOnce()).getJobDetail(any(),eq(a.id()));
            verify(interests,atLeastOnce()).getInterestState(any(),eq(b.id()));
            verify(interests,atLeastOnce()).getInterestState(any(),longThat(id->id==a.id() || id==b.id()));
            verify(dict,atLeastOnce()).listJobCategories();
            verifyNoMoreInteractions(jobs,interests,dict);
            verify(journal,never()).board(bob);
            verify(journal,times(1)).save(any(),anyLong(),anyLong(),any(),any(),any());
            verify(journal,never()).remove(any(),anyLong(),anyLong());
            verify(ctx,never()).recommendationService();
            verify(ctx,never()).learningPathService();
            verify(profiles,never()).getProfileView(eq(bob),anyLong());
            verify(profiles,times(2)).upsertSkill(any(),anyLong(),anyLong(),anyInt(),any());
        } finally { if(stage!=null) run(()->stage.close()); }
    }
}
