package com.dgut.skillmatch.ui;

/**
 * 匹配详情页(E.13)占位实现:可编译骨架,完整实现由 D1 部门整体替换
 * (见 docs/pipeline/delivery-plan.md 2.2)。
 */
public class MatchDetailPage extends Page {

    public MatchDetailPage(AppContext ctx, SessionManager sessions,
                           long runId, long jobId) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        javafx.scene.control.Label hint =
                new javafx.scene.control.Label("匹配详情页建设中(D1 部门实现)");
        hint.getStyleClass().add("muted");
        getChildren().add(hint);
    }
}