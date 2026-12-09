package com.dgut.skillmatch.ui;

/**
 * 推荐历史页(E.16)占位实现:可编译骨架,完整实现由 D1 部门整体替换
 * (见 docs/pipeline/delivery-plan.md 2.2)。
 */
public class HistoryPage extends Page {

    public HistoryPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        javafx.scene.control.Label hint =
                new javafx.scene.control.Label("推荐历史页建设中(D1 部门实现)");
        hint.getStyleClass().add("muted");
        getChildren().add(hint);
    }
}