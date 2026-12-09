package com.dgut.skillmatch.ui;

/**
 * 用户管理页(E.20)占位实现:可编译骨架,完整实现由 D2 部门整体替换
 * (见 docs/pipeline/delivery-plan.md 2.2)。
 */
public class UserAdminPage extends Page {

    public UserAdminPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        javafx.scene.control.Label hint =
                new javafx.scene.control.Label("用户管理页建设中(D2 部门实现)");
        hint.getStyleClass().add("muted");
        getChildren().add(hint);
    }
}