package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.service.*;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.time.LocalDateTime;
import java.util.*;
import static com.dgut.skillmatch.ui.PeerEvidenceBoundaryTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class JobDetailMajorEvidenceFxTest {
    @Test void loadedStudentDetailDistinguishesEmptyFromPreferred() throws Exception {
        var ctx = mock(AppContext.class);
        var nav = mock(Navigator.class);
        var jobs = mock(JobService.class);
        var competition = mock(JobCompetitionService.class);
        var interest = mock(JobInterestService.class);
        var student = new Session(17,"synthetic",Role.STUDENT,"合成用户");
        when(ctx.navigator()).thenReturn(nav);
        when(nav.isCurrent(any())).thenReturn(true);
        when(ctx.jobService()).thenReturn(jobs);
        when(ctx.interestService()).thenReturn(interest);
        when(ctx.jobCompetitionService()).thenReturn(competition);
        when(competition.analyze(student,10)).thenReturn(mock(JobCompetitionService.CompetitionResult.class));
        var job = new Job(10,"合成岗位",1,"合成企业","东莞",4000,6000,EducationRequirement.BACHELOR,2026,2028,
                "合成职责","说明",EmploymentType.INTERNSHIP,WorkMode.ONSITE,JobStatus.PUBLISHED,"SEED",LocalDateTime.of(2026,12,1,9,0));
        var preferred = new JobMajor(10,7,"测试专业","甲",RequirementType.PREFERRED);
        when(jobs.getJobDetail(student,10)).thenReturn(new JobService.JobDetail(job,"合成分类",List.of(),List.of()),
                new JobService.JobDetail(job,"合成分类",List.of(),List.of(preferred)));
        Stage stage=fx(()->{Platform.setImplicitExit(false);
            var sessions=new SessionManager();sessions.login(student);
            var p=new JobDetailPage(ctx,sessions,10);p.build();
            var s=new Stage();s.setScene(new Scene(p,880,780));s.show();p.refresh();return s;});
        try{
            var page=fx(()->(JobDetailPage)stage.getScene().getRoot());
            await(()->page.lookupAll(".label").stream().anyMatch(n->n instanceof Label l && "合成岗位".equals(l.getText())));
            var table=fx(()->page.lookupAll(".table-view").stream().filter(n->n instanceof TableView<?> t
                    && "专业".equals(t.getColumns().getFirst().getText())).map(n->(TableView<?>)n).findFirst().orElseThrow());
            String placeholder=fx(()->((Label)table.getPlaceholder()).getText());
            assertTrue(placeholder.contains("未列明专业要求"),placeholder);
            fx(()->{page.refresh();return null;});
            await(()->table.getItems().size()==1);
            assertEquals(preferred,fx(()->table.getItems().getFirst()));
            assertEquals(RequirementType.PREFERRED.label(),fx(()->table.getColumns().get(2).getCellData(0)));
        } finally {fx(()->{stage.close();return null;});}
    }
}
