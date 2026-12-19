package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.service.*;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SKILLMATCH_FX_TEST", matches="1")
class MatchDetailImportanceTest {
    private static <T>T fx(Callable<T> call) throws Exception {
        var f=new FutureTask<>(call);
        try { Platform.startup(f); } catch (IllegalStateException running) { Platform.runLater(f); }
        return f.get(20, TimeUnit.SECONDS);
    }

    private static Map<String,Object> row(String skill, Object importance, int level) {
        Map<String,Object> m=new LinkedHashMap<>(Map.of("skill",skill,"level",level,"requiredLevel",3,
                "gap",3-level,"weight",1,"coverage","0%"));
        if (importance!=null) m.put("importance",importance);
        return m;
    }

    @Test void studentCanDistinguishRequiredPreferredAndUnclassifiedHistoricalRowsInBothTables() throws Exception {
        String strengths=JsonUtils.toJson(List.of(row("制图","PREFERRED",3),row("检验","REQUIRED",4),
                row("旧技能",null,3)));
        String gaps=JsonUtils.toJson(List.of(row("数据库","REQUIRED",2),row("实践","PREFERRED",0),
                row("未知编码","optional",1)));
        var detail=new MatchDetail(7,"合成岗位","","",null,BigDecimal.ONE,BigDecimal.ONE,MatchLevel.LOW,
                strengths,gaps,"{}");
        var stage = open(detail);
        try {
            var displayed = awaitRows(stage, 6);
            assertAll(
                ()->assertTrue(displayed.get("制图").contains("优先 · 3 级"), displayed::toString),
                ()->assertTrue(displayed.get("检验").contains("必需 · 3 级")),
                ()->assertTrue(displayed.get("数据库").contains("必需 · 3 级")),
                ()->assertTrue(displayed.get("实践").containsAll(List.of("优先 · 3 级","未填","待核对"))),
                ()->assertTrue(displayed.get("旧技能").contains("未区分 · 3 级")),
                ()->assertTrue(displayed.get("未知编码").contains("未区分 · 3 级")));
        } finally { close(stage); }
    }

    @Test void engineSnapshotShowsReportedRatingButNeverAnUnfilledZero() throws Exception {
        var time = LocalDateTime.of(2026, 1, 1, 0, 0);
        var job = new Job(7, "合成岗位", 1, "合成组织", "东莞", 4000, 6000,
                EducationRequirement.BACHELOR, null, null, "", "", EmploymentType.INTERNSHIP,
                WorkMode.ONSITE, JobStatus.PUBLISHED, "SEED", time);
        var profile = new StudentProfile(new Student(1, 5, "S", "合成学生", null, "2024",
                EducationLevel.BACHELOR, 2028, "", true), null,
                List.of(new StudentSkill(1, 30, 2, ""), new StudentSkill(1, 31, 5, "")),
                List.of(), List.of(), List.of(), null);
        var match = MatchEngine.compute(9, 1, profile, new JobRequirement(job, "合成", List.of(
                new JobSkill(7, 29, "换版", RequirementType.PREFERRED, 3, BigDecimal.ONE),
                new JobSkill(7, 30, "核对", RequirementType.REQUIRED, 3, BigDecimal.ONE),
                new JobSkill(7, 31, "量测", RequirementType.REQUIRED, 3, BigDecimal.ONE)), List.of()));
        var detail = new MatchDetail(7, "当前已更名岗位", "", "", null, match.totalScore(),
                match.confidence(), match.matchLevel(), match.strengthsJson(), match.gapsJson(),
                match.explanationJson());
        var stage = open(detail);
        try {
            var rows = awaitRows(stage, 3);
            var synopsis = fx(() -> skillSynopsis(stage));
            assertAll(
                () -> assertTrue(synopsis.contains("换版(优先，目标 3,自评未填)"), synopsis),
                () -> assertTrue(synopsis.contains("核对(必需，目标 3,现 2)"), synopsis),
                () -> assertTrue(synopsis.contains("量测(必需，现 5/目标 3)"), synopsis),
                () -> assertFalse(synopsis.contains("现 0"), synopsis),
                () -> assertTrue(rows.get("换版").containsAll(List.of("优先 · 3 级", "未填", "待核对"))),
                () -> assertTrue(rows.get("核对").containsAll(List.of("必需 · 3 级", "2 级"))));
        } finally { close(stage); }
    }

    @Test void oldClassicSnapshotKeepsAggregatesTablesAndRatedOnlySynopsis() throws Exception {
        var strengths = JsonUtils.toJson(List.of(row("旧优势", null, 4)));
        String aggregate = "必需技能覆盖率 20.0%,优先技能覆盖率 50.0%";
        String filledSynopsis = aggregate + "。优势:旧优势(现 4/需 3)、差距:旧缺口(需 3,现 2)";
        String ambiguousSynopsis = filledSynopsis + "、旧未评(需 3,现 0)";
        for (boolean hasUnrated : List.of(false, true)) {
            var gaps = new ArrayList<>(List.of(row("旧缺口", null, 2)));
            if (hasUnrated) gaps.add(row("旧未评", null, 0));
            String saved = JsonUtils.toJson(Map.of("skill", hasUnrated ? ambiguousSynopsis : filledSynopsis));
            var detail = new MatchDetail(7, "已变化的岗位标题", "", "", null, BigDecimal.ONE,
                    BigDecimal.ONE, MatchLevel.LOW, strengths, JsonUtils.toJson(gaps), saved);
            var stage = open(detail);
            try {
                var displayed = awaitRows(stage, hasUnrated ? 3 : 2);
                var synopsis = fx(() -> skillSynopsis(stage));
                assertTrue(displayed.get("旧缺口").containsAll(List.of("未区分 · 3 级", "2 级")));
                assertEquals(saved, detail.explanationJson());
                if (hasUnrated) {
                    assertTrue(synopsis.startsWith(aggregate), synopsis);
                    assertFalse(synopsis.contains("现 0"), synopsis);
                    assertTrue(displayed.get("旧未评").containsAll(List.of("未区分 · 3 级", "未填", "待核对")));
                } else {
                    assertEquals(filledSynopsis, synopsis);
                }
            } finally { close(stage); }
        }
    }

    @Test void canonicalLegacyProseRequiresAllSavedSkillsAndTheirActualRatings() throws Exception {
        String aggregate = "必需技能覆盖率 40%,优先技能覆盖率 100.0%";
        String strongOnly = "。优势:原技能(现 4/需 3)";
        var unrated = row("显式未填", "PREFERRED", 0);
        unrated.put("selfRated", false);
        record Fixture(String optional, List<Map<String,Object>> strengths, List<Map<String,Object>> gaps,
                       String name, String recorded) {}
        for (var sample : List.of(
                new Fixture(strongOnly + "、差距:没有保存的技能(需 3,现 0)",
                        List.of(row("原技能", null, 4)), List.of(), "原技能", "4 级"),
                new Fixture("差距:分数矛盾(需 3,现 0)", List.of(),
                        List.of(row("分数矛盾", null, 2)), "分数矛盾", "2 级"),
                new Fixture("差距:显式未填(需 3,现 0)", List.of(),
                        List.of(unrated), "显式未填", "未填"))) {
            String original = JsonUtils.toJson(Map.of("skill", aggregate + sample.optional()));
            var detail = new MatchDetail(7, "合成旧岗位", "", "", null, BigDecimal.ONE,
                    BigDecimal.ONE, MatchLevel.LOW, JsonUtils.toJson(sample.strengths()),
                    JsonUtils.toJson(sample.gaps()), original);
            var stage = open(detail);
            try {
                var rows = awaitRows(stage, 1);
                String shown = fx(() -> skillSynopsis(stage));
                assertEquals(aggregate + "。历史自评请查看技能明细；未填不等于 0 级。", shown);
                assertTrue(rows.get(sample.name()).contains(sample.recorded()));
                assertEquals(original, detail.explanationJson());
                assertTrue(fx(() -> stage.getScene().getWidth() <= 630));
            } finally { close(stage); }
        }
    }

    private static Stage open(MatchDetail detail) throws Exception {
        var ctx=mock(AppContext.class); var nav=mock(Navigator.class);
        var svc=mock(RecommendationService.class); var interest=mock(JobInterestService.class);
        var session=new Session(5,"student",Role.STUDENT,"合成学生");
        when(ctx.navigator()).thenReturn(nav);when(nav.isCurrent(any())).thenReturn(true);
        when(ctx.recommendationService()).thenReturn(svc);when(ctx.interestService()).thenReturn(interest);
        when(svc.getMatchSnapshot(session,9,7)).thenReturn(
                new RecommendationService.MatchSnapshot(detail,LocalDateTime.of(2026,1,1,0,0)));
        when(interest.getInterestState(session,7)).thenReturn(new JobInterestService.InterestState(false,false));
        return fx(()->{Platform.setImplicitExit(false);var sm=new SessionManager();sm.login(session);
            var page=new MatchDetailPage(ctx,sm,9,7);page.build();var s=new Stage();s.setScene(new Scene(page,625,620));
            s.show();page.refresh();((Button)page.lookup("#match-expand")).fire();return s;});
    }

    private static String skillSynopsis(Stage stage) {
        return stage.getScene().getRoot().lookupAll(".label").stream()
                .filter(Label.class::isInstance).map(Label.class::cast).map(Label::getText)
                .filter(s -> s != null && s.startsWith("必需技能覆盖率 ")).findFirst().orElseThrow();
    }

    private static Map<String,List<String>> awaitRows(Stage stage, int count) throws Exception {
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        do {
            var cells = fx(() -> {
                var root = stage.getScene().getRoot();
                assertTrue(root.lookup("#match-calculation").isVisible());
                Map<String,List<String>> out = new HashMap<>();
                for (var n : root.lookupAll(".table-view")) if (n instanceof TableView<?> table) {
                    for (int i = 0; i < table.getItems().size(); i++) {
                        var v = new ArrayList<String>();
                        for (var column : table.getColumns()) v.add(String.valueOf(column.getCellData(i)));
                        out.put(v.getFirst(), v);
                    }
                }
                return out;
            });
            if (cells.size() == count) return cells;
            Thread.sleep(20);
        } while (System.nanoTime() < end);
        return fail("未加载预期的 " + count + " 条技能快照");
    }

    private static void close(Stage stage) throws Exception {
        fx(() -> {stage.close(); return null;});
    }
}
