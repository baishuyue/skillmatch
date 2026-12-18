package com.dgut.skillmatch.usability;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static com.dgut.skillmatch.usability.AdviceRehearsal.*;
import static com.dgut.skillmatch.usability.AdviceRehearsal.Arm.*;
import static com.dgut.skillmatch.usability.AdviceRehearsal.Misread.*;
import static com.dgut.skillmatch.usability.AdviceRehearsal.State.*;
import static com.dgut.skillmatch.usability.AdviceRehearsal.Task.*;
import static org.junit.jupiter.api.Assertions.*;

class AdviceRehearsalTest {
    @Test void designBalancesTaskConditionAndOrderWithoutCountingOnePersonTwicePerArm() {
        assertEquals(8, DESIGN.size());
        for (Arm arm:Arm.values()) {
            var slots=new HashSet<Integer>();
            for(var a:DESIGN) if(a.arm()==arm) assertTrue(slots.add(a.slot()));
            assertEquals(4,slots.size());
            for(Task task:Task.values()) for(int order:List.of(1,2)) {
                assertEquals(1,DESIGN.stream().filter(a->a.arm()==arm && a.task()==task && a.order()==order).count());
            }
        }
        for(int slot:List.of(1,2,3,4)) {
            assertEquals(2,DESIGN.stream().filter(a->a.slot()==slot).map(Assignment::task).distinct().count());
            assertEquals(2,DESIGN.stream().filter(a->a.slot()==slot).map(Assignment::order).distinct().count());
        }
    }

    @Test void exportsOnlySyntheticMaterialsBuiltFromTheRealAdviceMethod() throws Exception {
        Path out=Files.createDirectories(Path.of("target","synthetic-advice-rehearsal"));
        for(var task: Task.values()) {
            var record=material(task,RECORD);
            var guided=material(task,GUIDANCE);
            for(String card: List.of(record,guided)) {
                assertTrue(card.contains("不是招聘公告"));
                assertTrue(card.contains("合成单位"+task.org+" · 研发实习：站内必需项 "+task.skill));
                assertTrue(card.contains("合成单位另 · 研发实习：站内必需项 "+task.otherSkill));
                assertTrue(card.endsWith("只针对合成单位"+task.org+"回答：先做什么？哪条站内条件支持这个决定？拿什么材料验收？\n"));
            }
            String action=task==CACHE?"给岗位查询加缓存":"按模拟传感器信号统计工件数量";
            String proof=task==CACHE?"下架后查不到旧岗位":"持续为高的信号只计一次";
            assertFalse(record.contains(action));
            var roleLine=guided.lines().filter(l->l.startsWith("合成单位"+task.org+"：")).findFirst().orElseThrow();
            assertTrue(roleLine.contains(action)); assertTrue(roleLine.contains(proof));
            assertTrue(roleLine.contains("你填写的技能自评"));
            for(var arm: Arm.values()) Files.writeString(out.resolve(task+"-"+arm+".txt"),material(task,arm));
        }
    }

    @Test void countsAssignedSlotsEvenAfterAssistanceWithdrawalMissingOrWrongJob() {
        var coded=List.of(
                new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,NONE),
                new Entry(1,2,ASSISTED,COUNTER,COUNTER,COUNTER,NONE),
                new Entry(2,1,UNAIDED,CACHE,COUNTER,CACHE,NONE),
                marker(2,2,WITHDRAWN_KEEP_PRIOR),
                new Entry(3,1,UNAIDED,COUNTER,COUNTER,null,NONE),
                new Entry(3,2,UNAIDED,CACHE,CACHE,CACHE,SELF_RATING_IS_CERTIFICATION),
                new Entry(4,1,UNAIDED,COUNTER,COUNTER,COUNTER,NONE));
        var counts=score(coded);
        assertEquals(new Counts(4,1,0,0,1,0,1,0),counts.get(RECORD));
        assertEquals(new Counts(4,1,1,0,0,0,0,1),counts.get(GUIDANCE));
        assertEquals(new Counts(4,0,0,0,0,0,4,0),score(List.of()).get(RECORD));
    }

    @Test void rejectsPartialCrossRoleOrMisattributedEvidenceIndependently() {
        for(var fault:List.of(
                new Entry(1,1,UNAIDED,null,CACHE,CACHE,NONE),
                new Entry(1,1,UNAIDED,CACHE,null,CACHE,NONE),
                new Entry(1,1,UNAIDED,CACHE,CACHE,null,NONE),
                new Entry(1,1,UNAIDED,COUNTER,CACHE,CACHE,NONE),
                new Entry(1,1,UNAIDED,CACHE,COUNTER,CACHE,NONE),
                new Entry(1,1,UNAIDED,CACHE,CACHE,COUNTER,NONE),
                new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,PRACTICE_IS_EMPLOYER_REQUIREMENT),
                new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,UNKNOWN_IS_FAILURE))) {
            assertEquals(0,score(List.of(fault)).get(RECORD).unaidedSuccess());
        }
    }

    @Test void refusesAmbiguousAssignmentsOrWithdrawalsWithRatings() {
        var e=new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,NONE);
        assertThrows(IllegalArgumentException.class,()->score(List.of(e,e)));
        assertThrows(IllegalArgumentException.class,()->score(List.of(new Entry(5,1,UNAIDED,null,null,null,NONE))));
        assertThrows(IllegalArgumentException.class,()->score(List.of(new Entry(1,3,UNAIDED,null,null,null,NONE))));
        for (var state:List.of(SKIPPED,WITHDRAWN_KEEP_PRIOR,WITHDRAWN_ERASE)) {
            assertThrows(IllegalArgumentException.class,()->new Entry(1,1,state,CACHE,null,null,NONE));
            assertThrows(IllegalArgumentException.class,()->new Entry(1,1,state,null,null,null,UNKNOWN_IS_FAILURE));
        }
    }

    private static Entry marker(int slot, int order, State state) {
        return new Entry(slot,order,state,null,null,null,NONE);
    }

    @Test void rejectsAnyLaterEntryAfterWithdrawalRegardlessOfArrivalOrder() {
        for(var exit:List.of(WITHDRAWN_KEEP_PRIOR,WITHDRAWN_ERASE)) {
            for(int slot:List.of(1,2,3,4)) {
                var first=marker(slot,1,exit);
                var second=DESIGN.stream().filter(a->a.slot()==slot && a.order()==2).findFirst().orElseThrow();
                var t=second.task();
                var later=List.of(new Entry(slot,2,UNAIDED,t,t,t,NONE), new Entry(slot,2,ASSISTED,t,t,t,NONE),
                        marker(slot,2,SKIPPED),marker(slot,2,WITHDRAWN_KEEP_PRIOR),marker(slot,2,WITHDRAWN_ERASE));
                for(var entry:later) {
                    assertThrows(IllegalArgumentException.class,()->score(List.of(first,entry)));
                    assertThrows(IllegalArgumentException.class,()->score(List.of(entry,first)));
                }
            }
        }
    }

    @Test void withdrawalLeavesLaterUnstartedAssignmentInItsArmDenominator() {
        var early=score(List.of(marker(1,1,WITHDRAWN_KEEP_PRIOR)));
        assertEquals(new Counts(4,0,0,0,1,0,3,0),early.get(RECORD));
        assertEquals(new Counts(4,0,0,0,0,0,4,0),early.get(GUIDANCE));
        var reversedArms=score(List.of(marker(2,1,WITHDRAWN_KEEP_PRIOR)));
        assertEquals(4,reversedArms.get(RECORD).missing());
        assertEquals(1,reversedArms.get(GUIDANCE).withdrew());
    }

    @Test void skippedTaskDoesNotEndParticipationAndExplicitRetentionKeepsEarlierAnswer() {
        var skipped=marker(1,1,SKIPPED);
        var next=new Entry(1,2,UNAIDED,COUNTER,COUNTER,COUNTER,NONE);
        var skipThenAnswer=score(List.of(next,skipped));
        assertEquals(new Counts(4,0,0,1,0,0,3,0),skipThenAnswer.get(RECORD));
        assertEquals(new Counts(4,1,0,0,0,0,3,0),skipThenAnswer.get(GUIDANCE));
        var first=new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,NONE);
        var retained=marker(1,2,WITHDRAWN_KEEP_PRIOR);
        var result=score(List.of(retained,first));
        assertEquals(result,score(List.of(first,retained)));
        assertEquals(new Counts(4,1,0,0,0,0,3,0),result.get(RECORD));
        assertEquals(new Counts(4,0,0,0,1,0,3,0),result.get(GUIDANCE));
    }

    @Test void erasureRefusesPriorCodesAndScoresOnlyAnAnonymousSyntheticMarker() {
        var erase=marker(1,2,WITHDRAWN_ERASE);
        for(var earlier:List.of(new Entry(1,1,UNAIDED,CACHE,CACHE,CACHE,NONE),
                new Entry(1,1,ASSISTED,CACHE,CACHE,CACHE,UNKNOWN_IS_FAILURE),marker(1,1,SKIPPED))) {
            assertThrows(IllegalArgumentException.class,()->score(List.of(earlier,erase)));
            assertThrows(IllegalArgumentException.class,()->score(List.of(erase,earlier)));
        }
        // Scores for a different slot still count; erasure cannot populate any score on slot 1.
        var unaffected=new Entry(2,1,UNAIDED,CACHE,CACHE,CACHE,NONE);
        var result=score(List.of(erase,unaffected));
        assertEquals(result,score(List.of(unaffected,erase)));
        assertEquals(new Counts(4,0,0,0,0,0,4,0),result.get(RECORD));
        assertEquals(new Counts(4,1,0,0,0,1,2,0),result.get(GUIDANCE));
    }
}
