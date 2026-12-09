package com.dgut.skillmatch.ui;

/**
 * 求职偏好页(E.9)占位实现:可编译骨架,完整实现由 D1 部门整体替换
 * (见 docs/pipeline/delivery-plan.md 2.2)。
 */
public class PreferencePage extends Page {

    public PreferencePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        javafx.scene.control.Label hint =
                new javafx.scene.control.Label("求职偏好页建设中(D1 部门实现)");
        hint.getStyleClass().add("muted");
        getChildren().add(hint);
    }
}