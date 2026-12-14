package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.recommendation.EvidenceTrial;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;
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
        var questions = new VBox(5,
                text("补齐这 " + trial.prompts().size() + " 项，可再评 " + count + " 个岗位", "ticket-title"),
                text(String.join("、", titles) + (count > 3 ? "等" : ""), "form-label"),
                text("按实际经历选择，再点一次取消。可跳过，不改技能画像。", "muted"));
        questions.getStyleClass().add("card");
        questions.setMinWidth(0);
        Map<Long, SkillActionPicker> groups = new LinkedHashMap<>();
        for (var prompt : trial.prompts()) {
            var options = new SkillActionPicker("evidence-answer-" + (groups.size() + 1),
                    prompt.name(), null);
            groups.put(prompt.id(), options);
            var example = text("尚未试填", "muted");
            example.setId("evidence-example-" + groups.size());
            questions.getChildren().addAll(text(prompt.name(), "card-title"), options, example);
            options.selection().addListener((obs, old, value) -> {
                example.setText(value == null ? "尚未试填" : SkillReflection.example(prompt.name(), options.value()));
                submit.setDisable(groups.values().stream().allMatch(g -> g.value() == null));
            });
        }
        var scroll = new ScrollPane(questions);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefViewportWidth(Math.min(595, owner.getScene().getWidth() - 72));
        scroll.setPrefViewportHeight(trial.prompts().size() == 1 ? 275 : 366);
        pane.setContent(scroll);
        dialog.setResultConverter(type -> {
            if (type != apply) {
                return null;
            }
            Map<Long, Integer> answers = new HashMap<>();
            groups.forEach((id, group) -> {
                if (group.value() != null) {
                    answers.put(id, group.value());
                }
            });
            return Map.copyOf(answers);
        });
        return dialog.showAndWait();
    }
}
