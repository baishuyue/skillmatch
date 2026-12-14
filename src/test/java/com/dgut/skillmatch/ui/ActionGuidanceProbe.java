package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Label;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.stream.Collectors;

import static com.dgut.skillmatch.recommendation.RequirementAudit.Status.*;

/** Standalone JavaFX probe: same source runs against both G1 and 85eca7f, not a database or ranking test. */
public final class ActionGuidanceProbe {
    private static final Check NONE = new Check("不限", UNLISTED);
    private final RequirementsReport report = new RequirementsReport();
    private int passed;

    public static void main(String[] args) throws Exception {
        var test = new FutureTask<>(() -> new ActionGuidanceProbe().run());
        Platform.startup(test);
        try {
            int passed = test.get();
            if (passed != 8 && !List.of(args).contains("--observe")) throw new AssertionError(passed + "/8");
        } finally {
            Platform.exit();
        }
    }

    private int run() {
        new Scene(report, 640, 800);
        var gap = redis(2);
        var unknown = redis(null);
        String a = show(new Check("本科及以上", CONFLICT), NONE, unknown);
        record("A", a.contains("学历") && a.contains("本科及以上") && noPractice(a));
        String b = show(NONE, new Check("自动化", VERIFY), gap);
        record("B", b.contains("相近专业") && !b.contains("不合格") && noPractice(b));
        String c = show(NONE, NONE);
        record("C", c.contains("原文") && noPractice(c));
        String d = show(NONE, NONE, new Skill(8, "Java", 3, 2, BigDecimal.valueOf(3)), unknown);
        record("D", selected("Redis") && (d.contains("回想") || d.contains("回看")) && d.contains("留空")
                && !d.contains("试着做") && !d.contains("单项试算"));
        String e = show(NONE, NONE, gap);
        record("E", e.contains("跟着做") && e.contains("独立完成") && e.contains("缓存")
                && e.contains("日志") && e.contains("下架"));
        String f = show(NONE, NONE, redis(3));
        record("F", f.contains("作品") && f.contains("自评") && f.contains("非能力认证")
                && !f.contains("试着做") && !f.contains("先练"));
        show(NONE, NONE, new Skill(8, "Java", 3, 2, BigDecimal.ONE), gap);
        record("G", selected("Redis"));
        report.show(detail(66, NONE, NONE, gap));
        record("H", !report.isVisible() && report.getChildren().isEmpty());
        System.out.println("G1 JavaFX controlled probes: " + passed + "/8");
        return passed;
    }

    private static Skill redis(Integer level) {
        return new Skill(2, "Redis", 3, level, BigDecimal.ONE);
    }

    private boolean selected(String name) {
        return report.lookup("#task-status") instanceof Label label && label.getText().contains(name);
    }

    private boolean noPractice(String text) {
        return report.lookup("#task-options") == null && !text.contains("试着做");
    }

    private void record(String name, boolean pass) {
        if (pass) passed++;
        System.out.println(name + (pass ? " PASS" : " FAIL"));
    }

    private String show(Check education, Check major, Skill... skills) {
        report.show(detail(7, education, major, skills));
        report.applyCss();
        report.layout();
        return report.lookupAll(".label").stream().filter(node -> node instanceof Label && node.isVisible())
                .map(node -> ((Label) node).getText()).collect(Collectors.joining(" "));
    }

    private static MatchDetail detail(long job, Check education, Check major, Skill... skills) {
        var audit = new RequirementAudit("Q1", job, education, NONE, major, List.of(skills));
        var json = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion", "3.0", "requirements", audit)));
        return new MatchDetail(7, "", "", "", null, BigDecimal.TEN, null, null,
                "[]", "[]", json, MatchInsights.fromExplanation(json));
    }
}
