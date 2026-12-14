package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.recommendation.RequirementGuidance;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import java.util.stream.Collectors;

/** 一次推荐的证据说明；所有数字来自同一行只读快照，无另一次资料查询。 */
final class RequirementsReport extends VBox {
    RequirementsReport() {
        getStyleClass().add("card");
        setSpacing(8);
        setId("requirementsReport");
        clear();
    }

    void clear() {
        getChildren().clear();
        setManaged(false);
        setVisible(false);
    }

    void show(MatchDetail detail) {
        clear();
        RequirementAudit.read(detail).ifPresent(audit -> {
            getChildren().add(line(summary(audit), "card-title"));
            String priority = SkillTaskGuide.priority(audit);
            if (!priority.isEmpty()) getChildren().add(line(priority, "ai-summary"));
            SkillTaskGuide.first(audit).ifPresent(first -> {
                var items = audit.required().stream().map(RequirementsReport::item).toList();
                getChildren().add(new SkillTaskPanel(items, item(first)));
            });
            getChildren().addAll(line("学历  ·  " + describe(audit.education())
                            + "     毕业年份  ·  " + describe(audit.graduation()), "muted"),
                    line("专业  ·  " + describe(audit.major()), "muted"),
                    line("依据：推荐时的岗位与个人自评，非能力认证。投递前请核实最新要求。", "muted"));
            if (!audit.required().isEmpty()) {
                String raw = audit.required().stream().map(RequirementsReport::describe)
                        .collect(Collectors.joining("\n"));
                String trial = RequirementGuidance.scenario(detail, audit).strip();
                if (!trial.isEmpty()) raw += "\n" + SkillTaskGuide.first(audit).orElseThrow().name() + " · " + trial;
                var numbers = line(raw, "ai-summary");
                numbers.setVisible(false);
                numbers.managedProperty().bind(numbers.visibleProperty());
                numbers.setId("requirement-numbers");
                Button more = new Button("查看原始等级与权重");
                more.setId("requirement-expand");
                more.getStyleClass().add("link-button");
                more.setOnAction(event -> {
                    numbers.setVisible(!numbers.isVisible());
                    more.setText(numbers.isVisible() ? "收起原始等级与权重" : "查看原始等级与权重");
                });
                getChildren().addAll(more, numbers);
            }
            setManaged(true);
            setVisible(true);
        });
    }

    private static Label line(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        label.setMinHeight(USE_PREF_SIZE);
        return label;
    }

    private static String describe(Check check) {
        return check.requirement() + switch (check.status()) {
            case MET -> "（符合）";
            case CONFLICT -> "（与档案不符）";
            case VERIFY -> "（待核对）";
            case UNLISTED -> "";
        };
    }

    private static SkillTaskPanel.Item item(Skill skill) {
        String goal = SkillTaskGuide.action(skill.target());
        if (skill.level() == null) return new SkillTaskPanel.Item(skill.name(), skill.target(),
                "未填", "先对照「" + goal + "」回想做过的事，不确定可以留空");
        String next = skill.met() ? "自评已符合，准备一份「" + goal + "」的作品"
                : "我的自评：" + SkillTaskGuide.action(skill.level()) + "   →   练习目标：" + goal;
        return new SkillTaskPanel.Item(skill.name(), skill.target(), skill.met() ? "已符合" : "待练", next);
    }

    private static String describe(Skill skill) {
        String result = skill.level() == null ? "未填自评"
                : "自评 " + skill.level() + " 级，" + (skill.met() ? "已达到"
                        : "还差 " + (skill.target() - skill.level()) + " 级");
        return skill.name() + "  ·  需 " + skill.target() + " 级，" + result
                + "    岗位权重 " + skill.weight().stripTrailingZeros().toPlainString();
    }

    static String shortLabel(RequirementAudit audit) {
        String label = switch (audit.tier()) {
            case DOCUMENTED -> "已对上";
            case REVIEW -> "待核对";
            case CONFLICT -> "有冲突";
        };
        return audit.required().isEmpty() ? label : label + " " + audit.metCount() + "/" + audit.required().size();
    }

    static String summary(RequirementAudit audit) {
        String status = switch (audit.tier()) {
            case DOCUMENTED -> "所列条件已对上";
            case REVIEW -> "还需核对";
            case CONFLICT -> "学历或毕业年份不符";
        };
        return status + (audit.required().isEmpty() ? "  ·  未列必需技能"
                : "  ·  必需技能自评达到 " + audit.metCount() + "/" + audit.required().size()
                + " 项，未填 " + audit.unknownCount() + " 项");
    }

}
