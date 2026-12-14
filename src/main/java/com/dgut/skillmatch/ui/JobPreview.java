package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.service.JobService.JobDetail;
import com.dgut.skillmatch.ui.component.DepartureArt;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;

/** 宽屏岗位票。只显示所选岗位的真实要求，不读取画像、推断匹配分或产生投递。 */
final class JobPreview extends VBox {
    private final VBox body = new VBox(7);
    private final Label number = text("", "preview-stamp");

    JobPreview() {
        setId("jobs-preview");
        getStyleClass().add("jobs-preview");
        setMinWidth(295);
        setMaxWidth(350);
        setPrefWidth(324);
        setMaxHeight(Region.USE_PREF_SIZE);
        var art = new DepartureArt();
        art.setMinHeight(120);
        art.setMaxHeight(120);
        StackPane cover = new StackPane(art, number);
        cover.setAlignment(Pos.BOTTOM_RIGHT);
        number.setMaxWidth(Region.USE_PREF_SIZE);
        body.getStyleClass().add("preview-body");
        getChildren().addAll(cover, body);
    }

    void select(JobSummary job, int position) {
        number.setText(job.sourceLabel() + "  /  " + String.format("%02d", position));
        body.getChildren().setAll(text(job.title(), "preview-name"),
                text(job.companyName() + " · " + job.city(), "preview-company"));
        message("正在读取岗位要求…");
    }

    void message(String message) {
        body.getChildren().remove(2, body.getChildren().size());
        body.getChildren().add(text(message, "preview-copy"));
    }

    void display(JobDetail detail) {
        body.getChildren().remove(2, body.getChildren().size());
        var job = detail.job();
        body.getChildren().add(text("学历要求：" + job.educationRequirement().label(), "preview-education"));
        skills(detail.skills(), RequirementType.REQUIRED, "必需技能", "preview-required");
        skills(detail.skills(), RequirementType.PREFERRED, "优先技能", "preview-preferred");
        if (!detail.skills().isEmpty()) {
            body.getChildren().add(text("技能标注是站内自查提示，查看详情可切换练习示例。", "preview-copy"));
        }
        String description = job.responsibilities();
        if (description == null || description.isBlank()) description = job.description();
        if (description != null && !description.isBlank()) {
            String brief = description.strip().replaceAll("\\s+", " ");
            if (brief.codePointCount(0, brief.length()) > 68) {
                brief = brief.substring(0, brief.offsetByCodePoints(0, 68)) + "…";
            }
            body.getChildren().add(text(brief, "preview-copy"));
        }
    }

    private void skills(List<JobSkill> skills, RequirementType type, String title, String style) {
        List<JobSkill> group = skills.stream().filter(skill -> skill.importance() == type).toList();
        if (group.isEmpty()) return;
        body.getChildren().add(text(title, "preview-caption"));
        FlowPane tags = new FlowPane(5, 5);
        tags.setPrefWrapLength(240);
        tags.setMinHeight(Region.USE_PREF_SIZE);
        for (JobSkill skill : group.stream().limit(5).toList()) {
            Label tag = text(skill.skillName() + "  ·  " + SkillTaskGuide.action(skill.minLevel()), style);
            tag.setPrefWidth(Region.USE_COMPUTED_SIZE);
            tag.setMaxWidth(250);
            tags.getChildren().add(tag);
        }
        if (group.size() > 5) tags.getChildren().add(new Label("另 " + (group.size() - 5) + " 项"));
        body.getChildren().add(tags);
    }

    private static Label text(String value, String style) {
        Label label = new Label(value);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }
}
