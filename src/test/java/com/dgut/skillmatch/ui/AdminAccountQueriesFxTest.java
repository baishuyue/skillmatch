package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.database.DatabaseInspector;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real JavaFX controls and account-list/authorization services, synthetic account rows only. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
class AdminAccountQueriesFxTest {
    private final Session admin = new Session(41,"qa-admin",Role.ADMIN,"合成管理员");
    private final SessionManager sessions = new SessionManager();
    private final UserDao users = mock(UserDao.class);
    private final StudentDao students = mock(StudentDao.class);
    private final AppContext ctx = mock(AppContext.class);
    private final Navigator nav = mock(Navigator.class);
    private final User a = row(51,"alpha"), b = row(52,"beta");
    private UserAdminPage page; private Stage stage; private TableView<?> table;

    private static User row(long id,String name) {
        return new User(id,name,Role.STUDENT,name,null,null,UserStatus.ACTIVE);
    }
    private static <T>T fx(Callable<T> call) throws Exception {
        var task=new FutureTask<>(call);
        try { Platform.startup(task); } catch (IllegalStateException started) { Platform.runLater(task); }
        return task.get(15,TimeUnit.SECONDS);
    }
    private static void run(Runnable r) throws Exception {fx(()->{r.run();return null;});}
    private static void await(BooleanSupplier condition) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!fx(condition::getAsBoolean)) {
            if(System.nanoTime()>end) fail("timed out waiting for JavaFX state"); Thread.sleep(10);
        }
    }
    /** Await a specific worker and its queued Task callback, not an arbitrary sleep. */
    private static class Gate {
        private final CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
        private Thread worker;
        void block() throws Exception {worker=Thread.currentThread();entered.countDown();assertTrue(release.await(12,TimeUnit.SECONDS));}
        void ready() throws Exception {assertTrue(entered.await(7,TimeUnit.SECONDS));}
        void finish() throws Exception {release.countDown();worker.join(5000);assertFalse(worker.isAlive());run(()->{});run(()->{});}
    }
    @BeforeEach void setup() throws Exception {
        when(ctx.navigator()).thenReturn(nav);when(nav.isCurrent(any())).thenReturn(true);
        when(users.findById(admin.userId())).thenReturn(Optional.of(new User(41,"qa-admin",Role.ADMIN,"管理员",null,null,UserStatus.ACTIVE)));
        when(ctx.userService()).thenReturn(new UserService(new AccessService(users,students),null,users,null));
        when(ctx.studentDao()).thenReturn(students);
        run(()->{Platform.setImplicitExit(false);sessions.login(admin);page=new UserAdminPage(ctx,sessions);
            page.build();stage=new Stage();stage.setScene(new Scene(page,960,640));stage.show();
            table=(TableView<?>)page.lookup(".table-view");});
    }
    @AfterEach void close() throws Exception {run(()->{for(var w:List.copyOf(Window.getWindows()))if(w.isShowing())w.hide();});}
    private Button button(String name){return page.lookupAll(".button").stream().filter(Button.class::isInstance)
            .map(Button.class::cast).filter(b->name.equals(b.getText())).findFirst().orElseThrow();}
    private void search(String text) throws Exception {run(()->{((TextField)page.lookup(".text-field")).setText(text);button("查询").fire();});}
    private void select() throws Exception {run(()->table.getSelectionModel().select(0));}
    private List<?> rows() throws Exception{return fx(()->List.copyOf(table.getItems()));}
    private void loaded(User who) throws Exception {await(()->table.getItems().equals(List.of(who)));}

    @Test void lateEarlierSearchCannotReplaceLatestResult() throws Exception {
        Gate gate=new Gate();when(users.list(null,null,"alpha")).thenAnswer(i->{gate.block();return List.of(a);});
        when(users.list(null,null,"beta")).thenReturn(List.of(b));
        search("alpha");gate.ready();try {search("beta");loaded(b);} finally {gate.finish();}
        assertEquals(List.of(b), rows());
    }
    @Test void startingNewQueryImmediatelyClearsTheOldSelectionAndActions() throws Exception {
        when(users.list(null,null,"alpha")).thenReturn(List.of(a));Gate gate=new Gate();
        when(users.list(null,null,"beta")).thenAnswer(i->{gate.block();return List.of(b);});
        search("alpha");loaded(a);select();search("beta");gate.ready();
        try {run(()->{assertTrue(table.getItems().isEmpty());assertNull(table.getSelectionModel().getSelectedItem());
            assertTrue(button("禁用账号").isDisabled());assertTrue(button("进入学生画像").isDisabled());});}
        finally {gate.finish();}
        loaded(b);verify(users,never()).updateStatus(any(),anyLong(),any());
    }
    @Test void oldStudentLookupCannotNavigateAfterNewQuery() throws Exception {
        when(users.list(null,null,"alpha")).thenReturn(List.of(a));when(users.list(null,null,"beta")).thenReturn(List.of(b));
        Gate gate=new Gate();when(students.findByUserId(a.id())).thenAnswer(i->{gate.block();
            return Optional.of(new Student(900,a.id(),"QA-51","合成学生",null,null,null,null,null,false));});
        search("alpha");loaded(a);select();run(()->button("进入学生画像").fire());gate.ready();
        try {search("beta");loaded(b);} finally {gate.finish();}
        verify(nav,never()).openStudent(anyLong(),anyString(),anyString());
    }
    @Test void leavingAndLoggingOutDiscardsPendingReadAndRows() throws Exception {
        Gate gate=new Gate();when(users.list(null,null,"alpha")).thenAnswer(i->{gate.block();return List.of(a);});
        search("alpha");gate.ready();
        try {run(()->{page.onLeave();sessions.logout();});} finally {gate.finish();}
        assertTrue(rows().isEmpty());
    }
    @Test void currentStudentStillOpensNormallyAndSelfCannotBeDisabled() throws Exception {
        when(users.list(null,null,"alpha")).thenReturn(List.of(a));var opening=new CountDownLatch(1);
        when(students.findByUserId(a.id())).thenReturn(Optional.of(new Student(900,a.id(),"QA-51","合成学生",null,null,null,null,null,false)));
        doAnswer(i->{opening.countDown();return null;}).when(nav).openStudent(900,"QA-51","合成学生");
        search("alpha");loaded(a);select();run(()->button("进入学生画像").fire());assertTrue(opening.await(5,TimeUnit.SECONDS));
        var self=users.findById(admin.userId()).orElseThrow();
        when(users.list(null,null,"self")).thenReturn(List.of(self));search("self");loaded(self);select();
        assertTrue(fx(()->button("禁用账号").isDisabled()));
    }
    @Test void databaseMonitorAlreadyDiscardsRefreshWhenAdminEntersStudentWorkspace() throws Exception {
        var service=mock(DatabaseMonitorService.class);
        var shot=new DatabaseInspector.Snapshot("8.4.0",DatabaseInspector.Mode.MANAGED,false,
                LocalDateTime.of(2026,5,1,9,0),List.of("users"),List.of(),true,Optional.empty());
        Gate gate=new Gate();
        when(service.inspect(admin,null)).thenReturn(shot).thenAnswer(i->{gate.block();return shot;});
        var monitor=fx(()->{var w=new DatabaseMonitorWindow(stage,sessions,service);sessions.onContextChange(w::close);w.open();return w;});
        await(()->Window.getWindows().stream().anyMatch(w->w!=stage&&w.isShowing()&&w.getScene().lookup("#dbSnapshot")!=null));
        run(monitor::open);gate.ready();
        try {run(()->sessions.openStudent(11,"QA-11","合成学生"));} finally {gate.finish();}
        run(()->{assertFalse(monitor.busyProperty().get());assertTrue(Window.getWindows().stream().noneMatch(w->w!=stage&&w.isShowing()));});
        verify(service,times(2)).inspect(admin,null);
    }
}
