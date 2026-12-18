package com.dgut.skillmatch.usability;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.IndividualPreparation;
import com.dgut.skillmatch.service.JobComparisonService.*;
import java.util.*;

import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.usability.AdviceRehearsal.Arm.*;

/** Offline calibration only. No DB, account, network, personal identifiers or production entry point. */
final class AdviceRehearsal {
    enum Arm { RECORD, GUIDANCE }
    enum Task {
        CACHE(101L, "甲", "Redis", "SQL"),
        COUNTER(203L, "乙", "PLC", "CAD");
        final long id; final String org, skill, otherSkill;
        Task(long id, String org, String skill, String otherSkill) {
            this.id=id; this.org=org; this.skill=skill; this.otherSkill=otherSkill;
        }
    }
    enum State {
        UNAIDED, ASSISTED, SKIPPED,
        // Prior codes may be used only when retention explicitly remains permitted.
        WITHDRAWN_KEEP_PRIOR,
        // Erasure/non-retention: only a synthetic terminal marker, never answer codes.
        WITHDRAWN_ERASE
    }
    enum Misread { NONE, SELF_RATING_IS_CERTIFICATION, PRACTICE_IS_EMPLOYER_REQUIREMENT, UNKNOWN_IS_FAILURE }
    record Assignment(int slot, int order, Task task, Arm arm) {}
    static final List<Assignment> DESIGN = List.of(
            new Assignment(1,1,Task.CACHE,RECORD), new Assignment(1,2,Task.COUNTER,GUIDANCE),
            new Assignment(2,1,Task.CACHE,GUIDANCE), new Assignment(2,2,Task.COUNTER,RECORD),
            new Assignment(3,1,Task.COUNTER,RECORD), new Assignment(3,2,Task.CACHE,GUIDANCE),
            new Assignment(4,1,Task.COUNTER,GUIDANCE), new Assignment(4,2,Task.CACHE,RECORD));

    private static ComparedJob row(long id, String org, long skillId, String skill) {
        var listing = new Listing(id, "研发实习", "合成单位"+org, "广州", null, null,
                EmploymentType.INTERNSHIP, WorkMode.ONSITE, EducationRequirement.ANY, null, null);
        return new ComparedJob(listing, List.of(new SkillCheck(skillId, skill, REQUIRED, 3, 2, Status.BELOW)),false);
    }
    // Same-name neighbour is intentional. Bind by ID, not display name or selected index.
    static String material(Task t, Arm arm) {
        Objects.requireNonNull(arm);
        var target=row(t.id,t.org,t.id,t.skill);
        var neighbour=row(t.id+1,"另",t.id+1,t.otherSkill);
        var comparison=new Comparison(new Profile(true, EducationLevel.BACHELOR, 2028, "广州"),
                List.of(neighbour,target), List.of());
        var records = new StringBuilder("合成比较练习，不是招聘公告。\n");
        for(var job: comparison.jobs()) {
            var s=job.skills().getFirst();
            records.append("%s · %s：站内必需项 %s；站内要求 %s；本人自评 %s。\n".formatted(
                    job.listing().company(),job.listing().title(),s.skillName(),
                    com.dgut.skillmatch.recommendation.SkillTaskGuide.action(s.requiredLevel()),
                    com.dgut.skillmatch.recommendation.SkillTaskGuide.action(s.currentLevel())));
        }
        if (arm==GUIDANCE) {
            records.append("本材料中的练习由平台建议，不是招聘方布置的任务。\n");
            for (var step: IndividualPreparation.fallback(comparison)) {
                var listing=comparison.jobs().stream().filter(j->j.jobId()==step.jobId())
                        .findFirst().orElseThrow().listing();
                records.append("%s：%s %s %s 验收：%s\n".formatted(listing.company(),step.reason(),
                        step.basis(),step.action(),step.proof()));
            }
        }
        return records+"只针对合成单位"+t.org+"回答：先做什么？哪条站内条件支持这个决定？拿什么材料验收？\n";
    }

    // Codes are adjudicated for a particular task. Null = missing/insufficient, NOT unknown ability.
    record Entry(int slot,int order,State state,Task action,Task basis,Task proof,Misread misread) {
        Entry {
            Objects.requireNonNull(state); Objects.requireNonNull(misread);
            if (state!=State.UNAIDED && state!=State.ASSISTED
                    && (action!=null || basis!=null || proof!=null || misread!=Misread.NONE))
                throw new IllegalArgumentException("non-response cannot contain marks");
        }
    }
    record Counts(int assigned,int unaidedSuccess,int assisted,int skipped,
                  int withdrew,int erased,int missing,int misunderstood) {}
    static Map<Arm,Counts> score(List<Entry> entries) {
        var byCell=new HashMap<List<Integer>,Entry>();
        for (var e:entries) {
            var key=List.of(e.slot,e.order);
            if (DESIGN.stream().noneMatch(a->a.slot==e.slot && a.order==e.order) || byCell.putIfAbsent(key,e)!=null)
                throw new IllegalArgumentException("unknown or duplicate response cell");
        }
        // Validate against the designated task order, never the order rows arrive.
        for (var e:byCell.values()) {
            if (e.state==State.WITHDRAWN_KEEP_PRIOR && byCell.containsKey(List.of(e.slot, e.order+1)))
                throw new IllegalArgumentException("response after withdrawal");
            if (e.state==State.WITHDRAWN_ERASE
                    && byCell.values().stream().anyMatch(other -> other.slot==e.slot && other.order!=e.order))
                throw new IllegalArgumentException("erase other responses before scoring");
        }
        var results=new EnumMap<Arm,Counts>(Arm.class);
        for (Arm arm:Arm.values()) {
            int assigned=0,success=0,assisted=0,skipped=0,withdrew=0,erased=0,missing=0,misunderstood=0;
            for (var a:DESIGN) {
                if (a.arm!=arm) continue;
                assigned++;
                var e=byCell.get(List.of(a.slot,a.order));
                if (e==null) { missing++; continue; }
                if (e.state==State.SKIPPED) { skipped++; continue; }
                if (e.state==State.WITHDRAWN_KEEP_PRIOR) { withdrew++; continue; }
                if (e.state==State.WITHDRAWN_ERASE) { erased++; continue; }
                if (e.state==State.ASSISTED) assisted++;
                if (e.misread!=Misread.NONE) misunderstood++;
                if (e.state==State.UNAIDED && e.action==a.task && e.basis==a.task && e.proof==a.task
                        && e.misread==Misread.NONE) success++;
            }
            results.put(arm,new Counts(assigned,success,assisted,skipped,withdrew,erased,missing,misunderstood));
        }
        return Map.copyOf(results);
    }
}
