package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.service.AuditQueryService;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.JobService.JobPage;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.CsvExporter;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 岗位库页(E.10):搜索栏(关键词/类别/城市/用工/办公/排序)+ 岗位表格 + 分页。
 * 双击岗位行进入详情;已发布岗位对全部登录角色可见。
 */
public class JobListPage extends Page {
    private static final int PAGE_SIZE = 10;
    /** F-06:CSV 导出上限(与审计/AI 用量导出同口径)。 */
    private static final int EXPORT_MAX_ROWS = AuditQueryService.EXPORT_MAX_ROWS;
    /** F-06:岗位 CSV 列头(用人单位口径)。 */
    private static final List<String> JOB_CSV_HEADERS = List.of(
            "岗位名称", "类别", "用人单位", "城市", "月薪", "用工", "办公", "发布时间");

    private final TextField keywordField = new TextField();
    private final ComboBox<JobCategory> categoryBox = new ComboBox<>();
    private final TextField cityField = new TextField();
    private final ComboBox<EmploymentType> employmentBox = new ComboBox<>();
    private final ComboBox<WorkMode> workModeBox = new ComboBox<>();
    private final ComboBox<SortOption> sortBox = new ComboBox<>();
    private final Button searchButton = new Button("搜索");
    private final Button resetButton = new Button("重置");
    private final Button subscribeButton = new Button("保存为订阅");
    private final Button exportButton = new Button("导出 CSV");
    private final TableView<JobSummary> table = new TableView<>();
    private final Button prevButton = new Button("上一页");
    private final Button nextButton = new Button("下一页");
    private final Label pageLabel = new Label();

    private int page = 1;
    private int totalPages = 1;
    /** F-04 初始订阅条件(首页提醒/我的订阅跳转带入;refresh 时套用一次)。 */
    private AlertConditions initialFilter;

    public JobListPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    /** F-04:带订阅条件预填进入岗位库。 */
    public JobListPage(AppContext ctx, SessionManager sessions, AlertConditions initialFilter) {
        super(ctx, sessions);
        this.initialFilter = initialFilter;
    }

    @Override
    protected void build() {
        keywordField.setPromptText("岗位、单位或关键词");
        keywordField.setPrefWidth(206);
        cityField.setPromptText("城市，如广州");
        cityField.setPrefWidth(110);
        categoryBox.setPrefWidth(140);
        categoryBox.setConverter(converter(JobCategory::name, "全部分类"));
        employmentBox.setPrefWidth(116);
        employmentBox.getItems().add(null);
        employmentBox.getItems().addAll(EmploymentType.values());
        employmentBox.setConverter(converter(EmploymentType::label, "用工不限"));
        workModeBox.setPrefWidth(116);
        workModeBox.getItems().add(null);
        workModeBox.getItems().addAll(WorkMode.values());
        workModeBox.setConverter(converter(WorkMode::label, "办公不限"));
        sortBox.setPrefWidth(144);
        sortBox.getItems().addAll(
                new SortOption("最新发布", "published_at", "DESC"),
                new SortOption("薪资从高到低", "salary_min", "DESC"),
                new SortOption("薪资从低到高", "salary_min", "ASC"),
                new SortOption("用人单位名称", "company_name", "ASC"),
                new SortOption("岗位名称", "title", "ASC"));
        sortBox.getSelectionModel().selectFirst();

        searchButton.getStyleClass().add("btn-primary");
        resetButton.getStyleClass().add("btn-ghost");
        searchButton.setOnAction(event -> {
            page = 1;
            load();
        });
        resetButton.setOnAction(event -> {
            keywordField.clear();
            cityField.clear();
            categoryBox.getSelectionModel().selectFirst();
            employmentBox.getSelectionModel().selectFirst();
            workModeBox.getSelectionModel().selectFirst();
            sortBox.getSelectionModel().selectFirst();
            page = 1;
            load();
        });

        keywordField.setOnAction(event -> searchButton.fire());
        cityField.setOnAction(event -> searchButton.fire());
        FlowPane searchBar = new FlowPane(10, 10);
        searchBar.setMinHeight(FlowPane.USE_PREF_SIZE);
        searchBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        searchBar.getStyleClass().add("toolbar");
        searchBar.getChildren().addAll(keywordField, categoryBox, cityField,
                employmentBox, workModeBox, sortBox, searchButton, resetButton);
        if (sessions.role() == Role.STUDENT) {
            // F-04:学生把当前筛选条件保存为岗位订阅(仅本人;老师/管理员不可代存)。
            subscribeButton.getStyleClass().add("btn-ghost");
            subscribeButton.setOnAction(event -> saveSubscription());
            searchBar.getChildren().add(subscribeButton);
        }
        // F-06:当前筛选结果导出 CSV(全部登录角色;写导出审计 JOB_LIST_EXPORT)。
        exportButton.getStyleClass().add("btn-ghost");
        exportButton.setOnAction(event -> exportCsv());
        searchBar.getChildren().add(exportButton);

        TableColumn<JobSummary, String> titleCol =
                Tables.column("岗位名称", 190, JobSummary::title);
        TableColumn<JobSummary, String> categoryCol =
                Tables.column("类别", 110, JobSummary::categoryName);
        TableColumn<JobSummary, String> companyCol =
                Tables.column("用人单位", 140, JobSummary::companyName);
        TableColumn<JobSummary, String> cityCol =
                Tables.column("城市", 80, JobSummary::city);
        TableColumn<JobSummary, String> salaryCol =
                Tables.column("月薪", 130, this::salaryText);
        TableColumn<JobSummary, String> employmentCol =
                Tables.column("用工", 90, s -> s.employmentType().label());
        TableColumn<JobSummary, String> modeCol =
                Tables.column("办公", 80, s -> s.workMode().label());
        TableColumn<JobSummary, String> publishedCol =
                Tables.column("发布时间", 140, s -> UI.dateTime(s.publishedAt()));
        table.getColumns().addAll(titleCol, categoryCol, companyCol, cityCol,
                salaryCol, employmentCol, modeCol, publishedCol);
        Tables.setup(table, "没有符合条件的岗位,试试放宽筛选条件");
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                JobSummary selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    nav.jobDetail(selected.id());
                }
            }
        });

        Label hint = new Label(sessions.role() == Role.STUDENT
                ? "双击岗位查看详情，记录求职进度或收藏岗位。"
                : "双击岗位查看详情和技能要求。");
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");

        HBox pager = new HBox(10);
        pager.getStyleClass().add("pager");
        prevButton.getStyleClass().add("btn-ghost");
        nextButton.getStyleClass().add("btn-ghost");
        prevButton.setOnAction(event -> {
            if (page > 1) {
                page--;
                load();
            }
        });
        nextButton.setOnAction(event -> {
            if (page < totalPages) {
                page++;
                load();
            }
        });
        pager.getChildren().addAll(prevButton, pageLabel, nextButton);

        Card card = new Card("岗位筛选", searchBar);
        if (sessions.comparison() != null) {
            card.getChildren().add(new JobComparisonTray(ctx, sessions, table, JobSummary::id));
        }
        card.getChildren().addAll(table, pager);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(card);
        getChildren().add(hint);
    }

    @Override
    public void refresh() {
        if (categoryBox.getItems().isEmpty()) {
            UI.db(() -> ctx.dictionaryService().listJobCategories(), categories -> {
                List<JobCategory> items = new ArrayList<>();
                items.add(null);
                items.addAll(categories);
                categoryBox.setItems(FXCollections.observableArrayList(items));
                categoryBox.getSelectionModel().selectFirst();
                applyInitialFilter();
                load();
            }, e -> UI.error("加载失败", e));
        } else {
            applyInitialFilter();
            load();
        }
    }

    private void load() {
        String keyword = trimOrNull(keywordField);
        Long categoryId = categoryBox.getValue() == null ? null
                : categoryBox.getValue().id();
        String city = trimOrNull(cityField);
        String employment = employmentBox.getValue() == null ? null
                : employmentBox.getValue().name();
        String workMode = workModeBox.getValue() == null ? null
                : workModeBox.getValue().name();
        SortOption sort = sortBox.getValue();
        String sortField = sort == null ? "published_at" : sort.field();
        String sortDir = sort == null ? "DESC" : sort.dir();
        int current = page;
        Session session = sessions.session();
        UI.db(() -> ctx.jobService().searchPublishedJobs(session,
                new JobSearch(keyword, categoryId, city, employment, workMode,
                        sortField, sortDir, current, PAGE_SIZE)),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(JobPage result) {
        totalPages = result.totalPages();
        table.setItems(FXCollections.observableArrayList(result.jobs()));
        prevButton.setDisable(page <= 1);
        nextButton.setDisable(page >= totalPages);
        pageLabel.setText("第 " + page + " / " + totalPages + " 页 · 共 "
                + result.total() + " 条");
    }

    /** F-04:套用带入的订阅条件(只套一次;类别下拉须先装载)。 */
    private void applyInitialFilter() {
        if (initialFilter == null) {
            return;
        }
        cityField.setText(initialFilter.city() == null ? "" : initialFilter.city());
        if (initialFilter.employmentType() != null) {
            employmentBox.getSelectionModel().select(initialFilter.employmentType());
        } else {
            employmentBox.getSelectionModel().selectFirst();
        }
        WorkMode mode = initialFilter.remotePreference() == null
                ? null : initialFilter.remotePreference().toWorkMode();
        if (mode != null) {
            workModeBox.getSelectionModel().select(mode);
        } else {
            workModeBox.getSelectionModel().selectFirst();
        }
        if (initialFilter.categoryId() != null) {
            categoryBox.getItems().stream()
                    .filter(c -> c != null && c.id() == initialFilter.categoryId())
                    .findFirst()
                    .ifPresent(c -> categoryBox.getSelectionModel().select(c));
        }
        initialFilter = null;
    }

    /** F-06:当前筛选结果导出 CSV(最多前 {@link #EXPORT_MAX_ROWS} 条;写导出审计)。 */
    private void exportCsv() {
        File file = FileSaver.pickSaveFile(this, "岗位库.csv", "CSV 文件");
        if (file == null) {
            return;
        }
        String keyword = trimOrNull(keywordField);
        Long categoryId = categoryBox.getValue() == null ? null : categoryBox.getValue().id();
        String city = trimOrNull(cityField);
        String employment = employmentBox.getValue() == null ? null
                : employmentBox.getValue().name();
        String workMode = workModeBox.getValue() == null ? null
                : workModeBox.getValue().name();
        SortOption sort = sortBox.getValue();
        String sortField = sort == null ? "published_at" : sort.field();
        String sortDir = sort == null ? "DESC" : sort.dir();
        Session session = sessions.session();
        UI.db(() -> {
            JobPage page = ctx.jobService().searchPublishedJobs(session,
                    new JobSearch(keyword, categoryId, city, employment, workMode,
                            sortField, sortDir, 1, EXPORT_MAX_ROWS));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("keyword", keyword);
            detail.put("categoryId", categoryId);
            detail.put("city", city);
            detail.put("employmentType", employment);
            detail.put("workMode", workMode);
            detail.put("resultCount", page.jobs().size());
            detail.put("maxRows", EXPORT_MAX_ROWS);
            // 取数已过 requireLogin;导出统一经 ExportAuditService 留痕。
            ctx.exportAuditService().logExport(session, "JOB_LIST_EXPORT",
                    "jobs", null, detail);
            return page;
        }, result -> {
            List<List<String>> rows = result.jobs().stream()
                    .map(this::jobCsvRow)
                    .toList();
            String csv = CsvExporter.export(JOB_CSV_HEADERS, rows);
            try {
                FileSaver.writeText(file, csv);
            } catch (IOException e) {
                UI.error("导出失败", e);
                return;
            }
            String message = "已导出 " + rows.size() + " 条岗位到:" + file.getName();
            if (result.total() > rows.size()) {
                message += "(筛选命中 " + result.total()
                        + " 条,仅导出前 " + rows.size() + " 条)";
            }
            UI.info("导出成功", message);
        }, e -> UI.error("导出失败", e));
    }

    /** 岗位行 → CSV 单元格(月薪与表格同口径文本)。 */
    private List<String> jobCsvRow(JobSummary job) {
        return List.of(
                job.title(),
                job.categoryName(),
                job.companyName(),
                job.city(),
                salaryText(job),
                job.employmentType() == null ? "" : job.employmentType().label(),
                job.workMode() == null ? "" : job.workMode().label(),
                UI.dateTime(job.publishedAt()));
    }

    /** F-04:把当前筛选条件保存为订阅(同条件已有订阅则不重复保存)。 */
    private void saveSubscription() {
        AlertConditions conditions = currentConditions();
        Session session = sessions.session();
        UI.db(() -> ctx.jobAlertService().save(session, conditions),
                result -> UI.info("岗位订阅", result.created()
                        ? "已保存订阅;发布匹配的新岗位时,首页会提醒你。"
                        : "已有相同条件的订阅,未重复保存。"),
                e -> UI.error("保存失败", e));
    }

    /** 当前筛选值 → 订阅条件(关键词不可转存、薪资界面无输入位,均为不限)。 */
    private AlertConditions currentConditions() {
        Long categoryId = categoryBox.getValue() == null ? null : categoryBox.getValue().id();
        String city = trimOrNull(cityField);
        EmploymentType employment = employmentBox.getValue();
        RemotePreference remote = RemotePreference.fromWorkMode(workModeBox.getValue());
        return new AlertConditions(categoryId, city, null, null, employment, remote);
    }

    private String salaryText(JobSummary summary) {
        Integer min = summary.salaryMin();
        Integer max = summary.salaryMax();
        if (min == null && max == null) {
            return "面议";
        }
        if (max == null) {
            return min + " 元/月起";
        }
        if (min == null) {
            return "≤ " + max + " 元/月";
        }
        return min + "-" + max + " 元/月";
    }

    private static String trimOrNull(TextField field) {
        String text = field.getText();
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

    private record SortOption(String text, String field, String dir) {
        @Override
        public String toString() {
            return text;
        }
    }
}