package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.recommendation.EvidenceTrial;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static com.dgut.skillmatch.ui.EvidencePreview.text;

/** 只读试算的临时输入；没有预选等级，也没有写入技能档案的路径。 */
final class EvidenceQuestions {
    private EvidenceQuestions() {
    }

    static Optional<Map<Long, Integer>> ask(Button owner, EvidenceTrial trial) {
        Dialog<Map<Long, Integer>> dialog = new Dialog<>();
        dialog.initOwner(owner.getScene().getWindow());
        dialog.setTitle("补评试算");
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        dialog.setOnShowing(event -> SkillMatchApp.applyTheme(pane.getScene()));
        pane.getStylesheets().add(EvidenceQuestions.class.getResource("/css/skyrail.css").toExternalForm());
        pane.getStyleClass().addAll("dialog", "main");

        var apply = new ButtonType("查看试算", ButtonBar.ButtonData.OK_DONE);
        var cancel = new ButtonType("取消", ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().addAll(cancel, apply);
        var submit = pane.lookupButton(apply);
        submit.setId("evidenceTrialApply");
        submit.setDisable(true);
        submit.getStyleClass().add("btn-primary");
        pane.lookupButton(cancel).getStyleClass().add("btn-ghost");

        int count = trial.targets().size();
        var names = new HashMap<Long, String>();
        trial.baseline().forEach(row -> names.put(row.opening().jobId(), row.opening().title()));
        var titles = trial.targets().stream().limit(3).map(names::get).toList();
        var questions = new VBox(8,
                text("补齐这 " + trial.prompts().size() + " 项，可再评 " + count + " 个岗位", "ticket-title"),
                text(String.join("、", titles) + (count > 3 ? "等" : ""), "form-label"),
                text("按实际情况选级，再点一次可取消。可只答一项。\n不改技能画像。获得评分不代表已达标。", "muted"));
        questions.getStyleClass().add("card");
        questions.setMinWidth(0);
        Map<Long, ToggleGroup> groups = new LinkedHashMap<>();
        for (var prompt : trial.prompts()) {
            var group = new ToggleGroup();
            groups.put(prompt.id(), group);
            var options = new HBox(8);
            for (int level = 1; level <= 5; level++) {
                var button = new ToggleButton(level + " 级");
                button.setId("evidence-answer-" + groups.size() + "-" + level);
                button.setAccessibleText(prompt.name() + "，" + level + " 级");
                button.setUserData(level);
                button.setToggleGroup(group);
                button.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(button, Priority.ALWAYS);
                button.getStyleClass().add("btn-ghost");
                button.selectedProperty().addListener((obs, was, selected) -> {
                    button.getStyleClass().remove(selected ? "btn-ghost" : "btn-primary");
                    button.getStyleClass().add(selected ? "btn-primary" : "btn-ghost");
                });
                options.getChildren().add(button);
            }
            questions.getChildren().addAll(text(prompt.name(), "card-title"), options);
            group.selectedToggleProperty().addListener((obs, old, value) ->
                    submit.setDisable(groups.values().stream().allMatch(g -> g.getSelectedToggle() == null)));
        }
        var scroll = new ScrollPane(questions);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.setPrefViewportWidth(475);
        scroll.setPrefViewportHeight(trial.prompts().size() == 1 ? 250 : 345);
        pane.setContent(scroll);
        dialog.setResultConverter(type -> {
            if (type != apply) {
                return null;
            }
            Map<Long, Integer> answers = new HashMap<>();
            groups.forEach((id, group) -> {
                if (group.getSelectedToggle() != null) {
                    answers.put(id, (Integer) group.getSelectedToggle().getUserData());
                }
            });
            return Map.copyOf(answers);
        });
        return dialog.showAndWait();
    }
}
