package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobAlert;
import com.dgut.skillmatch.service.JobAlertService;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.JobAlertService.AlertView;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;


/**
 * 我的订阅(F-04):学生保存的岗位订阅列表——
 * 条件摘要/新匹配岗位数/状态/订阅时间 + 启用停用/取消订阅;
 * 双击订阅行按该订阅条件打开岗位库;服务层限学生本人(AUTH-004/005 兜底)。
 */
public class JobAlertPage extends Page {
    private final TableView<AlertView> table = new TableView<>();
    private final Button toggleButton = new Button("启用 / 停用");
    private final Button cancelButton = new Button("取消订阅");

    private final Button retry = new Button("重新读取列表");
    private final Label status = new Label();
    private final Session owner;
    private boolean left;
    private enum Phase { IDLE, READING, READY, WRITING, NEEDS_READ }
    private Phase phase = Phase.IDLE;
    private String receipt = "";
    private javafx.scene.Node emptyListHint;

    public JobAlertPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
        owner = sessions.session();
    }

    @Override
    protected void build() {
        TableColumn<AlertView, String> conditionsCol =
                Tables.column("订阅条件", 360,
                        view -> JobAlertService.describe(view.alert(), view.categoryName()));
        TableColumn<AlertView, String> newCol = Tables.centered(
                Tables.column("新匹配岗位", 110,
                        view -> view.alert().enabled() ? view.newMatchCount() + " 个" : "不统计"));
        TableColumn<AlertView, String> statusCol =
                Tables.column("状态", 90,
                        view -> view.alert().enabled() ? "启用中" : "已停用");
        TableColumn<AlertView, String> createdCol =
                Tables.column("订阅时间", 160,
                        view -> UI.dateTime(view.alert().createdAt()));
        table.getColumns().addAll(conditionsCol, newCol, statusCol, createdCol);
        Tables.setup(table, "还没有岗位订阅;在岗位库选好筛选条件后点「保存为订阅」");
        emptyListHint = table.getPlaceholder();
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                AlertView selected = table.getSelectionModel().getSelectedItem();
                if (active() && phase == Phase.READY && selected != null) {
                    nav.jobs(toConditions(selected.alert()));
                }
            }
        });

        toggleButton.getStyleClass().add("btn-ghost");
        toggleButton.setOnAction(event -> toggleSelected());
        cancelButton.getStyleClass().add("btn-ghost");
        cancelButton.setOnAction(event -> cancelSelected());
        Label hint = new Label("新匹配按每条订阅创建后的发布时间计算；停用时不统计。双击查看该条件的全部匹配岗位。");
        hint.getStyleClass().add("muted");

        FlowPane toolbar = new FlowPane(10, 10);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(toggleButton, cancelButton, hint);

        retry.setId("alerts-read-again");
        retry.getStyleClass().add("btn-ghost");
        retry.managedProperty().bind(retry.visibleProperty());
        retry.setOnAction(e -> { if (phase == Phase.NEEDS_READ) refresh(); });
        status.setId("alerts-status");
        status.setWrapText(true);
        status.setMinHeight(Label.USE_PREF_SIZE);
        table.getSelectionModel().selectedItemProperty().addListener((o, before, after) -> controls());
        controls();
        Card card = new Card("我的岗位订阅", toolbar, status, retry, table);
        VBox.setVgrow(card, Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        if (active() && phase != Phase.WRITING && phase != Phase.READING) readList();
    }

    private boolean active() {
        return !left && owner != null && sessions.session() == owner && nav.isCurrent(this);
    }

    private void controls() {
        boolean noSelection = table.getSelectionModel().getSelectedItem() == null;
        table.setPlaceholder(phase == Phase.READY ? emptyListHint : null);
        table.setVisible(phase == Phase.READY || phase == Phase.WRITING);
        table.setDisable(phase != Phase.READY);
        toggleButton.setDisable(phase != Phase.READY || noSelection);
        cancelButton.setDisable(phase != Phase.READY || noSelection);
        retry.setVisible(phase == Phase.NEEDS_READ);
    }

    // A read is always side-effect free; an uncertain write is never retried automatically.
    private void readList() {
        phase = Phase.READING;
        table.getItems().clear();
        status.setText(receipt + "正在读取订阅列表…");
        controls();
        UI.db(() -> ctx.jobAlertService().myAlerts(owner), rows -> {
            if (!active()) return;
            table.setItems(FXCollections.observableArrayList(rows));
            phase = Phase.READY;
            status.setText(receipt);
            receipt = "";
            controls();
        }, error -> {
            if (!active()) return;
            phase = Phase.NEEDS_READ;
            status.setText(receipt + "订阅列表未能读取。请重新读取列表。");
            controls();
        });
    }

    private void toggleSelected() {
        AlertView selected = table.getSelectionModel().getSelectedItem();
        if (!active() || phase != Phase.READY || selected == null) return;
        boolean next = !selected.alert().enabled();
        write(() -> ctx.jobAlertService().setEnabled(owner, selected.alert().id(), next),
                next ? "订阅已启用。" : "订阅已停用。");
    }

    private void cancelSelected() {
        AlertView selected = table.getSelectionModel().getSelectedItem();
        if (!active() || phase != Phase.READY || selected == null) return;
        if (!UI.confirm("取消订阅", "确定取消该岗位订阅?首页将不再提醒该条件的新岗位。")) return;
        if (!active() || phase != Phase.READY || table.getSelectionModel().getSelectedItem() != selected) return;
        write(() -> ctx.jobAlertService().cancel(owner, selected.alert().id()), "订阅已取消。");
    }

    private void write(Runnable change, String success) {
        phase = Phase.WRITING;
        receipt = "";
        status.setText("正在提交修改…");
        controls();
        UI.db(() -> { change.run(); return true; }, ok -> {
            if (!active()) return;
            receipt = success;
            readList();
        }, error -> {
            if (!active()) return;
            // A failed response is not proof the transaction was rolled back.
            phase = Phase.NEEDS_READ;
            table.getItems().clear();
            receipt = "修改结果未确认。";
            status.setText(receipt + UI.text(error) + "。请重新读取列表核实。");
            controls();
        });
    }

    @Override void onLeave() {
        left = true;
        phase = Phase.READING;
        table.getItems().clear();
        receipt = "";
        status.setText("");
        controls();
    }

    /** 订阅行 → 回填岗位库的条件(岗位库页「按订阅条件查看」用)。 */
    private static AlertConditions toConditions(JobAlert alert) {
        return new AlertConditions(alert.categoryId(), alert.city(),
                alert.salaryMin(), alert.salaryMax(),
                alert.employmentType(), alert.remotePreference());
    }
}