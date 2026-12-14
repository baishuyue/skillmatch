package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.ActionGuidance.Plan;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

/** Job previews show generic examples; personal guidance is gated by the original snapshot. */
final class SkillTaskPanel extends VBox {
    record Item(String name, int target, String status, String nextStep) {}

    private final Label status = line("task-status", "task-focus");
    private final Label work = line("task-example", "task-work");
    private final Label proof = line("task-proof", "task-proof");
    private final Label check = line("task-check", "task-proof");
    private final VBox card = new VBox(4, status, work, proof);
    private final FlowPane options = new FlowPane(7, 6);
    private final ToggleGroup group = new ToggleGroup();

    private SkillTaskPanel() {
        super(7);
        setMinWidth(0);
        getStylesheets().add(SkillTaskPanel.class.getResource("/css/skill-tasks.css").toExternalForm());
        options.setMinWidth(0);
        options.setPrefWrapLength(300);
        options.setMinHeight(Region.USE_PREF_SIZE);
        options.setId("task-options");
        card.getStyleClass().add("task-card");
        card.setMinWidth(0);
        group.selectedToggleProperty().addListener((obs, old, selected) -> {
            if (selected == null) group.selectToggle(old);
        });
    }

    SkillTaskPanel(List<Item> items, Item initial) {
        this();
        for (Item item : items) {
            addOption(item.name() + "  " + item.status(), item.equals(initial), () -> {
                var task = SkillTaskGuide.of(item.name(), item.target());
                status.setText(item.name() + "  /  " + item.nextStep());
                work.setText("试着做  ·  " + task.work());
                proof.setText("拿什么证明  ·  " + task.proof());
            });
        }
        getChildren().setAll(options, card, note("点击技能切换。练习与作品示例由 SkillMatch 编写，不是用人单位指定的考题。"));
    }

    SkillTaskPanel(RequirementAudit audit, Plan primary) {
        this();
        card.getChildren().add(check);
        if (primary.focus() == null) {
            // No simultaneous training instructions while a non-skill condition is unresolved.
            card.getChildren().remove(status);
            display(primary);
            getChildren().add(card);
            return;
        }
        for (Skill skill : audit.required()) {
            String state = skill.level() == null ? "未填" : skill.met() ? "自评已达" : "待练";
            addOption(skill.name() + "  " + state, skill.equals(primary.focus()),
                    () -> display(ActionGuidance.inspect(audit, skill)));
        }
        getChildren().setAll(options, card, note("切换技能只查看该项。任务和作品示例来自 SkillMatch，不是招聘方指定考题。"));
    }

    private void display(Plan plan) {
        status.setText(plan.reason());
        work.setText("怎么做  ·  " + plan.next());
        proof.setText("看什么  ·  " + plan.evidence());
        check.setText("怎么核对  ·  " + plan.check());
    }

    private void addOption(String text, boolean initial, Runnable select) {
        var option = new ToggleButton(text);
        option.getStyleClass().add("task-ticket");
        option.setAccessibleText(text + "，查看参考");
        option.setToggleGroup(group);
        option.setWrapText(true);
        option.setMaxWidth(325);
        option.setMinHeight(Region.USE_PREF_SIZE);
        option.selectedProperty().addListener((obs, old, selected) -> {
            if (selected) select.run();
        });
        options.getChildren().add(option);
        if (initial && group.getSelectedToggle() == null) option.setSelected(true);
    }

    private static Label note(String value) {
        var label = line(null, "task-note");
        label.setText(value);
        return label;
    }

    private static Label line(String id, String style) {
        var label = new Label();
        label.setId(id);
        label.getStyleClass().add(style);
        label.setMinWidth(0);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }
}
