package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.service.JobService.JobPage;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 岗位库页(E.10):搜索栏(关键词/类别/城市/用工/办公/排序)+ 岗位表格 + 分页。
 * 双击岗位行进入详情;已发布岗位对全部登录角色可见。
 */
public class JobListPage extends Page {
    private static final int PAGE_SIZE = 10;

    private final TextField keywordField = new TextField();
    private final ComboBox<JobCategory> categoryBox = new ComboBox<>();
    private final TextField cityField = new TextField();
    private final ComboBox<EmploymentType> employmentBox = new ComboBox<>();
    private final ComboBox<WorkMode> workModeBox = new ComboBox<>();
    private final ComboBox<SortOption> sortBox = new ComboBox<>();
    private final Button searchButton = new Button("搜索");
    private final Button resetButton = new Button("重置");
    private final TableView<JobSummary> table = new TableView<>();
    private final Button prevButton = new Button("上一页");
    private final Button nextButton = new Button("下一页");
    private final Label pageLabel = new Label();

    private int page = 1;
    private int totalPages = 1;

    public JobListPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        keywordField.setPromptText("岗位名称 / 公司 / 关键词");
        keywordField.setPrefWidth(190);
        cityField.setPromptText("城市,如:广州");
        cityField.setPrefWidth(110);
        categoryBox.setPrefWidth(130);
        categoryBox.setConverter(converter(JobCategory::name, "全部分类"));
        employmentBox.setPrefWidth(100);
        employmentBox.getItems().add(null);
        employmentBox.getItems().addAll(EmploymentType.values());
        employmentBox.setConverter(converter(EmploymentType::label, "用工不限"));
        workModeBox.setPrefWidth(100);
        workModeBox.getItems().add(null);
        workModeBox.getItems().addAll(WorkMode.values());
        workModeBox.setConverter(converter(WorkMode::label, "办公不限"));
        sortBox.setPrefWidth(140);
        sortBox.getItems().addAll(
                new SortOption("最新发布", "published_at", "DESC"),
                new SortOption("薪资从高到低", "salary_min", "DESC"),
                new SortOption("薪资从低到高", "salary_min", "ASC"),
                new SortOption("公司名称", "company_name", "ASC"),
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

        HBox searchBar = new HBox(10);
        searchBar.getStyleClass().add("toolbar");
        searchBar.getChildren().addAll(keywordField, categoryBox, cityField,
                employmentBox, workModeBox, sortBox, searchButton, resetButton);

        TableColumn<JobSummary, String> titleCol =
                Tables.column("岗位名称", 190, JobSummary::title);
        TableColumn<JobSummary, String> categoryCol =
                Tables.column("类别", 110, JobSummary::categoryName);
        TableColumn<JobSummary, String> companyCol =
                Tables.column("公司", 140, JobSummary::companyName);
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

        Label hint = new Label("双击岗位行查看详情、技能要求,并收藏或提交求职意向。");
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

        Card card = new Card("岗位库", searchBar, table, pager);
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
                load();
            }, e -> UI.error("加载失败", e));
        } else {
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