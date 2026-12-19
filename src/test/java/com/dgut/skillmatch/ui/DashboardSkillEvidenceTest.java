package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic records loaded through the actual overview service and the advisor's JavaFX table. */
class DashboardSkillEvidenceTest {
    final StudentDao students = mock(StudentDao.class);
    final RecommendationRunDao runs = mock(RecommendationRunDao.class);
    final MatchResultDao results = mock(MatchResultDao.class);
    final AccessService access = mock(AccessService.class);
    final DashboardService svc = new DashboardService(access, mock(UserDao.class), students, mock(MajorDao.class),
            mock(SkillDao.class), mock(StudentSkillDao.class), mock(ProjectDao.class), mock(ExperienceDao.class),
            mock(CertificateDao.class), mock(CareerPreferenceDao.class), mock(JobDao.class), runs, results,
            mock(AuditLogDao.class), mock(LlmLogDao.class));
    final Session teacher = new Session(9,"advisor",Role.ADVISOR,"辅导");

    void populate(long id, boolean hasRun, boolean hasProfile, MatchDetail... ds) {
        if (hasProfile) when(students.findById(id)).thenReturn(Optional.of(
                new Student(id,id+20,"T"+id,"合成",null,null,null,null,null,true)));
        if (hasRun) {
            when(runs.listByStudent(id,1)).thenReturn(List.of(new RecommendationRun(id+100,id,null,null,9,8,null)));
            when(results.listByRun(id+100)).thenReturn(List.of(ds));
        }
    }

    static Map<String,Object> skill(long id,String name,Integer level) {
        var s=new LinkedHashMap<String,Object>(); s.put("id",id); s.put("name",name); s.put("level",level);
        s.put("target",3); s.put("weight",1); return s;
    }
    @SafeVarargs static MatchDetail row(long job,long storedJob, Map<String,Object>... skills) {
        var check=Map.of("requirement","未列","status","UNLISTED");
        var audit=Map.of("revision","Q1","jobId",storedJob,"education",check,"graduation",check,"major",check,"required",Arrays.asList(skills));
        String json=JsonUtils.toJson(Map.of("enhance",Map.of("effectiveVersion","3.0","requirements",audit)));
        return record(job,json);
    }
    static MatchDetail record(long job,String json) {
        return new MatchDetail(job,"测试","","",null,BigDecimal.ONE,BigDecimal.ONE,null,"[]",
                "[{\"skill\":\"任选项不能代表必需差距\"}]",json,MatchInsights.fromExplanation(json));
    }
    static <T>T fx(Callable<T> call)throws Exception {
        var f=new FutureTask<>(call);
        try {Platform.startup(f);} catch (IllegalStateException already){Platform.runLater(f);}
        return f.get(35,TimeUnit.SECONDS);
    }

    @Test @EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST",matches="1")
    void advisorActuallySeesUnratedUnavailableAndObservedSeparately() throws Exception {
        var list=new ArrayList<StudentDao.StudentListItem>();
        for(int n=1;n<=8;n++) list.add(new StudentDao.StudentListItem(n,"T"+n,"合成",null,null,2028,true));
        when(students.listSharedWithAdvisor()).thenReturn(list);
        populate(1,false,true);
        populate(2,true,true);
        populate(3,true,true,record(10,"{}"),row(11,99,skill(4,"误归属",1)));
        populate(4,true,true,row(20,20));
        populate(5,true,true,row(21,21,skill(1,"夹具",null),skill(2,"布线",3)));
        populate(6,true,true,row(31,31,skill(1,"锉削",1),skill(2,"夹具",null)),row(32,32,skill(1,"改过名",2),skill(4294967297L,"锉削",2)),
                row(33,33),record(34,"未能解码"),row(35,35,skill(3,"已独立操作",4)),row(36,36,skill(50,"不能计第六岗",1)));
        populate(7,true,true,row(37,37,skill(9,"核对",5)),row(38,38,skill(0,"错误 ID",1)));
        populate(8,true,true,row(41,41,skill(4,"验证",4)));
        var ctx=mock(AppContext.class);when(ctx.dashboardService()).thenReturn(svc);
        var stage=fx(()->{Platform.setImplicitExit(false);var sessions=new SessionManager();sessions.login(teacher);
            var p=new DashboardPage(ctx,sessions);p.build();var s=new Stage();s.setScene(new Scene(p,980,680));s.show();p.refresh();return s;});
        try {
            var table=fx(()->(TableView<?>)stage.getScene().getRoot().lookup(".table-view"));
            var end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while(fx(()->table.getItems().size())!=8) {assertTrue(System.nanoTime()<end,"表格未加载");Thread.sleep(25);}
            var triples=fx(()->{var out=new ArrayList<List<String>>(); for(int i=0;i<8;i++) {
                var row=new ArrayList<String>();for(var col:table.getColumns()) row.add(String.valueOf(col.getCellData(i)));
                out.add(row.subList(6,row.size())); }return out;});
            assertEquals(List.of("—","—","尚无推荐记录"),triples.get(0));
            assertEquals(List.of("—","—","本次没有入榜岗位"),triples.get(1));
            assertEquals(List.of("—","—","0/2 岗有必需项依据"),triples.get(2));
            assertEquals(List.of("—","—","0/1 岗有必需项依据；1 岗未列必需项"),triples.get(3));
            assertEquals(List.of("0","1","1/1 岗有必需项依据"),triples.get(4));
            assertEquals(List.of("2","1","3/5 岗有必需项依据；1 岗未列必需项"),triples.get(5));
            assertEquals(List.of("0","0","1/2 岗有必需项依据"),triples.get(6));
            assertEquals(List.of("0","0","1/1 岗有必需项依据"),triples.get(7));
            verify(students,never()).listAll();verify(results,never()).listByRun(101);
        } finally {fx(()->{stage.close();return null;});}
    }
    @Test void rosterIsNotAGrantWhenTheProfileIsNowClosedOrHasDisappeared() {
        var stale = new StudentDao.StudentListItem(20,"T20","合成",null,null,2028,true);
        var gone = new StudentDao.StudentListItem(21,"T21","合成",null,null,2028,true);
        when(students.listSharedWithAdvisor()).thenReturn(List.of(stale,gone));
        when(students.findById(20L)).thenReturn(Optional.of(
                new Student(20,50,"T20","合成",null,null,null,null,null,false)));
        assertTrue(svc.loadOverview(teacher).studentRows().isEmpty());
        verify(runs,never()).listByStudent(anyLong(),anyInt());
        verify(results,never()).listByRun(anyLong());
    }
    @Test void adminCanViewAnExistingUnsharedStudentButNotAMissingProfile() {
        var closed=new StudentDao.StudentListItem(30,"T30","合成",null,null,2028,false);
        var gone=new StudentDao.StudentListItem(31,"T31","合成",null,null,2028,false);
        when(students.listAll()).thenReturn(List.of(closed,gone));
        when(students.findById(30L)).thenReturn(Optional.of(
                new Student(30,60,"T30","合成",null,null,null,null,null,false)));
        assertEquals(List.of(30L),svc.loadOverview(new Session(1,"admin",Role.ADMIN,"管理"))
                .studentRows().stream().map(DashboardService.StudentRow::studentId).toList());
        verify(students,never()).listSharedWithAdvisor();verify(runs,never()).listByStudent(31,1);
    }
    @Test void studentOverviewNeverReadsIndividualEvidence() {
        var actor=new Session(3,"student",Role.STUDENT,"学生");
        assertNull(svc.loadOverview(actor).studentRows());
        verify(access).requireLogin(actor);verify(students,never()).listAll();verify(students,never()).listSharedWithAdvisor();
        verify(results,never()).listByRun(anyLong());
    }
}
