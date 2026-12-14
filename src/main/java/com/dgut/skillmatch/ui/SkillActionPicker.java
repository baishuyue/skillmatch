package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;

/** 两处自评共用一个动作选项组；不预设，新选择可撤销，序数仅作为选项值。 */
final class SkillActionPicker extends FlowPane {
    private final ToggleGroup choices = new ToggleGroup();

    SkillActionPicker(String prefix, String subject, Integer saved) {
        super(6, 4);
        setPrefWrapLength(510);
        setMinWidth(0);
        for (int level = 1; level <= 5; level++) {
            var button = new ToggleButton(SkillTaskGuide.action(level));
            button.setId(prefix + "-" + level);
            button.setAccessibleText(subject + "，" + SkillTaskGuide.action(level));
            button.setTooltip(new Tooltip("自评量表：" + level + " / 5"));
            button.setUserData(level);
            button.setToggleGroup(choices);
            button.setMinWidth(ToggleButton.USE_PREF_SIZE);
            button.getStyleClass().add("btn-ghost");
            button.selectedProperty().addListener((obs, was, selected) -> {
                button.getStyleClass().remove(selected ? "btn-ghost" : "btn-primary");
                button.getStyleClass().add(selected ? "btn-primary" : "btn-ghost");
            });
            getChildren().add(button);
            // 匹配存储值，绝不把从 1 开始的值作为从 0 开始的下标。
            button.setSelected(saved != null && saved == level);
        }
    }

    Integer value() {
        return choices.getSelectedToggle() == null ? null : (Integer) choices.getSelectedToggle().getUserData();
    }

    ReadOnlyObjectProperty<Toggle> selection() {
        return choices.selectedToggleProperty();
    }
}
