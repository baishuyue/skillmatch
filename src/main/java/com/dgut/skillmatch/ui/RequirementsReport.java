package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.recommendation.RequirementGuidance;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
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
            getChildren().addAll(line(summary(audit), "card-title"),
                    line(RequirementGuidance.advice(audit) + RequirementGuidance.scenario(detail, audit), "ai-summary"),
                    line("学历  ·  " + describe(audit.education())
                            + "     毕业年份  ·  " + describe(audit.graduation()), "muted"),
                    line("专业  ·  " + describe(audit.major()), "muted"));
            if (!audit.required().isEmpty()) {
                getChildren().add(line(audit.required().stream().map(RequirementsReport::describe)
                        .collect(Collectors.joining("\n")), "ai-summary"));
            }
            getChildren().add(line("依据：生成时的岗位要求、个人档案与技能自评。仅核对列出的条件，"
                    + "不核验真实水平，不代表录用概率。投递前请查看最新岗位说明。", "muted"));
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
