package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.service.AuthService;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 注册页(E.2):学生自助注册;本地校验 → 服务端校验(VAL-001) → 创建账号与档案。 */
public class RegisterController {
    private final AppContext ctx;
    private final SessionManager sessions;
    private final Supplier<List<Major>> loadMajors;

    @FXML
    private TextField usernameField;
    @FXML
    private PasswordField passwordField;
    @FXML
    private PasswordField confirmField;
    @FXML
    private TextField studentNoField;
    @FXML
    private TextField nameField;
    @FXML
    private ComboBox<Major> majorBox;
    @FXML
    private TextField gradeField;
    @FXML
    private ComboBox<EducationLevel> educationBox;
    @FXML
    private TextField graduationYearField;
    @FXML
    private TextArea bioArea;
    @FXML
    private Label errorLabel;
    @FXML
    private Button registerButton;
    @FXML
    private Hyperlink loginLink;
    @FXML
    private ScrollPane formScroll;

    public RegisterController(AppContext ctx, SessionManager sessions) {
        this(ctx, sessions, () -> ctx.dictionaryService().listMajors());
    }

    // 仅供包内测试注入字典。生产 FXML 仍通过上面的双参数构造器读取真实专业。
    RegisterController(AppContext ctx, SessionManager sessions, Supplier<List<Major>> loadMajors) {
        this.loadMajors = loadMajors;
        this.ctx = ctx;
        this.sessions = sessions;
    }

    @FXML
    private void initialize() {
        loginLink.disableProperty().bind(registerButton.disableProperty());
        educationBox.setItems(FXCollections.observableArrayList(EducationLevel.values()));
        educationBox.setConverter(toStringConverter(EducationLevel::label, "本科"));
        educationBox.getSelectionModel().selectFirst();

        majorBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Major major) {
                return major == null ? "未选择" : major.name();
            }

            @Override
            public Major fromString(String string) {
                return null;
            }
        });
        UI.db(loadMajors::get,
                majors -> {
                    List<Major> items = new ArrayList<>();
                    items.add(null);
                    items.addAll(majors);
                    majorBox.setItems(FXCollections.observableArrayList(items));
                    majorBox.getSelectionModel().selectFirst();
                });
    }

    @FXML
    private void register() {
        hideError();
        String username = trim(usernameField);
        String password = passwordField.getText();
        String confirm = confirmField.getText();
        String studentNo = trim(studentNoField);
        String name = trim(nameField);
        String grade = trim(gradeField);
        String yearText = trim(graduationYearField);
        String bio = trim(bioArea);

        if (username.isBlank()) {
            showError("请输入用户名");
            return;
        }
        if (password == null || password.isBlank()) {
            showError("请输入密码");
            return;
        }
        if (confirm == null || !password.equals(confirm)) {
            showError("两次输入的密码不一致");
            return;
        }
        if (studentNo.isBlank()) {
            showError("请输入学号");
            return;
        }
        if (name.isBlank()) {
            showError("请输入姓名");
            return;
        }
        if (!yearText.isBlank() && !yearText.matches("\\d{4}")) {
            showError("毕业年份请填 4 位数字,如 2028");
            return;
        }
        final Integer graduationYear = yearText.isBlank() ? null
                : Integer.valueOf(yearText);
        Major major = majorBox.getValue();
        Long majorId = major == null ? null : major.id();
        EducationLevel education = educationBox.getValue() == null
                ? EducationLevel.BACHELOR : educationBox.getValue();

        registerButton.setDisable(true);
        AuthService auth = ctx.authService();
        UI.db(() -> auth.register(username, password, studentNo, name, majorId,
                        grade, education, graduationYear, bio),
                id -> {
                    UI.info("注册成功", "账号已创建,请使用新账号登录。");
                    ctx.navigator().showLogin();
                },
                e -> {
                    registerButton.setDisable(false);
                    showError(UI.text(e));
                });
    }

    @FXML
    private void goLogin() {
        ctx.navigator().showLogin();
    }

    private static String trim(TextField field) {
        String text = field.getText();
        return text == null ? "" : text.trim();
    }

    private static String trim(TextArea area) {
        String text = area.getText();
        return text == null ? "" : text.trim();
    }

    private static <T> StringConverter<T> toStringConverter(
            java.util.function.Function<T, String> label, String nullText) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? nullText : label.apply(value);
            }

            @Override
            public T fromString(String string) {
                return null;
            }
        };
    }

    private void showError(String message) {
        formScroll.setVvalue(0);
        errorLabel.setText(message);
        errorLabel.setManaged(true);
        errorLabel.setVisible(true);
    }

    private void hideError() {
        errorLabel.setManaged(false);
        errorLabel.setVisible(false);
    }
}