package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.database.DatabaseInspector.Snapshot;
import com.dgut.skillmatch.database.DatabaseInspector.Summary;
import com.dgut.skillmatch.ui.component.DepartureArt;
import com.dgut.skillmatch.ui.component.RouteIcon;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** 仅展示只读快照，不提供 SQL、明细或导出入口。 */
final class DatabaseMonitorView extends BorderPane {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd  HH:mm:ss");
    private final ScrollPane scroll = new ScrollPane();
    private final BooleanProperty listExpanded = new SimpleBooleanProperty();
    private boolean userChoseListState;

    DatabaseMonitorView(Runnable refresh, Runnable close, ReadOnlyBooleanProperty busy) {
        setId("databaseMonitor");
        getStyleClass().add("db-monitor");
        Button update = new Button("刷新  F5");
        update.setId("dbRefresh");
        update.getStyleClass().add("db-primary");
        update.disableProperty().bind(busy);
        update.setOnAction(e -> refresh.run());
        Button exit = new Button("关闭  Esc");
        exit.setId("dbClose");
        exit.setOnAction(e -> close.run());
        HBox commands = row("db-toolbar", new RouteIcon("admin-db"), label("青空求职线", "db-brand"),
                label("运营中心   /   管理员只读", "db-tag"), spacer(), update, exit);
        setTop(commands);
        scroll.setFitToWidth(true);
        scroll.setFocusTraversable(true);
        scroll.setMinHeight(0);
        scroll.heightProperty().addListener((observable, before, height) -> {
            // 有空间时直接铺开清单；用户手动选择后，窗口尺寸变化不再覆盖该选择。
            if (!userChoseListState) listExpanded.set(height.doubleValue() >= 820);
        });
        setCenter(scroll);
    }

    void clear(String text) {
        scroll.setContent(text.isEmpty() ? null : label(text, "db-message"));
        scroll.setVvalue(0);
    }

    void show(Snapshot data) {
        VBox page = new VBox(15, banner(data), status(data), overview(data), schema(data));
        page.setId("dbSnapshot");
        page.getStyleClass().add("db-page");
        scroll.setContent(page);
        scroll.setVvalue(0);
    }

    private static Node banner(Snapshot data) {
        var title = row("db-title-row", label("数据库监控", "db-title"), label("已连接", "db-online"));
        VBox caption = new VBox(4, label("SKYRAIL    /    DATA STATION", "db-kicker"),
                title, label("检查时间   " + time(data.checkedAt()) + "   UTC+8", "db-time"));
        caption.getStyleClass().add("db-caption");
        Region tint = new Region();
        tint.getStyleClass().add("db-tint");
        StackPane cover = new StackPane(DepartureArt.horizon(), tint, caption);
        cover.getStyleClass().add("db-banner");
        return cover;
    }

    private static Node status(Snapshot data) {
        String mode = switch (data.mode()) {
            case DEMO -> "本机演示 · demo";
            case MANAGED -> "受管 · managed";
            case UNKNOWN -> "检查启动配置";
        };
        GridPane grid = columns(3, "db-status");
        grid.addRow(0, signal("数据库版本", "MySQL  " + data.version()),
                signal("启动模式", mode), signal("服务器全局只读", data.serverReadOnly() ? "开启" : "关闭"));
        return grid;
    }

    private static VBox signal(String name, String value) {
        return new VBox(3, label(name, "db-hint"), label(value, "db-status-value"));
    }

    private static Node overview(Snapshot data) {
        VBox card = new VBox(10);
        card.getStyleClass().add("db-board");
        HBox head = row("db-section", label("业务概览", "db-heading"), spacer());
        card.getChildren().add(head);
        if (data.summary().isPresent()) {
            Summary values = data.summary().get();
            String update = values.lastJobUpdate() == null ? "暂无已发布岗位"
                    : "已发布岗位最近更新   " + time(values.lastJobUpdate()) + "   UTC+8";
            head.getChildren().add(label(update, "db-hint"));
            GridPane metrics = columns(3, "db-metrics");
            metrics.addRow(0, metric("账号总数", values.accounts()), metric("已发布岗位", values.publishedJobs()),
                    metric("可用技能", values.activeSkills()));
            card.getChildren().add(metrics);
        } else {
            card.getChildren().add(label("业务统计暂不可用，请核对所需表、字段及读取权限。", "db-warning"));
        }
        return card;
    }

    private static HBox metric(String name, long value) {
        return row("db-metric", label(String.format(Locale.ROOT, "%,d", value), "db-number"),
                label(name, "db-field"));
    }

    private Node schema(Snapshot data) {
        int total = data.requiredTables().size(), found = total - data.missingTables().size();
        ToggleButton toggle = new ToggleButton();
        toggle.selectedProperty().bindBidirectional(listExpanded);
        toggle.textProperty().bind(Bindings.when(listExpanded).then("收起表清单").otherwise("查看表清单"));
        toggle.setId("dbSchema");
        String rank = data.rankColumn() ? "已就绪" : "未检测到";
        HBox header = row("db-section", label("结构检查", "db-heading"),
                label(data.baselinePresent() ? "启动基线齐全" : "需核对迁移",
                        data.baselinePresent() ? "db-good" : "db-warning"), spacer(), toggle);
        HBox result = row("db-baseline", label(found + " / " + total, "db-baseline-value"),
                label("必需表可见", "db-field"), spacer(),
                label("排序字段   match_results.rank_no   " + rank, data.rankColumn() ? "db-field" : "db-warning"));
        VBox card = new VBox(11, header, result);
        card.getStyleClass().add("db-board");
        if (!data.baselinePresent()) {
            Label missing = label("未检测到：" + String.join("、", data.missingTables())
                    + (data.rankColumn() ? "" : "  match_results.rank_no") + "。请核对迁移或权限。", "db-warning");
            missing.setWrapText(true);
            card.getChildren().add(missing);
        }
        GridPane list = columns(3, "db-list");
        list.setId("dbTableList");
        int i = 0;
        for (String table : data.requiredTables()) {
            boolean missing = data.missingTables().contains(table);
            Label entry = label((missing ? "未见   " : "可见   ") + table, missing ? "db-warning" : "db-table");
            entry.setWrapText(true);
            list.add(entry, i % 3, i / 3);
            i++;
        }
        list.visibleProperty().bind(toggle.selectedProperty());
        list.managedProperty().bind(list.visibleProperty());
        toggle.setOnAction(event -> {
            userChoseListState = true;
            Platform.runLater(() -> {
                if (toggle.getScene() == null) return;
                scroll.applyCss();
                scroll.layout();
                scroll.setVvalue(toggle.isSelected() ? scroll.getVmax() : scroll.getVmin());
            });
        });
        card.getChildren().addAll(list, label("仅检查必需表和排序字段，不执行迁移。快照在 2 分钟后清除。", "db-hint"));
        return card;
    }

    private static String time(LocalDateTime value) {
        return value.format(TIME);
    }

    private static GridPane columns(int count, String style) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add(style);
        for (int i = 0; i < count; i++) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(100.0 / count);
            grid.getColumnConstraints().add(column);
        }
        return grid;
    }

    private static HBox row(String style, Node... children) {
        HBox row = new HBox(12, children);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add(style);
        return row;
    }

    private static Region spacer() {
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        return space;
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        return label;
    }
}
