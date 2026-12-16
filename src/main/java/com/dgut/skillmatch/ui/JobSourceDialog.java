package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.intake.SourceIndexMain.Link;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.stage.Window;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/** Public citations only; never receives private source data, admin metrics or job IDs. */
final class JobSourceDialog {
    private JobSourceDialog() { }

    static void show(Window owner, List<Link> refs) {
        display(owner, refs, "来源核对", "返回岗位管理");
    }

    static void showPublic(Window owner, List<Link> refs) {
        display(owner, refs, "官方招聘线索", "返回岗位库");
    }

    private static void display(Window owner, List<Link> refs, String title, String back) {
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(owner);
        dialog.setTitle(title + " · 甲辰计划");
        dialog.setResizable(true);
        var pane = dialog.getDialogPane();
        pane.getStylesheets().addAll(owner.getScene().getStylesheets());
        pane.getButtonTypes().add(ButtonType.CLOSE);
        ((Button) pane.lookupButton(ButtonType.CLOSE)).setText(back);

        var date = refs.getFirst().checked();
        var age = Duration.between(date, Instant.now());
        String recheck = age.isNegative() || age.compareTo(Duration.ofHours(72)) > 0
                ? "记录需重新核对。" : "";
        var intro = label("%s 查阅甲辰计划官网。%s名额、申请条件与截止时间以原文为准。以下线索不参与站内推荐。"
                .formatted(date.atOffset(ZoneOffset.ofHours(8)).toLocalDate(), recheck));

        var filter = new TextField();
        filter.setPromptText("输入编号、方向、城市或提供方");
        var count = new Label();
        var items = new FilteredList<>(FXCollections.observableArrayList(refs));
        var sorted = new SortedList<>(items);
        var table = new TableView<>(sorted);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.getColumns().addAll(
                Tables.column("编号", 74, JobSourceDialog::code),
                Tables.column("岗位方向", 234, Link::title),
                Tables.column("地点", 147, Link::location),
                Tables.column("提供方", 258, r -> r.source().replace("甲辰计划 · ", "")));
        Tables.setup(table, "未找到相符的来源");
        table.setPrefHeight(274);
        table.setMinHeight(88);

        var detail = label("");
        var url = new TextField();
        url.setEditable(false);
        var copy = new Button("复制原文链接");
        copy.setOnAction(e -> {
            var data = new ClipboardContent();
            data.putString(url.getText());
            copy.setText(Clipboard.getSystemClipboard().setContent(data) ? "已复制" : "请手动复制");
        });
        table.getSelectionModel().selectedItemProperty().addListener((obs, old, item) -> {
            copy.setDisable(item == null);
            copy.setText("复制原文链接");
            detail.setText(item == null ? "请选择一条记录" : code(item) + "   " + item.title() + " · " + item.note());
            url.setText(item == null ? "" : item.url());
            url.positionCaret(0);
        });
        Runnable select = () -> {
            count.setText("显示 %d / %d".formatted(sorted.size(), refs.size()));
            if (sorted.isEmpty()) table.getSelectionModel().clearSelection();
            else table.getSelectionModel().selectFirst();
        };
        filter.textProperty().addListener((obs, old, text) -> {
            String key = text.strip().toLowerCase(Locale.ROOT);
            items.setPredicate(item -> String.join(" ", code(item), item.title(), item.location(),
                    item.source(), item.note()).toLowerCase(Locale.ROOT).contains(key));
            select.run();
        });
        select.run();
        var license = label("甲辰计划及贡献者 · 标题缩写与字段整理 · CC BY-SA 4.0"
                + "  https://creativecommons.org/licenses/by-sa/4.0/");
        license.getStyleClass().add("muted");
        HBox.setHgrow(filter, Priority.ALWAYS);
        HBox.setHgrow(url, Priority.ALWAYS);
        VBox.setVgrow(table, Priority.ALWAYS);
        var content = new VBox(10, intro, new HBox(10, filter, count), table, detail,
                new HBox(10, url, copy), license);
        content.setPrefWidth(Math.min(820, owner.getWidth() * .85));
        content.setPrefHeight(Math.min(500, owner.getHeight() * .75));
        pane.setContent(content);
        dialog.showAndWait();
    }

    private static String code(Link link) {
        return link.url().substring(link.url().indexOf('#') + 1);
    }

    private static Label label(String value) {
        var label = new Label(value);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }
}
