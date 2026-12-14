package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.service.Session;
import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.function.ToLongFunction;

/** 岗位库和推荐结果共用的对比栏。只接收岗位编号，加入前校验发布状态。 */
final class JobComparisonTray extends VBox {
    private final AppContext ctx;
    private final SessionManager sessions;
    private final JobComparisonSelection selection;
    private final ObservableValue<Long> selectedId;
    private final Label hint = new Label();
    private final Button add = action("add", "加入对比", "btn-ghost");
    private final Button open = action("open", "查看对比", "btn-primary");
    private final Button clear = action("clear", "清空", "register-link");
    private final HBox tickets = new HBox(6);

    <T> JobComparisonTray(AppContext ctx, SessionManager sessions, TableView<T> table, ToLongFunction<T> id) {
        this.ctx = ctx;
        this.sessions = sessions;
        this.selection = sessions.comparison();
        selectedId = table.getSelectionModel().selectedItemProperty().map(id::applyAsLong);
        selectedId.addListener((obs, old, next) -> updateButtons());

        getStylesheets().add(getClass().getResource("/css/comparison.css").toExternalForm());
        getStyleClass().add("comparison-tray");
        setSpacing(6);
        Label title = new Label("岗位对比");
        title.getStyleClass().add("compare-heading");
        title.setMinWidth(USE_PREF_SIZE);
        hint.getStyleClass().add("compare-note");
        hint.setMaxWidth(Double.MAX_VALUE);
        hint.setWrapText(true);
        hint.setMinWidth(0);
        HBox.setHgrow(hint, Priority.ALWAYS);
        HBox actions = new HBox(8, title, hint, add, open, clear);
        actions.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(actions, tickets);
        add.setOnAction(event -> addSelected());
        clear.setOnAction(event -> {
            selection.clear();
            render();
        });
        open.setOnAction(event -> ctx.navigator().jobComparison());
        render();
    }

    private void addSelected() {
        Long id = selectedId.getValue();
        if (id == null || selection != sessions.comparison()) return;
        Session session = sessions.session();
        setDisable(true);
        UI.db(() -> ctx.jobComparisonService().published(session, id), job -> {
            if (selection != sessions.comparison() || getScene() == null) return;
            setDisable(false);
            selection.add(job);
            render();
        }, error -> {
            if (selection != sessions.comparison() || getScene() == null) return;
            setDisable(false);
            hint.setText(UI.text(error));
        });
    }

    private void updateButtons() {
        Long id = selectedId.getValue();
        int n = selection.ids().size();
        boolean included = id != null && selection.contains(id);
        add.setDisable(id == null || included || n == JobComparisonSelection.LIMIT);
        add.setText(included ? "已加入" : "加入对比");
        open.setText("查看对比 " + n + "/3");
        open.setDisable(n < 2);
        clear.setDisable(n == 0);
        hint.setText(switch (n) {
            case 0 -> "可选 2–3 个已发布岗位";
            case 1 -> "再选一个，可跨页添加";
            case 2 -> "可再选一个，或查看共性补缺";
            default -> "已选满，点票签移除";
        });
    }

    private void render() {
        updateButtons();
        tickets.getChildren().clear();
        int i = 0;
        for (var job : selection.jobs()) {
            String name = (char) ('A' + i++) + "  " + job.title();
            Button remove = action("remove-" + job.id(), name + "  ×", "compare-ticket");
            remove.setAccessibleText("移除 " + name + " · " + job.company());
            Tooltip tooltip = new Tooltip(job.title() + " · " + job.company() + "\n点击移除");
            tooltip.setWrapText(true);
            tooltip.setMaxWidth(380);
            remove.setTooltip(tooltip);
            remove.setMinWidth(0);
            remove.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
            remove.setWrapText(true);
            remove.setPrefWidth(0);
            HBox.setHgrow(remove, Priority.ALWAYS);
            remove.setOnAction(event -> {
                selection.remove(job.id());
                render();
            });
            tickets.getChildren().add(remove);
        }
        tickets.setManaged(!tickets.getChildren().isEmpty());
        tickets.setVisible(tickets.isManaged());
    }

    static Button action(String id, String text, String style) {
        Button button = new Button(text);
        button.getStyleClass().add(style);
        button.setId("compare-" + id);
        button.setMinWidth(USE_PREF_SIZE);
        return button;
    }
}
