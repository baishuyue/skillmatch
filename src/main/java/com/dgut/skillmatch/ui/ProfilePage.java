package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService;
import com.dgut.skillmatch.service.StudentService.ViewMode;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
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
    private final CheckBox shareBox =
            new CheckBox("允许就业指导老师查看我的画像(用于辅导)");
    private final Label shareHint = new Label("关闭后,就业指导老师将无法查看你的画像数据;"
            + "老师只能看到你授权开放的部分。");
    private final Button saveButton = new Button("保存修改");
    private final Label saveHint =
            new Label("个人简介中不要填写手机号、邮箱等联系方式");

    private ViewMode viewMode = ViewMode.OWN;
    private long studentId;

    public ProfilePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        studentNoField.setEditable(false);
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
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.add(caption("姓名"), 0, 0);
        form.add(nameField, 1, 0);
        form.add(caption("学号"), 0, 1);
        form.add(studentNoField, 1, 1);
        form.add(caption("专业"), 0, 2);
        form.add(majorBox, 1, 2);
        form.add(caption("年级"), 0, 3);
        form.add(gradeField, 1, 3);
        form.add(caption("学历"), 0, 4);
        form.add(educationBox, 1, 4);
        form.add(caption("毕业年份"), 0, 5);
        form.add(graduationYearField, 1, 5);
        form.add(caption("个人简介"), 0, 6);
        form.add(bioArea, 1, 6);
        saveHint.getStyleClass().add("muted");
        form.add(saveHint, 1, 7);

        saveButton.getStyleClass().add("btn-primary");
        saveButton.setOnAction(event -> save());
        HBox actions = new HBox(10, saveButton);
        actions.setPadding(new Insets(2, 0, 0, 0));
        form.add(actions, 1, 8);

        getChildren().add(new Card("基本信息", form));

        shareHint.getStyleClass().add("muted");
        shareHint.setWrapText(true);
        getChildren().add(new Card("隐私与授权", shareBox, shareHint));
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            long id = nav.workingStudentId();
            return new LoadedProfile(id,
                    ctx.studentService().getProfileView(sessions.session(), id),
                    ctx.dictionaryService().listMajors());
        }, this::fill, e -> UI.error("加载失败", e));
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
        gradeField.setText(UI.orDash(student.grade()));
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

        shareBox.setSelected(student.shareWithAdvisor());
        shareBox.setVisible(viewMode == ViewMode.OWN);
        shareBox.setManaged(viewMode == ViewMode.OWN);
        shareHint.setVisible(viewMode == ViewMode.OWN);
        shareHint.setManaged(viewMode == ViewMode.OWN);

        nameField.setEditable(!readOnly);
        gradeField.setEditable(!readOnly);
        graduationYearField.setEditable(!readOnly);
        bioArea.setEditable(!readOnly);
        majorBox.setDisable(readOnly);
        educationBox.setDisable(readOnly);
        saveButton.setVisible(!readOnly);
        saveButton.setManaged(!readOnly);
        saveHint.setVisible(!readOnly);
        saveHint.setManaged(!readOnly);
    }

    private void save() {
        String name = trim(nameField);
        String grade = trimOrNull(gradeField);
        String yearText = trimOrNull(graduationYearField);
        String bio = trimOrNull(bioArea);
        if (name.isBlank()) {
            UI.warn("请填写姓名", "姓名不能为空");
            return;
        }
        if (yearText != null && !yearText.matches("\\d{4}")) {
            UI.warn("毕业年份格式不对", "毕业年份请填 4 位数字,如 2028");
            return;
        }
        final Long majorId = majorBox.getValue() == null ? null : majorBox.getValue().id();
        final EducationLevel education = educationBox.getValue();
        final Integer graduationYear = yearText == null ? null : Integer.valueOf(yearText);
        final String finalName = name;
        final String finalGrade = grade;
        final String finalBio = bio;
        Session session = sessions.session();

        UI.db(() -> {
            if (viewMode == ViewMode.ADMIN_EDIT) {
                ctx.studentService().adminUpdateProfile(session, studentId, finalName,
                        majorId, finalGrade, education, graduationYear, finalBio);
            } else {
                ctx.studentService().updateOwnProfile(session, finalName, majorId,
                        finalGrade, education, graduationYear, finalBio);
            }
            return true;
        }, ok -> {
            UI.info("保存成功", "基本信息已更新。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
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