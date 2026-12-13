package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;

/** 首页仅显示个人待办数量，不带出备注；独立加载，不阻塞首页其余模块。 */
final class ApplicationReminderCard extends Card {
    ApplicationReminderCard(AppContext ctx, SessionManager sessions) {
        Session session = sessions.session();
        setVisible(false);
        setManaged(false);
        if (session == null || session.role() != Role.STUDENT) {
            return;
        }
        Label title = new Label();
        title.getStyleClass().add("card-title");
        title.setWrapText(true);
        Button open = new Button("查看求职进度");
        open.setOnAction(event -> ctx.navigator().applicationTracker(null));
        open.getStyleClass().add("btn-ghost");
        FlowPane row = new FlowPane(16, 8, title, open);
        row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        getChildren().add(row);
        UI.db(() -> ctx.applicationTracker().dueCount(session), count -> {
            if (sessions.session() == session && count > 0) {
                title.setText("有 " + count + " 个岗位需要跟进（含逾期）");
                setVisible(true);
                setManaged(true);
            }
        }, error -> {
            if (sessions.session() == session) {
                title.setText("跟进提醒暂不可用，请打开求职进度查看");
                setVisible(true);
                setManaged(true);
            }
        });
    }
}
