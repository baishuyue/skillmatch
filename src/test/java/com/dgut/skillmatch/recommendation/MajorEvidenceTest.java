package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.dgut.skillmatch.model.RequirementType.*;
import static com.dgut.skillmatch.recommendation.RequirementAudit.Status.*;

class MajorEvidenceTest {
    final GraphMatchEngine engine = new GraphMatchEngine(SkillGraph.builder().addSkill(11, "测试技能").build(),
            .85, 50, 1e-6, .3, Map.of(), Map.of());
    static final Job JOB = new Job(10,"合成岗位",1,"合成企业","东莞",4000,6000,
            EducationRequirement.BACHELOR,2026,2028,"职责","说明",EmploymentType.INTERNSHIP,
            WorkMode.ONSITE,JobStatus.PUBLISHED,"SEED",LocalDateTime.of(2026,12,1,9,0));
    static JobMajor row(long id, String category, RequirementType type) {
        return new JobMajor(10,id,"测试专业"+id,category,type);
    }
    void check(Long id, String category, List<JobMajor> majors, double majorScore,
               RequirementAudit.Status status, String... evidence) {
        Student student = new Student(1,11,"synthetic","测试",id,"班",EducationLevel.BACHELOR,2027,null,true);
        var profile = new StudentProfile(student,id==null ? null : new Major(id,"合成专业",category),
                List.of(),List.of(),List.of(),List.of(),null);
        var req = new JobRequirement(JOB,"合成分类",List.of(),majors);
        var result = engine.compute(0,1,profile,req);
        assertEquals(majorScore + 8., result.backgroundScore().doubleValue(), 1e-8);
        assertEquals(status,RequirementAudit.capture(profile,req).major().status());
        String text = JsonUtils.readMap(result.explanationJson()).get("background").toString();
        for(String part:evidence) assertTrue(text.contains(part),text);
        assertFalse(text.contains("岗位不限专业") || text.contains("专业与岗位要求不符"),text);
    }
    @Test void missingPostingDoesNotMeanUnrestricted(){check(7L,"甲",List.of(),3.5,UNLISTED,"未列明专业要求");}
    @Test void preferredMissDoesNotFailEligibility(){check(7L,"甲",List.of(row(12,"乙",PREFERRED)),0,UNLISTED,"未命中所列优先项","未列必需专业");}
    @Test void missingStudentMajorCannotBeRejected(){check(null,null,List.of(row(12,"乙",REQUIRED)),0,VERIFY,"档案专业未填","不能核对必需专业");}
    @Test void exactPreferredDoesNotResolveOtherRequired(){check(7L,"甲",List.of(row(7,"甲",PREFERRED),row(12,"乙",REQUIRED)),5.5,VERIFY,"命中优先项","未直接命中所列必需专业");}
    @Test void categoryNotExact(){check(7L,"甲",List.of(row(12,"甲",REQUIRED)),4,VERIFY,"同属一类","核对招聘公告");}
    @Test void requiredMatchIsPositive(){check(7L,"甲",List.of(row(7,"甲",REQUIRED)),7,MET,"命中所列必需专业");}
    @Test void exactPreferredOnly(){check(7L,"甲",List.of(row(7,"甲",PREFERRED)),5.5,UNLISTED,"命中优先项","未列必需专业");}
    @Test void unrelatedRequiredCallsForVerification(){check(7L,"甲",List.of(row(12,"乙",REQUIRED)),0,VERIFY,"未直接命中所列必需专业","核对招聘公告");}
}
