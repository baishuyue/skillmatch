package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.service.ResumeExportService.ResumeData;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic students and jobs; drives the mounted controls and real asynchronous callbacks. */
@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
class ResumeTargetPreviewFxTest {
    final Session alice=new Session(11,"a",Role.STUDENT,"甲"), bob=new Session(22,"b",Role.STUDENT,"乙");
    final SessionManager sessions=new SessionManager();
    final ResumeExportService svc=mock(ResumeExportService.class);
    final ExportAuditService audit=mock(ExportAuditService.class);
    final Student owner=mock(Student.class);
    final Queue<Gate> slowA=new ConcurrentLinkedQueue<>();
    final AtomicInteger requests=new AtomicInteger();
    final AtomicBoolean active=new AtomicBoolean(true);
    Stage stage; ResumeExportPage page; ComboBox<?> targets, formats; Button save; TextArea preview;
    @TempDir Path tmp;
    static <T>T fx(Callable<T> c)throws Exception{
        var f=new FutureTask<>(c);
        try{Platform.startup(f);}catch(IllegalStateException started){Platform.runLater(f);}
        return f.get(10,TimeUnit.SECONDS);
    }
    static void run(Runnable r)throws Exception{fx(()->{r.run();return null;});}
    static void await(BooleanSupplier b)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!fx(b::getAsBoolean)){
            if(System.nanoTime()>until) fail("timed out waiting for JavaFX view");Thread.sleep(10);
        }
    }
    static class Gate{
        final CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
        final AtomicReference<Thread> worker=new AtomicReference<>();
        final boolean fail;
        Gate(boolean fail){this.fail=fail;}
        void waitHere() throws Exception{
            worker.set(Thread.currentThread()); entered.countDown();
            assertTrue(release.await(12,TimeUnit.SECONDS));
            if(fail) throw new IllegalStateException("synthetic unavailable");
        }
        void started()throws Exception{assertTrue(entered.await(6,TimeUnit.SECONDS));}
        void finish()throws Exception{
            release.countDown();worker.get().join(5000);assertFalse(worker.get().isAlive());run(()->{});
        }
    }
    Gate gate(boolean fails){var g=new Gate(fails); slowA.add(g);return g;}
    static MatchDetail job(long id,String label){var m=mock(MatchDetail.class);when(m.jobId()).thenReturn(id);
        when(m.jobTitle()).thenReturn(label);when(m.companyName()).thenReturn("公司");return m;}
    @BeforeEach void setup()throws Exception{
        var ctx=mock(AppContext.class);var nav=mock(Navigator.class);var rec=mock(RecommendationService.class);
        when(ctx.navigator()).thenReturn(nav);when(ctx.resumeExportService()).thenReturn(svc);
        when(ctx.recommendationService()).thenReturn(rec);when(ctx.exportAuditService()).thenReturn(audit);
        when(nav.isCurrent(any())).thenAnswer(i->active.get());when(nav.workingStudentId()).thenReturn(101L);
        when(owner.id()).thenReturn(101L);
        var latest=new RecommendationService.GenerationResult(1,"v","digest",2,2,List.of(job(31,"岗位甲"),job(42,"岗位乙")));
        when(rec.latestRun(alice,101)).thenReturn(latest);
        when(svc.load(eq(alice),nullable(Long.class))).thenAnswer(i->{
            Long id=i.getArgument(1);int order=requests.incrementAndGet();
            var g=Objects.equals(31L,id)?slowA.poll():null;if(g!=null)g.waitHere();
            return new ResumeData(owner,"",List.of(),List.of(),List.of(),List.of(),null,null,List.of(),
                    (id==null?"偏好":id==31?"岗位甲":"岗位乙")+"#"+order);
        });
        when(svc.toMarkdown(any())).thenAnswer(i->"MD："+i.getArgument(0,ResumeData.class).intentText());
        when(svc.toHtml(any())).thenAnswer(i->"HTML："+i.getArgument(0,ResumeData.class).intentText());
        run(()->{Platform.setImplicitExit(false);sessions.login(alice);page=new ResumeExportPage(ctx,sessions);
            page.build();stage=new Stage();stage.setScene(new Scene(page,920,600));stage.show();
            preview=(TextArea)page.lookup(".text-area");
            for(var n:page.lookupAll(".combo-box"))if(n instanceof ComboBox<?> c){
                if(c.getItems().contains("HTML(.html)")) formats=c;else targets=c;}
            save=(Button)page.lookupAll(".button").stream().filter(n->n instanceof Button b && b.getText().equals("保存到文件")).findFirst().orElseThrow();
            page.refresh();
        });
        await(()->targets.getItems().size()==3 && preview.getText().startsWith("MD：偏好"));
    }
    @AfterEach void close()throws Exception{run(()->{for(var w:List.copyOf(Window.getWindows()))if(w!=stage)w.hide();if(stage!=null)stage.close();});}
    void select(int index)throws Exception{run(()->targets.getSelectionModel().select(index));}
    DialogPane alert(){return Window.getWindows().stream().filter(w->w!=stage && w.isShowing())
            .map(w->w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst().orElse(null);}
    @Test void lateAAfterBDoesNotReplaceSelectedB()throws Exception{
        var a=gate(false);select(1);a.started();select(2);await(()->preview.getText().startsWith("MD：岗位乙"));
        var expected=fx(preview::getText);a.finish();assertEquals(expected,fx(preview::getText));
    }
    @Test void returningToDefaultWhileAIsPendingRejectsA()throws Exception{
        var a=gate(false);select(1);a.started();select(0);a.finish();await(()->preview.getText().startsWith("MD：偏好"));
        assertEquals(0,fx(()->targets.getSelectionModel().getSelectedIndex()));assertFalse(fx(save::isDisabled));
    }
    @Test void secondARequestBeatsOlderAReplyEvenWithSameJobId()throws Exception{
        var a=gate(false);select(1);a.started();select(2);await(()->preview.getText().startsWith("MD：岗位乙"));
        select(1);await(()->preview.getText().startsWith("MD：岗位甲"));String expected=fx(preview::getText);
        a.finish();assertEquals(expected,fx(preview::getText));
    }
    @Test void clearingTargetDoesNotReuseLastPreviewOrActAsExplicitDefault()throws Exception{
        select(1);await(()->preview.getText().startsWith("MD：岗位甲"));
        run(()->{targets.setValue(null);assertTrue(preview.getText().isEmpty());assertTrue(save.isDisabled());save.fire();});
        select(0);await(()->preview.getText().startsWith("MD：偏好")&&!save.isDisabled());verifyNoInteractions(audit);
    }
    @Test void whileLoadingNoOldContentCanBePreviewedOrSaved()throws Exception{
        var a=gate(false);select(1);a.started();
        try{run(()->{formats.getSelectionModel().select(1);assertTrue(preview.getText().isEmpty());assertTrue(save.isDisabled());save.fire();});}
        finally{a.finish();}await(()->preview.getText().startsWith("HTML：岗位甲")&&!save.isDisabled());verifyNoInteractions(audit);
    }
    @Test void staleFailureDoesNotInterruptNewerChoice()throws Exception{
        var a=gate(true);select(1);a.started();select(2);await(()->preview.getText().startsWith("MD：岗位乙"));
        a.finish();assertNull(fx(this::alert));assertFalse(fx(save::isDisabled));verifyNoInteractions(audit);
    }
    @Test void activeFailureIsNotSavableAndExplicitRetryRestoresTarget()throws Exception{
        var a=gate(true);select(1);a.started();a.finish();
        var retry=fx(()->(Button)page.lookup("#resume-retry"));assertNotNull(retry);
        run(()->{assertTrue(retry.isVisible());assertTrue(save.isDisabled());assertTrue(preview.getText().isEmpty());retry.fire();});
        await(()->preview.getText().startsWith("MD：岗位甲")&&!save.isDisabled());verifyNoInteractions(audit);
    }
    @Test void leaveAndReloginCannotRestoreOldStudentsContent()throws Exception{
        var a=gate(false);select(1);a.started();run(()->{page.onLeave();active.set(false);sessions.logout();sessions.login(bob);});
        a.finish();assertEquals("",fx(preview::getText));assertTrue(fx(save::isDisabled));assertNull(fx(this::alert));
        verify(svc,never()).load(eq(bob),nullable(Long.class));verifyNoInteractions(audit);
    }
    @Test void exportOfAIsRevalidatedButCannotOverwriteNewerBPreview()throws Exception{
        select(1);await(()->preview.getText().startsWith("MD：岗位甲"));var a=gate(false);Path file=tmp.resolve("synthetic.md");
        run(()->{try(var chooser=mockStatic(FileSaver.class)){
            chooser.when(()->FileSaver.pickSaveFile(page,"我的简历.md","Markdown 文件")).thenReturn(file.toFile());save.fire();
        }});
        a.started();select(2);await(()->preview.getText().startsWith("MD：岗位乙"));String expected=fx(preview::getText);
        a.finish();await(()->Files.exists(file));assertTrue(Files.readString(file).startsWith("MD：岗位甲"));
        assertEquals(expected,fx(preview::getText));verify(audit).logExport(eq(alice),eq("RESUME_EXPORT"),eq("resume"),eq(31L),anyMap());
    }
}
