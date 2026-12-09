package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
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
 * 求职偏好页(E.9):类别/城市/薪资区间/用工类型/办公偏好/备注。
 * 学生本人可编辑全部内容;老师只读(隐藏编辑控件与授权开关);
 * 管理员可代维护偏好(服务层写审计),但看不到、也改不了授权开关
 * —— 授权开关仅学生本人可见可改(2.2 矩阵)。
 */
public class PreferencePage extends Page {
    private final Label banner = new Label();
    private final ComboBox<JobCategory> categoryBox = new ComboBox<>();
    private final TextField cityField = new TextField();
    private final TextField salaryMinField = new TextField();
    private final TextField salaryMaxField = new TextField();
    private final ComboBox<EmploymentType> employmentBox = new ComboBox<>();
    private final ComboBox<RemotePreference> remoteBox = new ComboBox<>();
    private final TextArea notesArea = new TextArea();
    private final Button saveButton = new Button("保存");
    private final CheckBox shareBox =
            new CheckBox("授权就业指导老师查看我的画像和匹配结果");
    private final Label shareHint = new Label(
            "允许就业指导老师查看我的画像和匹配结果,并为我生成推荐和 AI 建议。"
                    + "保存后立即生效,无需重新登录;关闭后老师立即失去访问权限;"
                    + "授权不影响匹配分数、推荐排序和置信度。");
    private final Label cityHint = new Label("不填写时按中性分计算,不强制必填。");

    private ViewMode viewMode = ViewMode.OWN;
    private long studentId;

    public PreferencePage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        banner.getStyleClass().add("banner-warn");
        banner.setWrapText(true);
        banner.setVisible(false);
        banner.setManaged(false);
        getChildren().add(banner);

        categoryBox.setMaxWidth(Double.MAX_VALUE);
        categoryBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(JobCategory category) {
                return category == null ? "未设置(按中性分计算)" : category.name();
            }

            @Override
            public JobCategory fromString(String string) {
                return null;
            }
        });
        employmentBox.setMaxWidth(Double.MAX_VALUE);
        employmentBox.setConverter(converterOf(EmploymentType::label, "两者皆可"));
        remoteBox.setMaxWidth(Double.MAX_VALUE);
        remoteBox.setConverter(converterOf(RemotePreference::label, "无偏好"));

        cityField.setPromptText("如 广州(20 字内)");
        salaryMinField.setPromptText("最低,如 8000");
        salaryMaxField.setPromptText("最高,如 12000");
        notesArea.setWrapText(true);
        notesArea.setPrefRowCount(3);
        notesArea.setPromptText("补充说明(200 字内);不要填写手机号、邮箱等联系方式");
        cityHint.getStyleClass().add("muted");

        saveButton.getStyleClass().add("btn-primary");
        saveButton.setOnAction(event -> save());

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new Insets(16, 16, 8, 16));
        form.add(caption("目标岗位类别"), 0, 0);
        form.add(categoryBox, 1, 0);
        form.add(caption("期望城市"), 0, 1);
        form.add(cityField, 1, 1);
        form.add(caption("薪资区间(元/月)"), 0, 2);
        HBox salaryBox = new HBox(10, salaryMinField, new Label("至"), salaryMaxField);
        form.add(salaryBox, 1, 2);
        form.add(caption("用工类型"), 0, 3);
        form.add(employmentBox, 1, 3);
        form.add(caption("办公偏好"), 0, 4);
        form.add(remoteBox, 1, 4);
        form.add(caption("备注"), 0, 5);
        form.add(notesArea, 1, 5);
        form.add(cityHint, 1, 6);
        form.add(saveButton, 1, 7);
        getChildren().add(new Card("求职偏好", form));

        shareHint.getStyleClass().add("muted");
        shareHint.setWrapText(true);
        getChildren().add(new Card("隐私与授权", shareBox, shareHint));
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            long id = nav.workingStudentId();
            return new Loaded(id,
                    ctx.studentService().getProfileView(sessions.session(), id),
                    ctx.dictionaryService().listJobCategories());
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        this.studentId = loaded.id();
        this.viewMode = loaded.view().viewMode();
        boolean readOnly = viewMode == ViewMode.READ_ONLY;
        boolean adminEdit = viewMode == ViewMode.ADMIN_EDIT;

        banner.setVisible(adminEdit);
        banner.setManaged(adminEdit);
        if (adminEdit) {
            banner.setText("代维护模式 —— " + loaded.view().student().name()
                    + "(" + loaded.view().student().studentNo()
                    + "):偏好修改会写入审计日志;授权开关仅学生本人可改。");
        }

        List<JobCategory> categories = new ArrayList<>();
        categories.add(null);
        categories.addAll(loaded.categories());
        categoryBox.setItems(FXCollections.observableArrayList(categories));
        employmentBox.setItems(FXCollections.observableArrayList(
                EmploymentType.values()));
        remoteBox.setItems(FXCollections.observableArrayList(
                RemotePreference.values()));

        CareerPreference preference = loaded.view().preference().orElse(null);
        Long categoryId = preference == null ? null : preference.preferredCategoryId();
        JobCategory selected = categoryId == null ? null
                : loaded.categories().stream()
                        .filter(c -> c.id() == categoryId)
                        .findFirst().orElse(null);
        categoryBox.getSelectionModel().select(selected);
        cityField.setText(preference == null || preference.preferredCity() == null
                ? "" : preference.preferredCity());
        salaryMinField.setText(preference == null || preference.salaryMin() == null
                ? "" : String.valueOf(preference.salaryMin()));
        salaryMaxField.setText(preference == null || preference.salaryMax() == null
                ? "" : String.valueOf(preference.salaryMax()));
        employmentBox.getSelectionModel().select(preference == null
                || preference.employmentType() == null
                ? EmploymentType.BOTH : preference.employmentType());
        remoteBox.getSelectionModel().select(preference == null
                || preference.remotePreference() == null
                ? RemotePreference.ANY : preference.remotePreference());
        notesArea.setText(preference == null || preference.notes() == null
                ? "" : preference.notes());
        shareBox.setSelected(loaded.view().student().shareWithAdvisor());

        cityField.setEditable(!readOnly);
        salaryMinField.setEditable(!readOnly);
        salaryMaxField.setEditable(!readOnly);
        notesArea.setEditable(!readOnly);
        categoryBox.setDisable(readOnly);
        employmentBox.setDisable(readOnly);
        remoteBox.setDisable(readOnly);
        saveButton.setVisible(!readOnly);
        saveButton.setManaged(!readOnly);

        boolean own = viewMode == ViewMode.OWN;
        shareBox.setVisible(own);
        shareBox.setManaged(own);
        shareHint.setVisible(own);
        shareHint.setManaged(own);
    }

    // ------------------------------------------------------------ 保存

    private void save() {
        if (viewMode == ViewMode.READ_ONLY) {
            return;
        }
        final Integer salaryMin;
        final Integer salaryMax;
        try {
            salaryMin = parseSalary(salaryMinField, "薪资下限");
            salaryMax = parseSalary(salaryMaxField, "薪资上限");
        } catch (ValidationException e) {
            UI.warn("请检查薪资区间", e.getMessage());
            return;
        }
        if (salaryMin != null && salaryMax != null && salaryMin > salaryMax) {
            UI.warn("薪资范围不对", "薪资下限不能高于上限");
            return;
        }
        final Long categoryId = categoryBox.getValue() == null
                ? null : categoryBox.getValue().id();
        final String city = trimOrNull(cityField);
        final EmploymentType employment = employmentBox.getValue();
        final RemotePreference remote = remoteBox.getValue();
        final String notes = trimOrNull(notesArea);
        final boolean share = shareBox.isSelected();
        final boolean own = viewMode == ViewMode.OWN;
        final long id = studentId;
        Session session = sessions.session();
        UI.db(() -> {
            ctx.studentService().savePreference(session, id, categoryId, city,
                    salaryMin, salaryMax, employment, remote, notes);
            if (own) {
                ctx.studentService().updateShareFlag(session, share);
            }
            return true;
        }, ok -> {
            UI.info("保存成功", own
                    ? "求职偏好已保存,授权设置已更新并立即生效。"
                    : "求职偏好已保存。");
            refresh();
        }, e -> UI.error("保存失败", e));
    }

    /** 空白返回 null;非法(非整数/超范围)抛 ValidationException。 */
    private static Integer parseSalary(TextField field, String name) {
        String text = field.getText();
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            int value = Integer.parseInt(text.trim());
            if (value < 0 || value > 1_000_000) {
                throw new ValidationException(name + "须在 0-1000000 之间");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new ValidationException(name + "请填整数,如 8000");
        }
    }

    // ------------------------------------------------------------ 助手

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    private static String trimOrNull(TextField field) {
        String text = field.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String trimOrNull(TextArea area) {
        String text = area.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static <T> StringConverter<T> converterOf(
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

    private record Loaded(long id, ProfileView view, List<JobCategory> categories) {
    }
}