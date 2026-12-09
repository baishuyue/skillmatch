package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AiTask;

/**
 * AI 求职助手页(E.15)占位实现:可编译骨架,完整实现由 D1 部门整体替换
 * (见 docs/pipeline/delivery-plan.md 2.2)。
 */
public class AiAssistantPage extends Page {

    public AiAssistantPage(AppContext ctx, SessionManager sessions,
                           Long runId, Long jobId, AiTask task) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        javafx.scene.control.Label hint =
                new javafx.scene.control.Label("AI 求职助手页建设中(D1 部门实现)");
        hint.getStyleClass().add("muted");
        getChildren().add(hint);
    }
}