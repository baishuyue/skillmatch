package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.repository.JobComparisonDao.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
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
    private final AtomicBoolean withdrawn = new AtomicBoolean();
    private Stage stage; private Parent root; private Navigator nav;
    private static Listing listing(long id,String title,String company) {
        return new Listing(id,title,company,"广州",null,null,EmploymentType.BOTH,WorkMode.ONSITE,
                EducationRequirement.ANY,null,null);
    }
    private static JobSummary row(Listing j) {
        return new JobSummary(j.id(),j.title(),"技术",j.company(),j.city(),null,null,
                j.employment(),j.mode(),JobStatus.PUBLISHED,null);
    }
    private static JobService.JobDetail detail(Listing j) {
        return new JobService.JobDetail(new Job(j.id(),j.title(),1,j.company(),j.city(),null,null,
                j.education(),null,null,"描述","职责",j.employment(),j.mode(),JobStatus.PUBLISHED,
                "QA",null),"技术",List.of(),List.of());
    }
    private Optional<Snapshot> read(long uid,List<Long> ids) {
        if(uid!=alice.userId() && uid!=bob.userId()) return Optional.empty();
        boolean profiled=uid==alice.userId(); Map<Long,Listing> jobs=new HashMap<>();
        Map<Long,List<Requirement>> skills=new HashMap<>();
        if(ids.contains(a.id())) {
            jobs.put(a.id(),a);
            skills.put(a.id(),List.of(new Requirement(1,"Redis",RequirementType.REQUIRED,3,profiled?1:null)));
        }
        if(ids.contains(b.id()) && !withdrawn.get()) {
            jobs.put(b.id(),b);
            skills.put(b.id(),List.of(new Requirement(2,"SQL",RequirementType.REQUIRED,4,null)));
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
    private List<String> entryLabels(int index) {
        var group=(VBox)Objects.requireNonNull(root.lookup("#compare-individual-next"));
        assertEquals(3,group.getChildren().size(),"heading and exactly two individual roles");
        var entry=(VBox)group.getChildren().get(index+1);
        return entry.getChildren().stream().map(Label.class::cast).map(Label::getText).toList();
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
        when(jobs.getJobDetail(any(),eq(a.id()))).thenReturn(detail(a));
        when(jobs.getJobDetail(any(),eq(b.id()))).thenReturn(detail(b));
        when(interests.getInterestState(any(),anyLong())).thenReturn(new JobInterestService.InterestState(false,false));
        // The real service enforces roles and computes unknown/gap/qualification from one DAO snapshot.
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
                assertEquals("岗位库",nav.backTitle()); button("backButton").fire();
            });
            await("back restores listing and selection",()->table()!=null && table().getSelectionModel().getSelectedItem() instanceof JobSummary j && j.id()==b.id());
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
            run(()->{assertTrue(text("暂无学生档案")); assertNull(root.lookup("#compare-individual-next"));
                assertFalse(text("Redis是该岗位必需项"));});
            // Explicit synthetic boundary: all job/interest/dictionary access is read-only. No JDBC claim.
            verify(jobs,atLeastOnce()).searchPublishedJobs(any(),any());
            verify(jobs,atLeast(0)).getJobDetail(any(),anyLong());
            verify(interests,atLeast(0)).getInterestState(any(),anyLong());
            verify(dict,atLeastOnce()).listJobCategories();
            verifyNoMoreInteractions(jobs,interests,dict);
            verify(ctx,never()).applicationTracker();
            verify(ctx,never()).recommendationService();
            verify(ctx,never()).learningPathService();
            verify(ctx,never()).studentService();
        } finally { if(stage!=null) run(()->stage.close()); }
    }
}
