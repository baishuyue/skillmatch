package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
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
    private Stage stage;
    private ApplicationTrackerPage page;
    private static ApplicationEvent event(long id,String note) {
        return new ApplicationEvent(id,707,"后端开发","云帆","广州",JobStatus.PUBLISHED,
                ApplicationStage.PREPARING,null,note,LocalDateTime.of(2026,1,5,9,0));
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
    private DialogPane open(String action) throws Exception {
        Button b=await(()->page.lookup("#application-job-707")!=null && !page.lookup("#application-job-707").isDisabled()
                ? button(page,action):null);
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
        when(tracker.history(alice,707)).thenAnswer(i->journal.get());
        when(tracker.save(eq(alice),eq(707L),eq(51L),eq(ApplicationStage.PREPARING),isNull(),anyString()))
                .thenAnswer(i->{journal.set(List.of(event(52,i.getArgument(5)),journal.get().getFirst()));return true;});
        run(()->{
            Platform.setImplicitExit(false);
            sessions.login(alice);
            page=new ApplicationTrackerPage(ctx,sessions,null); page.build();
            stage=new Stage(); stage.setScene(new Scene(page,680,660)); stage.show();
            page.refresh();
        });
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
    @Test void staleDialogCannotSaveAsEitherStudentAfterContextChange() throws Exception {
        var d=open("更新进度");
        run(()->{practice(d,"私人的草稿","");sessions.login(bob);save(d);});
        await(()->dialog()==null?Boolean.TRUE:null);
        verify(tracker,never()).save(any(),anyLong(),anyLong(),any(),any(),any());
    }
}
