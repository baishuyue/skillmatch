package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.repository.JobDao.KeywordScope;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** 输入草稿。组合框立即搜索，文本以回车或搜索提交；导出与订阅不直接读取草稿。 */
final class JobFilters extends VBox {
    static final int PAGE_SIZE = 10;
    private final TextField keyword = input("query", "岗位、单位或技能", 165, 300);
    private final TextField city = input("city", "城市", 82, 132);
    private final TextField min = input("min", "下限", 76, 95);
    private final TextField max = input("max", "上限", 76, 95);
    private final ComboBox<JobCategory> category = box("category", "全部分类", 108, JobCategory::name);
    private final ComboBox<EmploymentType> employment =
            box("employment", "用工不限", 100, EmploymentType::label);
    private final ComboBox<WorkMode> mode = box("work", "办公不限", 100, WorkMode::label);
    private final ComboBox<Sort> sort = new ComboBox<>();
    private final Button submit = button("search", "搜索", "btn-primary");
    private final Button reset = button("reset", "重置", "register-link");
    private boolean restoring;

    JobFilters(Runnable search, Runnable edited, Button subscribe, Button export) {
        super(8);
        keyword.setTooltip(new Tooltip("岗位名称、单位、描述和职责支持包含搜索，技能按完整名称匹配。"));
        city.setTooltip(new Tooltip("按城市全名匹配，例如广州"));
        min.setAccessibleText("月薪下限（元）");
        max.setAccessibleText("月薪上限（元）");
        String salaryHint = "单位：元/月。不限的一端可留空，区间有交集的岗位和面议岗位都会保留。";
        min.setTooltip(new Tooltip(salaryHint));
        max.setTooltip(new Tooltip(salaryHint));
        employment.getItems().addAll(EmploymentType.values());
        mode.getItems().addAll(WorkMode.values());
        sort.setId("jobs-sort");
        sort.setAccessibleText("全部结果排序");
        sort.getItems().addAll(Sort.values());
        sort.setMinWidth(126);
        sort.setPrefWidth(158);
        sort.setMaxWidth(200);
        HBox.setHgrow(sort, Priority.ALWAYS);
        submit.setOnAction(event -> search.run());
        reset.setOnAction(event -> {
            restore(null);
            search.run();
            keyword.requestFocus();
        });
        Label pay = new Label("月薪");
        Label to = new Label("至");
        pay.setMinWidth(Region.USE_PREF_SIZE);
        to.setMinWidth(Region.USE_PREF_SIZE);
        HBox salary = new HBox(4, pay, min, to, max);
        salary.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(salary, Priority.ALWAYS);
        // 外层页面按视口适配。小于两行控件的可读宽度时，薪资与附加操作独立成行。
        setMinWidth(0);
        HBox actions = line(export);
        if (subscribe != null) actions.getChildren().add(0, subscribe);
        HBox top = line(keyword, city, submit, reset, actions);
        HBox bottom = line(category, employment, mode, salary, sort);
        HBox extra = line();
        extra.managedProperty().bind(extra.visibleProperty());
        extra.setVisible(false);
        getChildren().addAll(top, bottom, extra);
        widthProperty().addListener((o, before, width) -> {
            boolean compact = width.doubleValue() < 665;
            if (compact == extra.isVisible()) return;
            if (compact) {
                top.getChildren().remove(actions);
                bottom.getChildren().remove(salary);
                extra.getChildren().setAll(salary, actions);
            } else {
                extra.getChildren().clear();
                top.getChildren().add(actions);
                bottom.getChildren().add(3, salary);
            }
            extra.setVisible(compact);
        });
        for (TextField field : List.of(keyword, city, min, max)) {
            field.setOnAction(e -> submit.fire());
            field.textProperty().addListener((o, a, b) -> {
                if (!restoring) edited.run();
            });
        }
        for (ComboBox<?> field : List.of(category, employment, mode, sort)) {
            field.valueProperty().addListener((o, a, b) -> {
                if (!restoring) search.run();
            });
        }
        setDisable(true);
    }

    void populate(List<JobCategory> categories, JobSearch saved) {
        category.getItems().addAll(categories);
        restore(saved);
        setDisable(false);
    }

    void reset() {
        reset.fire();
    }

    void focusSearch() {
        keyword.requestFocus();
        keyword.selectAll();
    }

    private void restore(JobSearch q) {
        restoring = true;
        try {
            keyword.setText(q == null ? "" : Objects.toString(q.keyword(), ""));
            city.setText(q == null ? "" : Objects.toString(q.city(), ""));
            min.setText(q == null ? "" : Objects.toString(q.salaryMin(), ""));
            max.setText(q == null ? "" : Objects.toString(q.salaryMax(), ""));
            employment.setValue(q == null ? null : EmploymentType.fromDb(q.employmentType()));
            mode.setValue(q == null ? null : WorkMode.fromDb(q.workMode()));
            category.setValue(q == null || q.categoryId() == null ? null : category.getItems().stream()
                    .filter(c -> c != null && c.id() == q.categoryId()).findFirst().orElse(null));
            sort.setValue(q == null ? Sort.NEWEST : Arrays.stream(Sort.values())
                    .filter(s -> s.field.equals(q.sortField()) && s.dir.equals(q.sortDir()))
                    .findFirst().orElse(Sort.NEWEST));
        } finally {
            restoring = false;
        }
    }

    JobSearch query(int page) {
        Sort order = sort.getValue();
        return new JobSearch(trim(keyword), category.getValue() == null ? null : category.getValue().id(),
                trim(city), name(employment.getValue()), name(mode.getValue()), order.field, order.dir,
                page, PAGE_SIZE, amount(trim(min)), amount(trim(max)), KeywordScope.TEXT_AND_REQUIREMENTS);
    }

    static JobSearch fromAlert(AlertConditions alert) {
        var remote = alert.remotePreference();
        return new JobSearch(null, alert.categoryId(), alert.city(), name(alert.employmentType()),
                name(remote == null ? null : remote.toWorkMode()), "published_at", "DESC", 1, PAGE_SIZE,
                alert.salaryMin(), alert.salaryMax(), KeywordScope.TEXT_AND_REQUIREMENTS);
    }

    static AlertConditions asAlert(JobSearch q) {
        return new AlertConditions(q.categoryId(), q.city(), q.salaryMin(), q.salaryMax(),
                EmploymentType.fromDb(q.employmentType()), RemotePreference.fromWorkMode(WorkMode.fromDb(q.workMode())));
    }

    static Integer amount(String raw) {
        if (raw == null) return null;
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            throw new ValidationException("月薪请填写 0 至 1000000 之间的整数，单位为元。");
        }
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String trim(TextField input) {
        String text = input.getText();
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static HBox line(Region... fields) {
        HBox line = new HBox(8, fields);
        line.setAlignment(Pos.CENTER_LEFT);
        line.getStyleClass().add("toolbar");
        return line;
    }

    static Button button(String id, String text, String style) {
        Button button = new Button(text);
        button.setId("jobs-" + id);
        button.getStyleClass().add(style);
        button.setMinWidth(Region.USE_PREF_SIZE);
        return button;
    }

    private static TextField input(String id, String prompt, int min, int pref) {
        TextField field = new TextField();
        field.setId("jobs-" + id);
        field.setPromptText(prompt);
        field.setAccessibleText(prompt);
        field.setMinWidth(min);
        field.setPrefWidth(pref);
        if (!"query".equals(id)) field.setMaxWidth(pref * 1.6);
        HBox.setHgrow(field, Priority.ALWAYS);
        return field;
    }

    private static <T> ComboBox<T> box(String id, String all, int min, Function<T, String> label) {
        ComboBox<T> box = new ComboBox<>();
        box.setId("jobs-" + id);
        box.setAccessibleText(all);
        box.getItems().add(null);
        box.setPromptText(all);
        box.setMinWidth(min);
        box.setPrefWidth(min + 40);
        box.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(box, Priority.ALWAYS);
        box.setConverter(new StringConverter<>() {
            @Override public String toString(T value) { return value == null ? all : label.apply(value); }
            @Override public T fromString(String string) { return null; }
        });
        return box;
    }

    private enum Sort {
        NEWEST("最新发布", "published_at", "DESC"),
        HIGH("起薪从高到低", "salary_min", "DESC"),
        LOW("起薪从低到高", "salary_min", "ASC"),
        COMPANY("按单位名称", "company_name", "ASC"),
        TITLE("按岗位名称", "title", "ASC");

        final String label;
        final String field;
        final String dir;

        Sort(String label, String field, String dir) {
            this.label = label;
            this.field = field;
            this.dir = dir;
        }

        @Override public String toString() { return label; }
    }
}
