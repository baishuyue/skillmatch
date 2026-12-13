package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Check;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Range;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.ui.component.DepartureArt;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** 仅学生主动打开的只读试排。与生成推荐、历史及当前版本选择完全独立。 */
final class EvidencePreview {
    private EvidencePreview() {
    }

    static Button button(AppContext ctx, SessionManager sessions) {
        Button button = new Button("技能试排 · E1");
        button.setId("evidencePreview");
        button.getStyleClass().add("btn-ghost");
        button.setAccessibleHelp("仅按技能自评试排已发布岗位。实验功能，不保存结果。");
        button.setOnAction(event -> {
            Session session = sessions.session();
            button.setDisable(true);
            UI.db(() -> ctx.recommendationService().previewEvidence(session), rows -> {
                button.setDisable(false);
                if (button.getScene() != null && sessions.session() == session) {
                    show(button, rows, ctx.navigator());
                }
            }, error -> {
                button.setDisable(false);
                if (button.getScene() != null && sessions.session() == session) {
                    UI.error("技能试排失败", error);
                }
            });
        });
        return button;
    }

    private static void show(Button owner, List<Assessment> rows, Navigator nav) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner.getScene().getWindow());
        dialog.setTitle("技能试排 · E1 实验版");
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        // Dialog 属于独立 Scene，必须重用中文字体选择，不仅复制样式表。
        dialog.setOnShowing(event -> SkillMatchApp.applyTheme(pane.getScene()));
        pane.getStylesheets().add(EvidencePreview.class.getResource("/css/skyrail.css").toExternalForm());
        pane.getStyleClass().addAll("dialog", "main");
        pane.setPrefSize(Math.min(860, owner.getScene().getWidth() - 48),
                Math.min(640, owner.getScene().getHeight() - 80));

        TableView<Assessment> table = new TableView<>();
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
        table.setItems(FXCollections.observableArrayList(rows));
        table.setMinHeight(128);
        table.setPrefHeight(210);
        VBox.setVgrow(table, Priority.ALWAYS);

        Label heading = text(rows.isEmpty() ? "暂无已发布岗位。" : "选择岗位，查看技能明细", "card-title");
        Label breakdown = text("", "muted");
        VBox content = new VBox(6, heading, breakdown);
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
            details.setVvalue(0);
        });
        table.getSelectionModel().selectFirst();

        long scored = rows.stream().filter(row -> row.range().isPresent()).count();
        String guide = scored == 0
                ? "可先到技能画像补充自评。"
                : "按下限排序。未填项在下限不计分，在上限按达标算。";
        var panorama = DepartureArt.horizon();
        panorama.setMinSize(0, 0);
        panorama.setPrefWidth(210);
        VBox legend = new VBox(4,
                text("技能试排  /  " + scored + " 个已评分，共 " + rows.size() + " 个岗位", "ticket-title"),
                text(guide + "\n只看技能自评，不保存试排结果，不代表录用概率。", "muted"));
        legend.setMinWidth(0);
        HBox.setHgrow(legend, Priority.ALWAYS);
        HBox header = new HBox(12, legend, panorama);
        header.setMinHeight(Region.USE_PREF_SIZE);
        pane.setContent(new VBox(9, header, table, details));
        ButtonType detail = new ButtonType("查看岗位", ButtonBar.ButtonData.OK_DONE);
        ButtonType edit = new ButtonType("补充自评", ButtonBar.ButtonData.OTHER);
        ButtonType close = new ButtonType("关闭", ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().addAll(detail, edit, close);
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

    private static Label text(String value, String style) {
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

    private static String explain(Assessment row) {
        String note;
        if (row.required() == 0) {
            note = "岗位没有列出必需技能，暂不评分。";
        } else if (row.range().isEmpty()) {
            note = "已填必需技能不足一半，暂不评分。未填不等于未达标。";
        } else {
            note = "必需项看加权平均与最薄弱一项；优先项最多占 5 分。权重结合岗位标注和技能稀有度。";
        }
        return note + "\n" + row.checks().stream().map(EvidencePreview::describe)
                .collect(Collectors.joining("\n"));
    }

    private static String describe(Check check) {
        var skill = check.requirement();
        String state = switch (check.state()) {
            case MET -> "自评 " + check.level() + " 级，已达标";
            case BELOW -> "自评 " + check.level() + " 级，差 " + (skill.minLevel() - check.level()) + " 级";
            case UNKNOWN -> "未填自评，待核对";
        };
        return skill.importance().label() + "  ·  " + skill.skillName() + " 需 " + skill.minLevel()
                + " 级    " + state + String.format(Locale.ROOT, "    权重 %.2f", check.weight());
    }
}
