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

import java.util.List;

/**
 * 我的订阅(F-04):学生保存的岗位订阅列表——
 * 条件摘要/新匹配岗位数/状态/订阅时间 + 启用停用/取消订阅;
 * 双击订阅行按该订阅条件打开岗位库;服务层限学生本人(AUTH-004/005 兜底)。
 */
public class JobAlertPage extends Page {
    private final TableView<AlertView> table = new TableView<>();
    private final Button toggleButton = new Button("启用 / 停用");
    private final Button cancelButton = new Button("取消订阅");

    public JobAlertPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        TableColumn<AlertView, String> conditionsCol =
                Tables.column("订阅条件", 360,
                        view -> JobAlertService.describe(view.alert(), view.categoryName()));
        TableColumn<AlertView, String> newCol = Tables.centered(
                Tables.column("新匹配岗位", 110,
                        view -> view.newMatchCount() + " 个"));
        TableColumn<AlertView, String> statusCol =
                Tables.column("状态", 90,
                        view -> view.alert().enabled() ? "启用中" : "已停用");
        TableColumn<AlertView, String> createdCol =
                Tables.column("订阅时间", 160,
                        view -> UI.dateTime(view.alert().createdAt()));
        table.getColumns().addAll(conditionsCol, newCol, statusCol, createdCol);
        Tables.setup(table, "还没有岗位订阅;在岗位库选好筛选条件后点「保存为订阅」");
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                AlertView selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    nav.jobs(toConditions(selected.alert()));
                }
            }
        });

        toggleButton.getStyleClass().add("btn-ghost");
        toggleButton.setOnAction(event -> toggleSelected());
        cancelButton.getStyleClass().add("btn-ghost");
        cancelButton.setOnAction(event -> cancelSelected());
        Label hint = new Label("双击订阅行按该订阅条件打开岗位库;停用后不参与首页提醒。");
        hint.getStyleClass().add("muted");

        FlowPane toolbar = new FlowPane(10, 10);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(toggleButton, cancelButton, hint);

        Card card = new Card("我的岗位订阅", toolbar, table);
        VBox.setVgrow(card, Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> ctx.jobAlertService().myAlerts(session), this::fill,
                e -> UI.error("加载失败", e));
    }

    private void fill(List<AlertView> rows) {
        table.setItems(FXCollections.observableArrayList(rows));
    }

    private void toggleSelected() {
        AlertView selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean next = !selected.alert().enabled();
        Session session = sessions.session();
        UI.db(() -> {
            ctx.jobAlertService().setEnabled(session, selected.alert().id(), next);
            return ctx.jobAlertService().myAlerts(session);
        }, this::fill, e -> UI.error("操作失败", e));
    }

    private void cancelSelected() {
        AlertView selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        if (!UI.confirm("取消订阅", "确定取消该岗位订阅?首页将不再提醒该条件的新岗位。")) {
            return;
        }
        Session session = sessions.session();
        UI.db(() -> {
            ctx.jobAlertService().cancel(session, selected.alert().id());
            return ctx.jobAlertService().myAlerts(session);
        }, this::fill, e -> UI.error("操作失败", e));
    }

    /** 订阅行 → 回填岗位库的条件(岗位库页「按订阅条件查看」用)。 */
    private static AlertConditions toConditions(JobAlert alert) {
        return new AlertConditions(alert.categoryId(), alert.city(),
                alert.salaryMin(), alert.salaryMax(),
                alert.employmentType(), alert.remotePreference());
    }
}