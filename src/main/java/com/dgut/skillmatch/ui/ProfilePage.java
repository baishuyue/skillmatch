package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService;
import com.dgut.skillmatch.service.StudentService.ViewMode;
import com.dgut.skillmatch.util.ValidationUtils;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 基本信息页(E.4):
 * 三种视角由服务返回的 ViewMode 决定 ——
 * OWN 本人可编辑 / READ_ONLY 辅导员只读(隐藏授权开关) /
 * ADMIN_EDIT 管理员代维护(横幅提示,修改写审计)。
 */
public class ProfilePage extends Page {
    private final Label banner = new Label();
    private final TextField nameField = new TextField();
    private final TextField studentNoField = new TextField();
    private final ComboBox<Major> majorBox = new ComboBox<>();
    private final TextField gradeField = new TextField();
    private final ComboBox<EducationLevel> educationBox = new ComboBox<>();
    private final TextField graduationYearField = new TextField();
    private final TextArea bioArea = new TextArea();
    private final Label accountMode = new Label();
    private final Label shareStatus = new Label();
    private final Label counter = new Label();
    private final Label problem = new Label();
    private final Card recordCard = new Card();
    private final Card privacyCard = new Card();
    private Control invalidField;
    private boolean edited;
    private final Button saveButton = new Button("保存修改");
    private final Label saveHint =
            new Label("个人简介中不要填写手机号、邮箱等联系方式");

    private ViewMode viewMode = ViewMode.READ_ONLY;
    private long studentId;

    public ProfilePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        getStylesheets().add(ProfilePage.class.getResource("/css/rail-record.css").toExternalForm());
        studentNoField.setEditable(false);
        studentNoField.setFocusTraversable(false);
        studentNoField.getStyleClass().add("student-number");
        nameField.setId("profile-name");
        gradeField.setId("profile-grade");
        graduationYearField.setId("profile-graduation-year");
        bioArea.setId("profile-bio");
        gradeField.setPromptText("如 2024 级");
        graduationYearField.setPromptText("4 位数字，如 2028");
        bioArea.setPromptText("介绍你的方向、项目经历或想解决的问题");
        majorBox.setPromptText("未选择");
        bioArea.setWrapText(true);
        bioArea.setPrefRowCount(3);
        educationBox.setMaxWidth(Double.MAX_VALUE);
        majorBox.setMaxWidth(Double.MAX_VALUE);
        educationBox.setItems(FXCollections.observableArrayList(EducationLevel.values()));
        educationBox.setConverter(converter(EducationLevel::label, "本科"));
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

        banner.getStyleClass().add("banner-warn");
        banner.setWrapText(true);
        banner.setVisible(false);
        banner.setManaged(false);
        getChildren().add(banner);

        GridPane form = new GridPane();
        form.setVgap(10);
        form.setHgap(18);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(50);
            form.getColumnConstraints().add(column);
        }
        form.add(field("姓名", nameField), 0, 0);
        form.add(field("学号", studentNoField), 1, 0);
        form.add(field("专业", majorBox), 0, 1);
        form.add(field("学历", educationBox), 1, 1);
        form.add(field("年级", gradeField), 0, 2);
        form.add(field("毕业年份", graduationYearField), 1, 2);

        accountMode.getStyleClass().add("record-stamp");
        counter.getStyleClass().add("record-note");
        bioArea.getStyleClass().add("field");
        bioArea.setPrefColumnCount(18);
        bioArea.textProperty().addListener((o, before, after) -> updateCounter());
        HBox bioHeader = section("个人简介", counter, bioArea);
        bioHeader.getStyleClass().add("ticket-tear");
        saveHint.getStyleClass().add("record-note");
        saveHint.setWrapText(true);
        HBox.setHgrow(saveHint, Priority.ALWAYS);
        saveHint.setMaxWidth(Double.MAX_VALUE);
        saveButton.getStyleClass().add("btn-primary");
        saveButton.setOnAction(event -> save());
        HBox actions = new HBox(10, saveHint, saveButton);
        actions.setAlignment(Pos.CENTER_LEFT);
        actions.managedProperty().bind(saveButton.visibleProperty());
        actions.visibleProperty().bind(saveButton.visibleProperty());
        saveButton.setVisible(false);
        problem.setId("profile-error");
        problem.getStyleClass().add("record-problem");
        problem.setWrapText(true);
        problem.setMaxWidth(Double.MAX_VALUE);
        problem.managedProperty().bind(problem.visibleProperty());
        problem.setVisible(false);
        recordCard.getStyleClass().add("profile-record");
        recordCard.getChildren().addAll(section("学籍信息", accountMode, null), form,
                bioHeader, bioArea, problem, actions);
        recordCard.setDisable(true);

        // 与求职偏好共用唯一的授权编辑入口。档案保存不会写入授权状态。
        Button manage = new Button("管理授权");
        manage.setId("profile-permissions");
        manage.getStyleClass().add("btn-ghost");
        manage.setOnAction(event -> {
            if (viewMode == ViewMode.OWN && (!edited || UI.confirm("前往求职偏好",
                    "尚有未保存的基本信息。放弃这些修改并前往管理授权吗？"))) {
                nav.preference();
            }
        });
        shareStatus.getStyleClass().add("record-note");
        shareStatus.setWrapText(true);
        shareStatus.setMaxWidth(Double.MAX_VALUE);
        shareStatus.setMinWidth(0);
        HBox.setHgrow(shareStatus, Priority.ALWAYS);
        Label privacyTitle = new Label("隐私与授权");
        privacyTitle.getStyleClass().add("record-heading");
        privacyTitle.setMinWidth(Region.USE_PREF_SIZE);
        manage.setMinWidth(Region.USE_PREF_SIZE);
        HBox privacy = new HBox(14, privacyTitle, shareStatus, manage);
        privacy.setAlignment(Pos.CENTER_LEFT);
        privacyCard.getStyleClass().add("record-privacy");
        privacyCard.getChildren().add(privacy);
        getChildren().add(recordCard);

        for (TextInputControl input : List.of(
                nameField, gradeField, graduationYearField, bioArea)) {
            input.textProperty().addListener((o, before, after) -> {
                edited = true;
                if (input == invalidField) {
                    clearProblem();
                }
            });
        }
        majorBox.valueProperty().addListener((o, before, after) -> edited = true);
        educationBox.valueProperty().addListener((o, before, after) -> edited = true);
    }

    private static HBox section(String title, Control end, Control field) {
        Label label = new Label(title);
        label.setLabelFor(field);
        label.getStyleClass().add("record-heading");
        label.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(label, Priority.ALWAYS);
        HBox row = new HBox(10, label, end);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private static HBox field(String title, Control input) {
        Label label = new Label(title);
        label.setMinWidth(65);
        label.getStyleClass().add("form-label");
        label.setLabelFor(input);
        input.getStyleClass().add("field");
        input.setMinWidth(0);
        HBox.setHgrow(input, Priority.ALWAYS);
        HBox row = new HBox(6, label, input);
        row.setMinWidth(0);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void updateCounter() {
        int length = bioArea.getText() == null ? 0 : bioArea.getText().trim().length();
        counter.setText(length + " / " + ValidationUtils.BIO_MAX_LENGTH);
        counter.getStyleClass().remove("over-limit");
        if (length > ValidationUtils.BIO_MAX_LENGTH) {
            counter.getStyleClass().add("over-limit");
        }
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            long id = nav.workingStudentId();
            return new LoadedProfile(id,
                    ctx.studentService().getProfileView(sessions.session(), id),
                    ctx.dictionaryService().listMajors());
        }, this::fill, e -> {
            if (studentId != 0) {
                recordCard.setDisable(false);
                privacyCard.setDisable(false);
            }
            UI.error("加载失败", e);
        });
    }

    private void fill(LoadedProfile loaded) {
        StudentService.ProfileView view = loaded.view();
        Student student = view.student();
        this.studentId = student.id();
        this.viewMode = view.viewMode();

        boolean readOnly = view.viewMode() == ViewMode.READ_ONLY;
        boolean adminEdit = view.viewMode() == ViewMode.ADMIN_EDIT;
        banner.setVisible(adminEdit);
        banner.setManaged(adminEdit);
        if (adminEdit) {
            banner.setText("代维护模式 —— " + student.name() + "(" + student.studentNo()
                    + "):你的修改会写入审计日志");
        }

        nameField.setText(student.name());
        studentNoField.setText(student.studentNo());
        gradeField.setText(student.grade() == null ? "" : student.grade());
        graduationYearField.setText(student.graduationYear() == null
                ? "" : String.valueOf(student.graduationYear()));
        bioArea.setText(student.bio() == null ? "" : student.bio());
        educationBox.getSelectionModel().select(student.educationLevel());

        List<Major> majors = new ArrayList<>();
        majors.add(null);
        majors.addAll(loaded.majors());
        majorBox.setItems(FXCollections.observableArrayList(majors));
        Major selected = null;
        if (student.majorId() != null) {
            selected = loaded.majors().stream()
                    .filter(m -> m.id() == student.majorId())
                    .findFirst().orElse(null);
        }
        majorBox.getSelectionModel().select(selected);

        boolean own = viewMode == ViewMode.OWN;
        accountMode.setText(own ? "本人填写" : (readOnly ? "只读" : "代维护"));
        getChildren().remove(privacyCard);
        if (own) {
            shareStatus.setText(student.shareWithAdvisor()
                    ? "已授权老师查看画像和匹配结果、生成推荐和 AI 建议。"
                    : "未授权老师查看画像和匹配结果。");
            getChildren().add(privacyCard);
        }
        edited = false;
        clearProblem();
        updateCounter();
        recordCard.setDisable(false);
        privacyCard.setDisable(false);

        nameField.setEditable(!readOnly);
        gradeField.setEditable(!readOnly);
        graduationYearField.setEditable(!readOnly);
        bioArea.setEditable(!readOnly);
        majorBox.setDisable(readOnly);
        educationBox.setDisable(readOnly);
        saveButton.setVisible(!readOnly);
        counter.setVisible(!readOnly);
    }

    private void save() {
        if (viewMode == ViewMode.READ_ONLY || recordCard.isDisabled()) {
            return;
        }
        clearProblem();
        String name = trim(nameField);
        String grade = trimOrNull(gradeField);
        String yearText = trimOrNull(graduationYearField);
        String bio = trimOrNull(bioArea);
        if (!validate(nameField, () -> ValidationUtils.requireRealName(name))
                || !validate(gradeField, () -> ValidationUtils.requireMaxLength(
                        grade, "年级", ValidationUtils.GRADE_MAX_LENGTH))) {
            return;
        }
        if (yearText != null && !yearText.matches("\\d{4}")) {
            showProblem(graduationYearField, "毕业年份请填 4 位数字，如 2028");
            return;
        }
        final Integer graduationYear = yearText == null ? null : Integer.valueOf(yearText);
        if (!validate(graduationYearField, () -> ValidationUtils.requireGraduationYear(graduationYear))
                || !validate(bioArea, () -> ValidationUtils.requireMaxLength(
                        bio, "个人简介", ValidationUtils.BIO_MAX_LENGTH))) {
            return;
        }
        final Long majorId = majorBox.getValue() == null ? null : majorBox.getValue().id();
        final EducationLevel education = educationBox.getValue();
        Session session = sessions.session();
        boolean adminEdit = viewMode == ViewMode.ADMIN_EDIT;
        long id = studentId;
        recordCard.setDisable(true);
        privacyCard.setDisable(true);
        UI.db(() -> {
            if (adminEdit) {
                ctx.studentService().adminUpdateProfile(session, id, name,
                        majorId, grade, education, graduationYear, bio);
            } else {
                ctx.studentService().updateOwnProfile(session, name, majorId,
                        grade, education, graduationYear, bio);
            }
            return true;
        }, ok -> {
            UI.info("保存成功", "基本信息已更新。");
            refresh();
        }, e -> {
            recordCard.setDisable(false);
            privacyCard.setDisable(false);
            UI.error("保存失败", e);
        });
    }

    private boolean validate(Control field, Runnable check) {
        try {
            check.run();
            return true;
        } catch (ValidationException e) {
            showProblem(field, e.getMessage());
            return false;
        }
    }

    private void showProblem(Control field, String message) {
        invalidField = field;
        field.getStyleClass().add("invalid-field");
        field.setAccessibleHelp(message);
        problem.setText(message);
        problem.setVisible(true);
        field.requestFocus();
    }

    private void clearProblem() {
        if (invalidField != null) {
            invalidField.getStyleClass().remove("invalid-field");
            invalidField.setAccessibleHelp(null);
            invalidField = null;
        }
        problem.setVisible(false);
    }

    private static String trim(TextField field) {
        String text = field.getText();
        return text == null ? "" : text.trim();
    }

    private static String trimOrNull(TextField field) {
        String text = field.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String trimOrNull(TextArea area) {
        String text = area.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static <T> StringConverter<T> converter(
            Function<T, String> label, String nullText) {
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

    private record LoadedProfile(long id, StudentService.ProfileView view,
                                 List<Major> majors) {
    }
}