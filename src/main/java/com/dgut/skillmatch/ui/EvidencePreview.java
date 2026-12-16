package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Range;
import com.dgut.skillmatch.recommendation.EvidenceTrial;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.ui.component.DepartureArt;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 本人可通过自评只读核对完整岗位库，临时补评不回写正式推荐。 */
final class EvidencePreview {
    private final EvidenceTrial trial;
    private final TableView<Assessment> table = new TableView<>();
    private final Label title = text("", "ticket-title");
    private final Label guide = text("", "muted");
    private Set<Long> temporary = Set.of();

    private EvidencePreview(EvidenceTrial trial) {
        this.trial = trial;
    }

    static String summary(SkillEvidence e) {
        if (e.required() == 0) return "岗位未列出必需技能，暂不评分";
        String status = "必需技能达标 " + e.met() + "/" + e.required() + "，未填 " + e.unknown() + " 项";
        if (e.lower() == null) return status + "，超过一半未填，暂不评分";
        return status + String.format(Locale.ROOT, "，技能分区间 %.1f–%.1f", e.lower(), e.upper());
    }

    static Button button(AppContext ctx, SessionManager sessions) {
        Button button = new Button("核对更多岗位技能");
        button.setId("evidencePreview");
        button.getStyleClass().add("btn-ghost");
        button.setAccessibleHelp("仅按技能自评核对已发布岗位。临时试填不会改变档案或历史推荐。");
        button.setOnAction(event -> {
            Session session = sessions.session();
            button.setDisable(true);
            UI.db(() -> EvidenceTrial.from(ctx.recommendationService().previewEvidence(session)), trial -> {
                button.setDisable(false);
                if (button.getScene() != null && sessions.session() == session) {
                    new EvidencePreview(trial).show(button, ctx.navigator());
                }
            }, error -> {
                button.setDisable(false);
                if (button.getScene() != null && sessions.session() == session) {
                    UI.error("技能核对失败", error);
                }
            });
        });
        return button;
    }

    private void show(Button owner, Navigator nav) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner.getScene().getWindow());
        dialog.setTitle("技能核对");
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        // Dialog 属于独立 Scene，必须重用中文字体选择，不仅复制样式表。
        dialog.setOnShowing(event -> SkillMatchApp.applyTheme(pane.getScene()));
        pane.getStylesheets().add(EvidencePreview.class.getResource("/css/skyrail.css").toExternalForm());
        pane.getStyleClass().addAll("dialog", "main");
        pane.setPrefSize(Math.min(860, owner.getScene().getWidth() - 48),
                Math.min(640, owner.getScene().getHeight() - 80));

        table.setId("evidenceJobs");
        table.getColumns().add(Tables.column("岗位", 200, a -> a.opening().title()));
        table.getColumns().add(Tables.column("用人单位", 175, a -> a.opening().companyName()));
        table.getColumns().add(Tables.column("必需达标", 110, a -> a.required() == 0
                ? "未列出" : a.met() + " / " + a.required()));
        table.getColumns().add(Tables.column("必需未填", 105, a -> a.required() == 0
                ? "—" : Integer.toString(a.unknown())));
        table.getColumns().add(Tables.column("技能分区间", 150,
                a -> a.range().map(EvidencePreview::range).orElse("暂不评分")));
        table.getColumns().forEach(c -> c.setSortable(false));
        Tables.setup(table, "暂无已发布岗位");
        table.setMinHeight(128);
        table.setPrefHeight(210);
        VBox.setVgrow(table, Priority.ALWAYS);

        Label heading = text(trial.baseline().isEmpty() ? "暂无已发布岗位。" : "选择岗位，查看技能明细", "card-title");
        Label breakdown = text("", "muted");
        Label numbers = text("", "muted");
        var scale = new TitledPane("查看自评量表、差距和权重", numbers);
        scale.setId("evidenceScale");
        scale.setAnimated(false);
        scale.setExpanded(false);
        scale.setMinWidth(0);
        scale.setVisible(false);
        scale.managedProperty().bind(scale.visibleProperty());
        VBox content = new VBox(6, heading, breakdown, scale);
        content.setPadding(new Insets(8, 10, 8, 10));
        content.getStyleClass().add("card");
        ScrollPane details = new ScrollPane(content);
        details.setFitToWidth(true);
        details.setMinHeight(110);
        details.setPrefHeight(142);
        details.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(details, Priority.ALWAYS);
        table.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
            heading.setText(row == null ? "选择岗位，查看技能明细" : row.opening().title()
                    + "  /  " + row.opening().companyName());
            breakdown.setText(row == null ? "" : explain(row));
            scale.setExpanded(false);
            scale.setVisible(row != null && !row.checks().isEmpty());
            numbers.setText(row == null ? "" : row.checks().stream()
                    .map(check -> SkillReflection.numeric(check, temporary.contains(check.requirement().skillId())))
                    .collect(Collectors.joining("\n")));
            details.setVvalue(0);
        });
        title.setId("evidenceTitle");
        display(trial.baseline(), Map.of());
        var panorama = DepartureArt.horizon();
        panorama.setMinSize(0, 0);
        panorama.setPrefWidth(210);
        VBox legend = new VBox(4, title, guide);
        legend.setMinWidth(0);
        HBox.setHgrow(legend, Priority.ALWAYS);
        HBox header = new HBox(12, legend, panorama);
        header.setMinHeight(Region.USE_PREF_SIZE);
        pane.setContent(new VBox(9, header, table, details));
        ButtonType detail = new ButtonType("查看岗位", ButtonBar.ButtonData.OK_DONE);
        ButtonType edit = new ButtonType("补充自评", ButtonBar.ButtonData.OTHER);
        ButtonType close = new ButtonType("关闭", ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().addAll(detail, edit, close);
        if (!trial.prompts().isEmpty()) {
            addTrialButton(dialog);
        }
        pane.lookupButton(detail).getStyleClass().add("btn-primary");
        pane.lookupButton(edit).getStyleClass().add("btn-ghost");
        pane.lookupButton(close).getStyleClass().add("btn-ghost");
        pane.lookupButton(detail).disableProperty().bind(
                table.getSelectionModel().selectedItemProperty().isNull());
        dialog.showAndWait().ifPresent(result -> {
            if (result == detail) {
                nav.jobDetail(table.getSelectionModel().getSelectedItem().opening().jobId());
            } else if (result == edit) {
                nav.skills();
            }
        });
    }

    private void display(List<Assessment> rows, Map<Long, Integer> answers) {
        temporary = Set.copyOf(answers.keySet());
        long scored = scoredCount(rows);
        String intro;
        if (temporary.isEmpty()) {
            title.setText("技能核对  /  " + scored + " 个已评分，共 " + rows.size() + " 个岗位");
            intro = trial.prompts().isEmpty() ? "只看技能自评，不保存结果。"
                    : "补评 " + trial.prompts().size() + " 项可再评 " + trial.targets().size() + " 个岗位，不保存结果。";
        } else {
            title.setText("临时试算  /  " + scored + " 个已评分，新增 " + (scored - scoredCount(trial.baseline())) + " 个");
            intro = "已试填 " + temporary.size() + " 项。撤销或关闭即清除。";
        }
        String order = scored > 0 ? "按下限排序。未填项在下限不计分，在上限按达标算。"
                : "未填不代表未达标。可先浏览岗位，再补充自评。";
        guide.setText(order + "\n" + intro + "分数不是录用概率。");
        table.getSelectionModel().clearSelection();
        table.getItems().setAll(rows);
        if (!rows.isEmpty()) {
            int focus = 0;
            if (!temporary.isEmpty()) {
                var targets = Set.copyOf(trial.targets());
                // 已评分在前。如果只答了一题尚未达到门槛，也让学生看到相关岗位还差几项。
                for (int i = 0; i < rows.size(); i++) {
                    var row = rows.get(i);
                    if (targets.contains(row.opening().jobId()) && row.checks().stream().anyMatch(
                            check -> temporary.contains(check.requirement().skillId()))) {
                        focus = i;
                        break;
                    }
                }
            }
            table.getSelectionModel().select(focus);
            table.scrollTo(focus);
        }
    }

    private static long scoredCount(List<Assessment> rows) {
        return rows.stream().filter(row -> row.range().isPresent()).count();
    }

    private void addTrialButton(Dialog<ButtonType> dialog) {
        var pane = dialog.getDialogPane();
        var type = new ButtonType("补评试算", ButtonBar.ButtonData.OTHER);
        pane.getButtonTypes().add(type);
        var button = (Button) pane.lookupButton(type);
        button.setId("evidenceTrial");
        button.getStyleClass().add("btn-ghost");
        button.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume(); // 此按钮不关闭试排，只切换临时快照。
            if (!temporary.isEmpty()) {
                display(trial.baseline(), Map.of());
                button.setText("补评试算");
                return;
            }
            EvidenceQuestions.ask(button, trial).ifPresent(answers -> {
                button.setDisable(true);
                UI.db(() -> trial.preview(answers), rows -> {
                    if (dialog.isShowing()) {
                        display(rows, answers);
                        button.setText("撤销试算");
                        button.setDisable(false);
                    }
                }, error -> {
                    if (dialog.isShowing()) {
                        button.setDisable(false);
                        UI.error("试算失败", error);
                    }
                });
            });
        });
    }

    static Label text(String value, String style) {
        Label label = new Label(value);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static String range(Range range) {
        return range.lower() == range.upper() ? String.format(Locale.ROOT, "%.1f", range.lower())
                : String.format(Locale.ROOT, "%.1f 至 %.1f", range.lower(), range.upper());
    }

    private String explain(Assessment row) {
        String note;
        if (row.required() == 0) {
            note = "岗位没有列出必需技能，暂不评分。";
        } else if (row.range().isEmpty()) {
            note = "再填 " + EvidenceTrial.remaining(row) + " 项必需技能即可评分。未填不等于未达标。";
        } else {
            note = "必需项看加权平均与最薄弱一项；优先项最多占 5 分。权重结合岗位标注和技能稀有度。";
        }
        if (row.checks().isEmpty()) {
            return note;
        }
        return row.checks().stream()
                .map(check -> SkillReflection.comparison(check, temporary.contains(check.requirement().skillId())))
                .collect(Collectors.joining("\n")) + "\n" + note;
    }
}
