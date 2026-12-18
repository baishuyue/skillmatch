package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Drives the actual tracker card, modal, save callback and timeline against synthetic service ports. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
class PracticeReflectionFxTest {
    private final Session alice = new Session(111,"qa-a",Role.STUDENT,"甲");
    private final Session bob = new Session(222,"qa-b",Role.STUDENT,"乙");
    private final SessionManager sessions = new SessionManager();
    private final ApplicationTrackerService tracker = mock(ApplicationTrackerService.class);
    private final AppContext ctx = mock(AppContext.class);
    private final AtomicReference<List<ApplicationEvent>> journal =
            new AtomicReference<>(List.of(event(51,"之前的自由备注")));
    private final AtomicReference<Answer<Boolean>> saveReply = new AtomicReference<>(this::appendEvent);
    private final AtomicReference<Answer<List<ApplicationEvent>>> historyReply =
            new AtomicReference<>(i->journal.get());
    private Stage stage;
    private ApplicationTrackerPage page;
    private static ApplicationEvent event(long id,String note) {
        return new ApplicationEvent(id,707,"后端开发","云帆","广州",JobStatus.PUBLISHED,
                ApplicationStage.PREPARING,null,note,LocalDateTime.of(2026,1,5,9,0));
    }
    private boolean appendEvent(InvocationOnMock i) {
        var current=journal.get().getFirst();
        if (current.id()!=i.getArgument(2,Long.class)) throw staleError();
        var next=new ApplicationEvent(current.id()+1,current.jobId(),current.title(),current.company(),current.city(),
                current.jobStatus(),i.getArgument(3),i.getArgument(4),i.getArgument(5),current.createdAt().plusMinutes(1));
        var events=new ArrayList<>(journal.get());
        events.addFirst(next);
        journal.set(List.copyOf(events));
        return true;
    }
    private static BusinessException staleError() {
        return new BusinessException("BIZ-TRACK-STALE", "进度已变更");
    }
    private static <T> T fx(Callable<T> f) throws Exception {
        var task=new FutureTask<>(f);
        try { Platform.startup(task); } catch(IllegalStateException started) { Platform.runLater(task); }
        return task.get(10,TimeUnit.SECONDS);
    }
    private static void run(Runnable action) throws Exception { fx(()->{action.run();return null;}); }
    private static <T> T await(Supplier<T> value) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        do { T v=fx(value::get); if(v!=null)return v; Thread.sleep(20); }while(System.nanoTime()<end);
        throw new AssertionError("control/state did not appear");
    }
    private DialogPane dialog() {
        return Window.getWindows().stream().filter(w->w!=stage && w.isShowing())
                .map(w->w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).findFirst().orElse(null);
    }
    private static Button button(Parent root,String text) {
        return root.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->text.equals(b.getText())).findFirst().orElseThrow();
    }
    private static boolean has(Parent root,String text) {
        return root.lookupAll(".label").stream().filter(Label.class::isInstance).map(Label.class::cast)
                .anyMatch(l->text.equals(l.getText()));
    }
    private boolean boardReady() {
        var card=page.lookup("#application-job-707");
        return card!=null && !card.isDisabled() && !button(page,"刷新").isDisabled();
    }
    private DialogPane open(String action) throws Exception {
        Button b=await(()->boardReady()?button(page,action):null);
        Platform.runLater(b::fire); // showAndWait starts a nested JavaFX event loop
        return await(this::dialog);
    }
    private static void practice(DialogPane d,String action,String result) {
        ((CheckBox)d.lookup("#application-reflect")).setSelected(true);
        ((TextField)d.lookup("#practice-action")).setText(action);
        ((TextField)d.lookup("#practice-observation")).setText(result);
    }
    private static void paste(TextField field,String value) {
        // Apply the pasted text to the real control without modifying the shared clipboard.
        field.selectAll();
        field.replaceSelection(value);
        assertEquals(value,field.getText(),"input control must receive the pasted characters");
    }
    private static void save(DialogPane d) { ((Button)d.lookup("#application-save")).fire(); }
    @BeforeEach void setup() throws Exception {
        Navigator nav=mock(Navigator.class);
        when(ctx.navigator()).thenReturn(nav);
        when(ctx.applicationTracker()).thenReturn(tracker);
        when(tracker.board(alice)).thenAnswer(i->List.of(journal.get().getFirst()));
        // Install the stubs before mounting the UI. A scenario changes only its own reply via an
        // atomic reference, never Mockito's stubbing state while a JavaFX worker can call a mock.
        when(tracker.history(alice,707)).thenAnswer(i->historyReply.get().answer(i));
        when(tracker.save(eq(alice),eq(707L),anyLong(),any(),any(),any()))
                .thenAnswer(i->saveReply.get().answer(i));
        run(()->{
            Platform.setImplicitExit(false);
            sessions.login(alice);
            page=new ApplicationTrackerPage(ctx,sessions,null); page.build();
            stage=new Stage(); stage.setScene(new Scene(page,680,660)); stage.show();
            page.refresh(); // One initial load (the test does not use Navigator.swap()).
        });
        await(()->boardReady() && has(page,"之前的自由备注")?true:null);
        verify(tracker,times(1)).board(alice);
    }
    @AfterEach void close() throws Exception {
        if(stage!=null)run(()->{
            var d=dialog(); if(d!=null)d.getScene().getWindow().hide();
            stage.close();
        });
    }
    @Test void saveReopensWithPersonalProvenanceAndOldNoteInHistory() throws Exception {
        var d=open("更新进度");
        run(()->{
            assertFalse(((CheckBox)d.lookup("#application-reflect")).isSelected());
            practice(d,"  给岗位查询加缓存  ","  下架后仍返回旧岗位  "); save(d);
        });
        String saved="我做了：给岗位查询加缓存\n我观察到：下架后仍返回旧岗位";
        await(()->dialog()==null && has(page,saved)?Boolean.TRUE:null);
        assertTrue(fx(()->has(page,"我的记录 · 本人填写，非用人单位反馈")));
        verify(tracker).save(alice,707,51,ApplicationStage.PREPARING,null,saved);
        var history=open("时间线");
        assertTrue(fx(()->has(history,saved)&&has(history,"之前的自由备注")&&has(history,"我的记录 · 本人填写，非用人单位反馈")));
        verify(ctx,never()).studentService();
        verify(ctx,never()).recommendationService();
    }
    @Test void emptyOrTooLongRejectedAndNoResultIsNotInvented() throws Exception {
        var d=open("更新进度");
        run(()->{
            practice(d," ","通过"); save(d);
            assertTrue(((Label)d.lookup("#application-error")).getText().contains("实际做过"));
            practice(d,"🌱".repeat(237),""); save(d); // prefix "我做了：" + 237 = 241
            assertTrue(((Label)d.lookup("#application-error")).getText().contains("240"));
        });
        verify(tracker,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
        String action="🌱".repeat(236);
        run(()->{practice(d,action," \u00A0\u202F "); save(d);});
        await(()->has(page,"我做了："+action)?Boolean.TRUE:null);
        verify(tracker).save(alice,707,51,ApplicationStage.PREPARING,null,"我做了："+action);
    }
    @Test void pastedUnicodeBlankActionCannotSaveEvenWithAnObservation() throws Exception {
        var d=open("更新进度");
        run(()->{
            practice(d,"","检查日志");
            paste((TextField)d.lookup("#practice-action")," \u00A0\u202F\u2007\u2003 ");
            save(d);
            assertTrue(((Label)d.lookup("#application-error")).getText().contains("实际做过"));
        });
        assertEquals(List.of(event(51,"之前的自由备注")),journal.get());
        verify(tracker,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
    }
    @Test void trimsPastedUnicodeEdgesButPreservesInteriorSpacesAndCodePoints() throws Exception {
        var d=open("更新进度");
        run(()->{
            practice(d,"","");
            paste((TextField)d.lookup("#practice-action"),"\u202F🌱\u00A0Redis\u2007");
            paste((TextField)d.lookup("#practice-observation"),"\u2003🧪通过\u202F复验\u00A0");
            save(d);
        });
        String saved="我做了：🌱\u00A0Redis\n我观察到：🧪通过\u202F复验";
        await(()->dialog()==null && has(page,saved)?Boolean.TRUE:null);
        verify(tracker).save(alice,707,51,ApplicationStage.PREPARING,null,saved);
    }
    @Test void freeNoteStillPassesRawTextToExistingService() throws Exception {
        var d=open("更新进度");
        String note=" \u00A0原始备注\u202F ";
        run(()->{
            ((TextArea)d.lookup("#application-note")).setText(note);
            save(d);
        });
        await(()->dialog()==null && journal.get().getFirst().id()==52?Boolean.TRUE:null);
        verify(tracker).save(alice,707,51,ApplicationStage.PREPARING,null,note);
    }
    @Test void leavingGuidedModePreservesDraftAndCancelWritesNothing() throws Exception {
        var d=open("更新进度");
        run(()->{
            var note=(TextArea)d.lookup("#application-note"); note.setText("修改中的普通备注");
            practice(d,"检查日志",""); assertFalse(note.isManaged());
            ((CheckBox)d.lookup("#application-reflect")).setSelected(false);
            assertTrue(note.isManaged()); assertEquals("修改中的普通备注",note.getText());
            ((Button)d.lookupButton(ButtonType.CANCEL)).fire();
        });
        assertEquals(List.of(event(51,"之前的自由备注")),journal.get());
        verify(tracker,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
    }
    private DialogPane rejectDraft() throws Exception {
        saveReply.set(i->{
            if(i.getArgument(2,Long.class)==51L)throw staleError();
            return appendEvent(i);
        });
        var d=open("更新进度");
        run(()->{practice(d,"我的草稿","未通过"); save(d);});
        await(()->((Button)d.lookup("#application-save")).isDisabled()
                && d.lookup("#application-conflict-read").isVisible()
                && ((Label)d.lookup("#application-error")).getText().contains("本次修改未保存")?true:null);
        return d;
    }
    private static String comparison(DialogPane d) {
        return ((TextArea)d.lookup("#application-conflict-latest")).getText();
    }
    @Test void conflictComparesWithoutRebasingThenUserDiscardsAndReopensLatest() throws Exception {
        var d=rejectDraft();
        verify(tracker,never()).history(any(),anyLong());
        var latest=new ApplicationEvent(64,707,"后端开发","云帆","广州",JobStatus.PUBLISHED,
                ApplicationStage.INTERVIEW,java.time.LocalDate.of(2027,1,5),"另一处已保存的面试",
                LocalDateTime.of(2026,12,18,13,0));
        journal.set(List.of(latest,event(51,"之前的自由备注")));
        run(()->{save(d); ((Button)d.lookup("#application-conflict-read")).fire();});
        await(()->comparison(d).contains("另一处已保存的面试")?true:null);
        assertTrue(fx(()->comparison(d).contains("2027-01-05") && comparison(d).contains(ApplicationStage.INTERVIEW.label())));
        assertFalse(fx(()->((TextArea)d.lookup("#application-conflict-latest")).isEditable()));
        assertEquals("我的草稿",fx(()->((TextField)d.lookup("#practice-action")).getText()));
        verify(tracker,times(1)).save(eq(alice),eq(707L),anyLong(),any(),any(),any());
        run(()->((Button)d.lookup("#application-conflict-refresh")).fire());
        await(()->dialog()==null && has(page,"另一处已保存的面试")?true:null);
        var next=open("更新进度");
        assertEquals("另一处已保存的面试",fx(()->((TextArea)next.lookup("#application-note")).getText()));
        assertTrue(fx(()->!next.lookup("#application-conflict-read").getParent().getParent().isManaged()));
        run(()->{((TextArea)next.lookup("#application-note")).setText("重新核对后修改");save(next);});
        await(()->dialog()==null && boardReady() && has(page,"重新核对后修改")?true:null);
        verify(tracker).save(alice,707,64,ApplicationStage.INTERVIEW,java.time.LocalDate.of(2027,1,5),"重新核对后修改");
    }
    @Test void conflictReadFailureIsNotDeletionAndEmptyHistoryDoesNotRecreate() throws Exception {
        var d=rejectDraft();
        var firstRead=new AtomicBoolean(true);
        historyReply.set(i->{
            if(firstRead.getAndSet(false))throw new RuntimeException("test");
            return List.of();
        });
        run(()->((Button)d.lookup("#application-conflict-read")).fire());
        await(()->comparison(d).contains("未能读取")?true:null);
        assertFalse(fx(()->comparison(d).contains("已删除")));
        run(()->((Button)d.lookup("#application-conflict-read")).fire());
        await(()->comparison(d).contains("未读到")?true:null);
        assertTrue(fx(()->((Button)d.lookup("#application-save")).isDisabled()));
        assertEquals("未通过",fx(()->((TextField)d.lookup("#practice-observation")).getText()));
        verify(tracker,times(1)).save(eq(alice),eq(707L),anyLong(),any(),any(),any());
    }
    @Test void ordinaryValidationRemainsEditableAndCanRetrySameVersion() throws Exception {
        var firstSave=new AtomicBoolean(true);
        saveReply.set(i->{
            if(firstSave.getAndSet(false))throw new ValidationException("跟进日期无效");
            return appendEvent(i);
        });
        var d=open("更新进度");
        run(()->save(d));
        await(()->((Label)d.lookup("#application-error")).getText().contains("跟进日期无效")?true:null);
        assertFalse(fx(()->d.lookup("#application-save").isDisabled()));
        assertFalse(fx(()->d.lookup("#application-conflict-read").getParent().getParent().isVisible()));
        run(()->{((TextArea)d.lookup("#application-note")).setText("改后重试");save(d);});
        await(()->dialog()==null && boardReady() && has(page,"改后重试")?true:null);
        verify(tracker,times(2)).save(eq(alice),eq(707L),eq(51L),any(),any(),any());
    }
    @Test void switchingStudentDuringReadClosesDraftAndDropsLateEvidence() throws Exception {
        var d=rejectDraft();
        var in=new CountDownLatch(1); var release=new CountDownLatch(1);
        var readThread=new AtomicReference<Thread>();
        historyReply.set(i->{
            readThread.set(Thread.currentThread());
            in.countDown();
            if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError("timed out");
            return List.of(event(97,"不应出现的私人备注"));
        });
        try {
            run(()->((Button)d.lookup("#application-conflict-read")).fire());
            assertTrue(in.await(5,TimeUnit.SECONDS));
            run(()->sessions.login(bob));
            await(()->dialog()==null?true:null);
        } finally {release.countDown();}
        Thread worker=readThread.get();
        worker.join(5000);
        assertFalse(worker.isAlive(),"background history request must finish");
        // The worker has queued its completion before this FX barrier: test the actual late callback.
        assertFalse(fx(()->comparison(d).contains("不应出现")));
        verify(tracker,never()).history(eq(bob),anyLong());
        verify(tracker,times(1)).save(any(),anyLong(),anyLong(),any(),any(),any());
    }
    @Test void staleDialogCannotSaveAsEitherStudentAfterContextChange() throws Exception {
        var d=open("更新进度");
        run(()->{practice(d,"私人的草稿","");sessions.login(bob);save(d);});
        await(()->dialog()==null?Boolean.TRUE:null);
        verify(tracker,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
    }
}
