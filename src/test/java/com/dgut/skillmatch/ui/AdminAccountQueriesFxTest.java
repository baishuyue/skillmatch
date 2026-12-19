package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.database.DatabaseInspector;
import com.dgut.skillmatch.database.TransactionManager;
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
import java.util.concurrent.atomic.AtomicReference;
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

    private final AuditLogDao audit = mock(AuditLogDao.class);
    private final TransactionManager transactions = mock(TransactionManager.class);
    private final User inactive = new User(51,"alpha",Role.STUDENT,"alpha",null,null,UserStatus.DISABLED);

    private void useWrites() {
        when(ctx.userService()).thenReturn(new UserService(new AccessService(users,students),transactions,users,audit));
        doAnswer(i -> ((TransactionManager.TransactionCallback<?>) i.getArgument(0)).doInTransaction(null))
                .when(transactions).inTransaction(any());
        when(users.findById(51)).thenReturn(Optional.of(inactive));
    }
    private String statusReceipt() {
        var label=(Label)page.lookup("#accountStatusReceipt");
        return label==null ? "" : label.getText();
    }
    private DialogPane dialog() {
        return Window.getWindows().stream().filter(w -> w!=stage && w.isShowing())
                .map(w->w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).findFirst().orElse(null);
    }
    private void forced(String caption) {
        Button button=button(caption);
        button.getOnAction().handle(new javafx.event.ActionEvent(button,button));
    }
    private void enableRow() throws Exception {
        search("alpha"); loaded(inactive); select(); run(()->button("启用账号").fire());
    }
    @Test void pendingEnableRejectsASecondInvocationEvenThroughTheHandler() throws Exception {
        useWrites();
        when(users.list(null,null,"alpha")).thenReturn(List.of(inactive),List.of(a));
        Gate write=new Gate();
        doAnswer(i->{write.block();return null;}).when(users).updateStatus(null,51,UserStatus.ACTIVE);
        enableRow(); write.ready();
        try {
            run(()->{assertTrue(button("启用账号").isDisabled());button("启用账号").fire();forced("启用账号");});
        } finally {write.finish();}
        loaded(a);assertTrue(fx(this::statusReceipt).contains("已启用"));
        verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
        verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(51L),anyString());
    }
    @Test void disableConfirmationIsGuardedAndCancelNeverWrites() throws Exception {
        useWrites(); when(users.findById(51)).thenReturn(Optional.of(a));
        when(users.list(null,null,"alpha")).thenReturn(List.of(a),List.of(inactive));
        search("alpha");loaded(a);select();
        run(()->{Platform.runLater(()->((Button)dialog().lookupButton(ButtonType.CANCEL)).fire());button("禁用账号").fire();});
        verify(users,never()).updateStatus(any(),anyLong(),any());
        run(()->{Platform.runLater(()->{var confirmation=dialog();assertNotNull(confirmation);
            // Disabled controls also have an action handler; call it during the nested dialog loop.
            forced("禁用账号");((Button)confirmation.lookupButton(ButtonType.OK)).fire();});
            button("禁用账号").fire();});
        loaded(inactive);assertTrue(fx(this::statusReceipt).contains("已禁用"));
        verify(users,times(1)).updateStatus(null,51,UserStatus.DISABLED);
        verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_DISABLE"),eq("user"),eq(51L),anyString());
    }
    @Test void lostWriteAcknowledgementRequiresSuccessfulReadAndNeverResends() throws Exception {
        useWrites();
        var state=new AtomicReference<>(inactive);
        when(users.list(null,null,"alpha")).thenReturn(List.of(inactive))
                .thenThrow(new IllegalStateException("synthetic read failure"))
                .thenAnswer(i->List.of(state.get()));
        doAnswer(i->{((TransactionManager.TransactionCallback<?>) i.getArgument(0)).doInTransaction(null);
            state.set(a);throw new IllegalStateException("synthetic lost commit acknowledgement");})
                .when(transactions).inTransaction(any());
        enableRow();await(()->statusReceipt().contains("未能确认")&&((Label)table.getPlaceholder()).getText().contains("读取失败"));
        run(()->{assertNull(dialog());assertTrue(table.getItems().isEmpty());forced("禁用账号");});
        search("alpha");loaded(a);select();assertFalse(fx(()->button("禁用账号").isDisabled()));
        verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
        verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(51L),anyString());
    }
    @Test void knownPrewriteRejectionAllowsExplicitActionOnFreshRow() throws Exception {
        useWrites();
        when(users.list(null,null,"alpha")).thenReturn(List.of(inactive),List.of(inactive),List.of(a));
        when(users.findById(51)).thenReturn(Optional.empty(),Optional.of(inactive));
        enableRow();await(()->statusReceipt().contains("用户不存在") && table.getItems().equals(List.of(inactive)));
        verifyNoInteractions(audit,transactions);select();run(()->button("启用账号").fire());
        loaded(a);verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
    }
    @Test void lateReceiptAfterFilterChangeDoesNotReplaceNewRowsAndOldReadCannotUnlockTarget() throws Exception {
        useWrites(); Gate write=new Gate(),read=new Gate();
        when(users.list(null,null,"alpha")).thenReturn(List.of(inactive));
        // This read receives a pre-commit snapshot, but its callback arrives after the write.
        when(users.list(null,null,"all")).thenAnswer(i->{read.block();return List.of(inactive,b);})
                .thenReturn(List.of(a,b));
        doAnswer(i->{write.block();return null;}).when(users).updateStatus(null,51,UserStatus.ACTIVE);
        enableRow(); write.ready();
        try {search("all"); read.ready();} finally {write.finish();read.finish();}
        await(()->table.getItems().size()==2); assertEquals("",fx(this::statusReceipt));
        select(); run(()->{assertTrue(button("启用账号").isDisabled());forced("启用账号");
            table.getSelectionModel().select(1);assertFalse(button("禁用账号").isDisabled());});
        verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
        verify(users,times(1)).list(null,null,"all");  // late receipt did not rerun somebody else's filter
        search("all");await(()->table.getItems().equals(List.of(a,b)));select();
        assertFalse(fx(()->button("禁用账号").isDisabled()));
    }
    @Test void lateCompletionAfterLeavingAndReloggingDoesNotExposePriorAccountOrStartRead() throws Exception {
        useWrites();Gate write=new Gate();when(users.list(null,null,"alpha")).thenReturn(List.of(inactive));
        doAnswer(i->{write.block();return null;}).when(users).updateStatus(null,51,UserStatus.ACTIVE);
        enableRow();write.ready();
        try {run(()->{page.onLeave();sessions.logout();sessions.login(new Session(41,"qa-admin",Role.ADMIN,"新会话"));});}
        finally {write.finish();}
        assertTrue(rows().isEmpty());assertEquals("",fx(this::statusReceipt));assertNull(fx(this::dialog));
        verify(users,times(1)).list(null,null,"alpha");verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(51L),anyString());
    }

    private void installRealNavigator() throws Exception {
        DashboardService dashboard=mock(DashboardService.class);
        when(ctx.dashboardService()).thenReturn(dashboard);
        when(dashboard.loadOverview(any())).thenReturn(
                new DashboardService.OverviewData(0,0,0,0,"—",List.of(),List.of(),List.of()));
        var real=fx(()->new Navigator(ctx,sessions,stage));
        when(ctx.navigator()).thenReturn(real);
        run(real::openMain);
    }
    private void route(String id) throws Exception {
        run(()->((ToggleButton)stage.getScene().lookup("#route-"+id)).fire());
    }
    private void openAccountsRoute() throws Exception {
        route("user-admin");
        run(()->{
            page=assertInstanceOf(UserAdminPage.class,routedContent());
            table=(TableView<?>)page.lookup(".table-view");
        });
    }
    private javafx.scene.Node routedContent() {
        var host=(javafx.scene.layout.Pane)stage.getScene().lookup("#contentPane");
        return ((ScrollPane)host.getChildren().getFirst()).getContent();
    }
    @Test void actualSidebarReopenBlocksOnlyThePendingTargetInTheSameLogin() throws Exception {
        useWrites();installRealNavigator();
        User inactiveB=new User(52,"beta",Role.STUDENT,"beta",null,null,UserStatus.DISABLED);
        when(users.findById(52)).thenReturn(Optional.of(inactiveB));
        var firstRow=new AtomicReference<>(inactive);
        var secondRow=new AtomicReference<>(inactiveB);
        when(users.list(null,null,null)).thenAnswer(i->List.of(firstRow.get(),secondRow.get()));
        Gate write=new Gate();
        var countA=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(i->{if(countA.incrementAndGet()==1)write.block();firstRow.set(a);return null;})
                .when(users).updateStatus(null,51,UserStatus.ACTIVE);
        doAnswer(i->{secondRow.set(b);return null;}).when(users).updateStatus(null,52,UserStatus.ACTIVE);
        openAccountsRoute();await(()->table.getItems().size()==2);select();run(()->button("启用账号").fire());
        write.ready();
        try {
            var firstPage=page;
            openAccountsRoute();assertNotSame(firstPage,page);
            await(()->table.getItems().equals(List.of(inactive,inactiveB)));select();
            run(()->{assertTrue(button("启用账号").isDisabled());forced("启用账号");
                table.getSelectionModel().select(1);assertFalse(button("启用账号").isDisabled());
                button("启用账号").fire();});
            await(()->table.getItems().equals(List.of(inactive,b)));
            assertSame(admin,fx(sessions::session));
            verify(users,times(1)).updateStatus(null,52,UserStatus.ACTIVE);
            verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(52L),anyString());
        } finally {write.finish();}
        verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
        verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(51L),anyString());
        openAccountsRoute();await(()->table.getItems().equals(List.of(a,b)));select();
        assertFalse(fx(()->button("禁用账号").isDisabled()));
    }
    @Test void switchingSidebarAwayAndBackCannotUsePreCompletionReadAfterLostAck() throws Exception {
        useWrites();installRealNavigator();
        Gate write=new Gate(),preCompletionRead=new Gate();
        when(users.list(null,null,null)).thenReturn(List.of(inactive))
                .thenAnswer(i->{preCompletionRead.block();return List.of(inactive);}).thenReturn(List.of(a));
        var count=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(i->{((TransactionManager.TransactionCallback<?>) i.getArgument(0)).doInTransaction(null);
            if(count.incrementAndGet()==1)write.block();
            throw new IllegalStateException("synthetic lost ACK after work");
        }).when(transactions).inTransaction(any());
        openAccountsRoute();loaded(inactive);select();run(()->button("启用账号").fire());write.ready();
        try {
            var firstPage=page;
            route("dashboard");
            assertInstanceOf(DashboardPage.class,fx(this::routedContent));
            openAccountsRoute();assertNotSame(firstPage,page);preCompletionRead.ready();
        } finally {
            write.finish();
            if(preCompletionRead.worker!=null)preCompletionRead.finish();
        }
        loaded(inactive);select();
        run(()->{assertTrue(button("启用账号").isDisabled());forced("启用账号");
            assertEquals("",statusReceipt());assertNull(dialog());});
        verify(users,times(2)).list(null,null,null);
        // The refresh is read-only, and the post-commit synthetic snapshot already shows Enabled.
        run(()->button("查询").fire());loaded(a);select();
        assertFalse(fx(()->button("禁用账号").isDisabled()));
        verify(users,times(1)).updateStatus(null,51,UserStatus.ACTIVE);
        verify(audit,times(1)).insert(isNull(),eq(41L),eq("USER_ENABLE"),eq("user"),eq(51L),anyString());
    }
    @Test void exactSameSessionObjectReloginIsASeparateStatusScope() throws Exception {
        var old=fx(()->sessions.accountStatusEdits(admin));
        run(()->{assertNotNull(old.begin(51));sessions.logout();
            assertNull(sessions.accountStatusEdits(admin));sessions.login(admin);
            var fresh=sessions.accountStatusEdits(admin);
            assertNotSame(old,fresh);assertFalse(fresh.blocked(51));});
    }
}
