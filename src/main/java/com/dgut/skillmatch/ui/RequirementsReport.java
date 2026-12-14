package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.recommendation.ActionGuidance;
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
        show(detail, null);
    }

    void show(MatchDetail detail, java.time.LocalDateTime createdAt) {
        clear();
        RequirementAudit.read(detail).ifPresent(audit -> {
            var plan = ActionGuidance.plan(audit);
            var kind = line(plan.kind().label() + (plan.focus() == null ? "" : "  ·  " + plan.focus().name()), "card-title");
            kind.setId("action-kind");
            kind.setUserData(plan.kind());
            var reason = line(priority(plan), "ai-summary");
            reason.setId("action-reason");
            var source = line("依据：" + (createdAt == null ? "推荐时" : UI.dateTime(createdAt))
                    + " 的岗位条件与档案自评，非能力认证。加分项和求职偏好不作资格门槛。", "muted");
            source.setId("action-source");
            getChildren().addAll(kind, reason, new SkillTaskPanel(audit, plan),
                    line(summary(audit), "ai-summary"),
                    line("学历  ·  " + describe(audit.education())
                            + "     毕业年份  ·  " + describe(audit.graduation()), "muted"),
                    line("专业  ·  " + describe(audit.major()), "muted"), source);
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

    private static String priority(ActionGuidance.Plan plan) {
        return switch (plan.kind()) {
            case VERIFY_SKILL -> "先核对未填的必需项，再判断要不要练。未填不代表不会。";
            case PRACTICE -> "先看自评低于目标、岗位权重最高的必需项。练习从自评的下一步开始。";
            case PORTFOLIO -> "必需技能自评均已达到参考目标，先为权重最高的一项准备作品。";
            default -> plan.reason();
        };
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
            case DOCUMENTED -> "档案与所列条件对上";
            case REVIEW -> "还需核对";
            case CONFLICT -> "学历或毕业年份不符";
        };
        return status + (audit.required().isEmpty() ? "  ·  未列必需技能"
                : "  ·  必需技能自评达到 " + audit.metCount() + "/" + audit.required().size()
                + " 项，低于目标 " + (audit.required().size() - audit.metCount() - audit.unknownCount())
                + " 项，未填 " + audit.unknownCount() + " 项");
    }

}
