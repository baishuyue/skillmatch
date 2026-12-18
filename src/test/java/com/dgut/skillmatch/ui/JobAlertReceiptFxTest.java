package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.service.JobAlertService.AlertView;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class JobAlertReceiptFxTest {
    final Session alice = new Session(11, "qa-a", Role.STUDENT, "甲");
    final Session bob = new Session(22, "qa-b", Role.STUDENT, "乙");
    final SessionManager sessions = new SessionManager();
    final JobAlertService service = mock(JobAlertService.class);
    final AtomicReference<Boolean> stored = new AtomicReference<>(true);
    final AtomicBoolean failNextRead = new AtomicBoolean();
    final AtomicInteger reads = new AtomicInteger();
    Button toggle, cancel; TableView<?> table; Stage stage; JobAlertPage page;
    static <T> T fx(Callable<T> task) throws Exception {
        var f = new FutureTask<>(task);
        try { Platform.startup(f); } catch (IllegalStateException already) { Platform.runLater(f); }
        return f.get(45,TimeUnit.SECONDS);
    }
    static void run(Runnable r) throws Exception { fx(()->{r.run();return null;}); }
    static void await(BooleanSupplier b) throws Exception {
        long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!fx(b::getAsBoolean)){if(System.nanoTime()>end)fail("FX state did not update");Thread.sleep(10);}
    }
    Button button(String caption) {return (Button)page.lookupAll(".button").stream().filter(n->n instanceof Button b && caption.equals(b.getText())).findFirst().orElseThrow();}
    DialogPane alert() {return Window.getWindows().stream().filter(w->w!=stage && w.isShowing()).map(w->w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst().orElse(null);}
    String status(){var n=(Label)page.lookup("#alerts-status");return n==null ? "" : n.getText();}
    Button retry(){return (Button)page.lookup("#alerts-read-again");}
    AlertView row(boolean enabled){return new AlertView(new JobAlert(71,11,null,"东莞",null,null,null,RemotePreference.ANY,enabled,LocalDateTime.of(2026,5,3,10,0)),null,0);}
    @BeforeEach void setup() throws Exception {
        AppContext ctx=mock(AppContext.class); Navigator nav=mock(Navigator.class);
        when(ctx.navigator()).thenReturn(nav);when(ctx.jobAlertService()).thenReturn(service);
        when(nav.isCurrent(any(Page.class))).thenReturn(true);
        when(service.myAlerts(alice)).thenAnswer(i->{reads.incrementAndGet();if(failNextRead.getAndSet(false))throw new IllegalStateException("synthetic read");
            Boolean value=stored.get();return value==null ? List.of():List.of(row(value));});
        doAnswer(i->{stored.set(i.getArgument(2));return null;}).when(service).setEnabled(eq(alice),eq(71L),anyBoolean());
        doAnswer(i->{stored.set(null);return null;}).when(service).cancel(alice,71);
        run(()->{Platform.setImplicitExit(false);sessions.login(alice);page=new JobAlertPage(ctx,sessions);page.build();
            stage=new Stage();stage.setScene(new Scene(page,940,580));stage.show();table=(TableView<?>)page.lookup(".table-view");
            toggle=button("启用 / 停用");cancel=button("取消订阅");page.refresh();});
        await(()->table.getItems().size()==1);
        run(()->table.getSelectionModel().select(0));
    }
    @AfterEach void close() throws Exception {run(()->{for(var w:List.copyOf(Window.getWindows()))if(w!=stage)w.hide();if(stage!=null)stage.close();});}
    void expectReadFailure(String receipt)throws Exception{
        await(()->status().contains("未能读取") || alert()!=null);
        run(()->{assertNull(alert(),"completed write must not be reported as an operation failure");
            assertTrue(status().contains(receipt),status());assertTrue(toggle.isDisabled()&&cancel.isDisabled());
            assertTrue(table.getItems().isEmpty());assertFalse(table.isVisible());assertTrue(retry().isVisible());
            toggle.fire();cancel.fire();});
    }
    @Test void stoppedOnceThenRefreshFailureRetriesOnlyRead() throws Exception {
        failNextRead.set(true);run(toggle::fire);expectReadFailure("已停用");
        failNextRead.set(true);run(()->retry().fire());await(()->reads.get()==3 && retry().isVisible());
        assertTrue(fx(()->status().contains("已停用")));run(()->retry().fire());await(()->table.isVisible()&&table.getItems().size()==1);
        assertFalse(((AlertView)fx(()->table.getItems().getFirst())).alert().enabled());
        verify(service,times(1)).setEnabled(alice,71,false);verify(service,never()).cancel(any(),anyLong());
    }
    void confirmCancel(ButtonType answer) throws Exception {
        run(()->{
            Platform.runLater(()->{var dialog=alert();if(dialog!=null)((Button)dialog.lookupButton(answer)).fire();});
            cancel.fire();
        });
    }
    @Test void cancelReceiptSurvivesReadFailure() throws Exception {
        failNextRead.set(true);
        confirmCancel(ButtonType.OK);
        expectReadFailure("已取消");run(()->retry().fire());await(()->table.isVisible()&&table.getItems().isEmpty());
        verify(service,times(1)).cancel(alice,71);assertNull(stored.get());
    }
    @Test void writeWithoutAcknowledgementDoesNotClaimSuccessOrRepeatChange() throws Exception {
        doAnswer(i->{stored.set(false);throw new IllegalStateException("synthetic missing response");}).when(service).setEnabled(alice,71,false);
        run(toggle::fire);await(()->status().contains("结果未确认")||alert()!=null);
        run(()->{assertNull(alert());assertFalse(status().contains("已停用"));assertTrue(table.getItems().isEmpty());retry().fire();});
        await(()->table.isVisible()&&table.getItems().size()==1);assertFalse(((AlertView)fx(()->table.getItems().getFirst())).alert().enabled());
        verify(service,times(1)).setEnabled(alice,71,false);
    }
    @Test void doubleClickAndRefreshWhileWritePendingIssueOneChange() throws Exception {
        var in=new CountDownLatch(1);var out=new CountDownLatch(1);
        doAnswer(i->{in.countDown();assertTrue(out.await(10,TimeUnit.SECONDS));stored.set(false);return null;}).when(service).setEnabled(alice,71,false);
        run(toggle::fire);assertTrue(in.await(5,TimeUnit.SECONDS));
        try{run(()->{assertTrue(toggle.isDisabled());assertTrue(cancel.isDisabled());toggle.fire();cancel.fire();page.refresh();});
            assertEquals(1,reads.get());}finally{out.countDown();}
        await(()->reads.get()==2&&status().contains("已停用")&&!table.isDisabled());
        verify(service,times(1)).setEnabled(alice,71,false);
    }
    @Test void oldWriteFinishingAfterLeaveDoesNotReadOrReportToNewOwner() throws Exception {
        var in=new CountDownLatch(1);var out=new CountDownLatch(1);var thread=new AtomicReference<Thread>();
        doAnswer(i->{thread.set(Thread.currentThread());in.countDown();assertTrue(out.await(10,TimeUnit.SECONDS));return null;}).when(service).setEnabled(alice,71,false);
        run(toggle::fire);assertTrue(in.await(5,TimeUnit.SECONDS));
        try{run(()->{page.onLeave();sessions.logout();sessions.login(bob);});}finally{out.countDown();}
        thread.get().join(5000);assertFalse(thread.get().isAlive());run(()->{});run(()->{});
        assertEquals(1,reads.get());assertEquals("",fx(this::status));assertNull(fx(this::alert));verify(service,never()).myAlerts(bob);
    }
    @Test void decliningCancellationDoesNotChangeOrReadAnything() throws Exception {
        confirmCancel(ButtonType.CANCEL);
        verify(service,never()).cancel(any(),anyLong());assertEquals(1,reads.get());assertEquals(Boolean.TRUE,stored.get());
    }
}
