package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;

/** Only the selected practice example is expanded; no profile or job changes. */
final class SkillTaskPanel extends VBox {
    record Item(String name, int target, String status, String nextStep) {}

    SkillTaskPanel(List<Item> items, Item initial) {
        super(7);
        setMinWidth(0);
        getStylesheets().add(SkillTaskPanel.class.getResource("/css/skill-tasks.css").toExternalForm());
        FlowPane options = new FlowPane(7, 6);
        options.setMinWidth(0);
        options.setPrefWrapLength(300);
        options.setMinHeight(Region.USE_PREF_SIZE);
        options.setId("task-options");
        var group = new ToggleGroup();
        Label status = line("", "task-focus");
        status.setId("task-status");
        Label work = line("", "task-work");
        work.setId("task-example");
        Label proof = line("", "task-proof");
        proof.setId("task-proof");
        VBox card = new VBox(4, status, work, proof);
        card.getStyleClass().add("task-card");
        card.setMinWidth(0);
        group.selectedToggleProperty().addListener((obs, old, selected) -> {
            if (selected == null) {
                group.selectToggle(old);
                return;
            }
            var item = (Item) selected.getUserData();
            var task = SkillTaskGuide.of(item.name(), item.target());
            status.setText(item.name() + "  /  " + item.nextStep());
            work.setText("试着做  ·  " + task.work());
            proof.setText("拿什么证明  ·  " + task.proof());
        });
        for (Item item : items) {
            var option = new ToggleButton(item.name() + "  " + item.status());
            option.getStyleClass().add("task-ticket");
            option.setAccessibleText(item.name() + "，" + item.status() + "，查看练习参考");
            option.setUserData(item);
            option.setToggleGroup(group);
            option.setWrapText(true);
            option.setMaxWidth(325);
            option.setMinHeight(Region.USE_PREF_SIZE);
            options.getChildren().add(option);
            if (initial.equals(item) && group.getSelectedToggle() == null) option.setSelected(true);
        }
        getChildren().setAll(options, card,
                line("点击技能切换。练习与作品示例由 SkillMatch 编写，不是用人单位指定的考题。", "task-note"));
    }

    private static Label line(String value, String style) {
        var label = new Label(value);
        label.getStyleClass().add(style);
        label.setMinWidth(0);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.setMaxWidth(Double.MAX_VALUE);
        return label;
    }
}
