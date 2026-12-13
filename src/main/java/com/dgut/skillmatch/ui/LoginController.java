package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.service.AuthService;
import com.dgut.skillmatch.service.Session;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;

/** 登录页(E.1):校验非空 → 后台登录 → 成功进主布局,失败显示可读错误。 */
public class LoginController {
    private final AppContext ctx;
    private final SessionManager sessions;

    @FXML
    private TextField usernameField;
    @FXML
    private PasswordField passwordField;
    @FXML
    private Label errorLabel;
    @FXML
    private Button loginButton;
    @FXML
    private Hyperlink registerLink;

    public LoginController(AppContext ctx, SessionManager sessions) {
        this.ctx = ctx;
        this.sessions = sessions;
    }

    @FXML
    private void initialize() {
        registerLink.disableProperty().bind(loginButton.disableProperty());
        Platform.runLater(usernameField::requestFocus);
    }

    @FXML
    private void login() {
        if (loginButton.isDisabled()) {
            return;
        }
        String username = usernameField.getText();
        String password = passwordField.getText();
        hideError();
        if (username == null || username.isBlank()) {
            showError("请输入用户名");
            usernameField.requestFocus();
            return;
        }
        if (password == null || password.isBlank()) {
            showError("请输入密码");
            passwordField.requestFocus();
            return;
        }
        loginButton.setDisable(true);
        loginButton.setText("登录中…");
        AuthService auth = ctx.authService();
        UI.db(() -> auth.login(username.trim(), password),
                this::onLoginSuccess,
                this::onLoginFailure);
    }

    private void onLoginSuccess(Session session) {
        sessions.login(session);
        ctx.navigator().openMain();
    }

    private void onLoginFailure(Throwable e) {
        loginButton.setDisable(false);
        loginButton.setText("登录");
        showError(UI.text(e));
    }

    private void showError(String message) {
        errorLabel.setText(message);
        errorLabel.setManaged(true);
        errorLabel.setVisible(true);
    }

    private void hideError() {
        errorLabel.setManaged(false);
        errorLabel.setVisible(false);
    }

    @FXML
    private void goRegister() {
        ctx.navigator().showRegister();
    }
}