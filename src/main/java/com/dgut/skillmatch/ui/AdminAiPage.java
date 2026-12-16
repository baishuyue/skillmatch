package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AdminAiService.Status;
import com.dgut.skillmatch.service.Session;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

import java.util.Arrays;
import java.util.concurrent.Callable;

/** 管理员仅查看状态；从不回填、预览、复制或展示已保存的密钥。 */
final class AdminAiPage extends Page {
    private final Label state = new Label();
    private final PasswordField input = new PasswordField();
    private final Button save = new Button("保存密钥");
    private final Button toggle = new Button("启用 AI");
    private final Button clear = new Button("清除密钥");

    AdminAiPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        state.setWrapText(true);
        state.getStyleClass().add("banner-warn");
        var note = new Label("服务：DeepSeek 官方接口。密钥使用当前 Windows 账户加密保存在本机，"
                + "除管理员外，师生无需也不能填写密钥。首次保存后请手动启用。");
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        input.setPromptText("输入 DeepSeek API Key（不会回显）");
        input.setMaxWidth(420);
        save.getStyleClass().add("btn-primary");
        save.setOnAction(event -> saveKey());
        clear.setOnAction(event -> {
            if (UI.confirm("清除本机 AI 密钥？", "清除后会停用外部 AI。正在处理的请求不受影响。")) {
                Session owner = sessions.session();
                run(() -> ctx.adminAiService().clear(owner));
            }
        });
        sceneProperty().addListener((obs, old, now) -> { if (now == null) input.clear(); });
        getChildren().add(new Card("DeepSeek 配置", new VBox(12, note, state, input,
                new FlowPane(10, 8, save, toggle, clear))));
    }

    @Override
    public void refresh() {
        Session owner = sessions.session();
        run(() -> ctx.adminAiService().status(owner));
    }

    private void saveKey() {
        if (input.getText().isBlank()) {
            UI.warn("请填写密钥", "输入新的 DeepSeek API Key 后再保存。");
            return;
        }
        char[] key = input.getText().toCharArray();
        input.clear();
        Session owner = sessions.session();
        run(() -> {
            try {
                return ctx.adminAiService().save(owner, key);
            } finally {
                Arrays.fill(key, '\0');
            }
        });
    }

    private void run(Callable<Status> action) {
        Session owner = sessions.session();
        disableControls(true);
        state.setText("正在读取本机配置…");
        UI.db(action,
                value -> { if (nav.isCurrent(this) && owner == sessions.session()) display(value); },
                error -> {
                    if (nav.isCurrent(this) && owner == sessions.session()) {
                        UI.error("AI 配置操作失败", error);
                        state.setText("请返回并重新打开页面，查看最新状态。");
                        disableControls(true);
                    }
                });
    }

    private void display(Status value) {
        if (!value.supported()) {
            state.setText("当前系统没有可用的 Windows 密钥保管功能，只能使用本地建议。");
        } else if (!value.readable()) {
            state.setText("无法读取本机配置，AI 不可用。可清除旧配置后重新保存。");
        } else if (value.configured()) {
            state.setText(value.enabled()
                    ? "已保存 · 已启用（尚未校验账户额度或联网状态）" : "已保存 · 未启用");
        } else {
            state.setText("未配置 · 未启用");
        }
        input.setDisable(!value.supported() || !value.readable());
        save.setDisable(input.isDisabled());
        save.setText(value.configured() ? "更新密钥" : "保存密钥");
        toggle.setDisable(!value.configured());
        toggle.setText(value.enabled() ? "停用 AI" : "启用 AI");
        toggle.setOnAction(event -> {
            Session owner = sessions.session();
            run(() -> ctx.adminAiService().setEnabled(owner, !value.enabled()));
        });
        clear.setDisable(!value.supported() || (value.readable() && !value.configured()));
    }

    private void disableControls(boolean disabled) {
        input.setDisable(disabled);
        save.setDisable(disabled);
        toggle.setDisable(disabled);
        clear.setDisable(disabled);
    }
}
