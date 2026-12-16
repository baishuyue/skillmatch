package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.service.AuditQueryService;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.JobService.JobPage;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.CsvExporter;
import javafx.animation.PauseTransition;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.ui.JobFilters.PAGE_SIZE;
import static com.dgut.skillmatch.ui.JobFilters.button;

/** 已发布岗位库。浏览、翻页、订阅与导出共用一份已提交查询；选中行不代表收藏或投递。 */
public class JobListPage extends Page {
    private static final int EXPORT_MAX_ROWS = AuditQueryService.EXPORT_MAX_ROWS;
    private static final List<String> JOB_CSV_HEADERS = List.of(
            "岗位名称", "类别", "用人单位", "城市", "月薪", "用工", "办公", "发布时间", "数据来源状态");

    private final Session owner;
    private final JobComparisonSelection student;
    private final JobFilters filters;
    private final JobResultsTable table = new JobResultsTable(this::openSelected);
    private final JobPreview preview = new JobPreview();
    private final PauseTransition rowDelay = new PauseTransition(Duration.millis(110));
    private final Button subscribe = button("subscribe", "保存为订阅", "btn-ghost");
    private final Button export = button("export", "导出 CSV", "btn-ghost");
    private final Button open = button("open", "查看详情", "btn-primary");
    private final Button favorite = button("favorite", "☆ 收藏", "btn-ghost");
    private final Button prev = button("prev", "上一页", "register-link");
    private final Button next = button("next", "下一页", "register-link");
    private final Label count = new Label();
    private final Label pageLabel = new Label();
    private final Label status = new Label();
    private final AlertConditions initialFilter;
    private JobSearch applied;
    private SessionManager.JobBookmark restored;
    private int pages;
    private long request;
    private long rowRequest;
    private boolean loading;
    private boolean favorited;
    private boolean saving;
    private boolean savingSubscription;

    public JobListPage(AppContext ctx, SessionManager sessions) {
        this(ctx, sessions, null);
    }

    public JobListPage(AppContext ctx, SessionManager sessions, AlertConditions initialFilter) {
        super(ctx, sessions);
        this.initialFilter = initialFilter;
        owner = sessions.session();
        student = sessions.comparison();
        filters = new JobFilters(this::search, this::edited, student == null ? null : subscribe, export);
    }

    @Override
    protected void build() {
        getStylesheets().add(getClass().getResource("/css/job-board.css").toExternalForm());
        getStyleClass().add("job-board");
        status.setId("jobs-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.visibleProperty());
        subscribe.setOnAction(e -> saveSubscription());
        export.setOnAction(e -> exportCsv());
        prev.setOnAction(e -> load(applied.atPage(applied.page() - 1, PAGE_SIZE), null));
        next.setOnAction(e -> load(applied.atPage(applied.page() + 1, PAGE_SIZE), null));
        favorite.setTooltip(new Tooltip("收藏仅本人和管理员可见。收藏不会投递简历或提交意向。"));
        favorite.setOnAction(e -> toggleFavorite());
        open.setOnAction(e -> openSelected());
        open.setTooltip(new Tooltip("双击岗位或按回车打开"));
        table.getSelectionModel().selectedItemProperty().addListener((obs, old, job) -> selected(job));
        count.setId("jobs-count");
        pageLabel.setId("jobs-page");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox info = new HBox(8, count, prev, pageLabel, next, space);
        info.setAlignment(Pos.CENTER_LEFT);
        if (student != null) info.getChildren().add(favorite);
        info.getChildren().add(open);
        HBox board = new HBox(14, table, preview);
        board.setAlignment(Pos.TOP_LEFT);
        board.setFillHeight(false);
        // 按完整行确定可视高度，切换岗位时预览内容的长短不影响表格滚动位置。
        table.prefHeightProperty().bind(javafx.beans.binding.Bindings
                .when(board.widthProperty().greaterThanOrEqualTo(960)).then(456).otherwise(336));
        HBox.setHgrow(table, Priority.ALWAYS);
        preview.visibleProperty().bind(board.widthProperty().greaterThanOrEqualTo(960)
                .and(table.getSelectionModel().selectedItemProperty().isNotNull()));
        preview.managedProperty().bind(preview.visibleProperty());
        preview.visibleProperty().addListener((obs, old, showing) -> {
            if (showing) readSelection();
        });
        Card card = new Card(filters, status);
        if (student != null) {
            Button publicSources = button("official-sources", "官方招聘线索", "btn-ghost");
            publicSources.setOnAction(e -> {
                if (!active()) return;
                publicSources.setDisable(true);
                UI.db(() -> ctx.jobService().studentPublicReferences(owner), refs -> {
                    publicSources.setDisable(false);
                    if (active() && getScene() != null && getScene().getWindow() != null) {
                        JobSourceDialog.showPublic(getScene().getWindow(), refs);
                    }
                }, error -> {
                    publicSources.setDisable(false);
                    if (active()) UI.error("无法读取官方招聘线索", error);
                });
            });
            var sourceHint = new Label("独立查阅 · 不计入匹配结果");
            sourceHint.getStyleClass().add("muted");
            var publicBar = new javafx.scene.layout.FlowPane(10, 6, publicSources, sourceHint);
            publicBar.setAlignment(Pos.CENTER_LEFT);
            publicBar.setMinWidth(0);
            card.getChildren().addAll(publicBar, new JobComparisonTray(ctx, sessions, table, JobSummary::id));
        }
        card.getChildren().addAll(info, board);
        getChildren().add(card);
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() && e.getCode() == KeyCode.F) {
                filters.focusSearch();
                e.consume();
            }
        });
        loading = true;
        selected(null);
        updateControls();
        message("正在读取岗位分类…");
    }

    @Override
    java.util.function.Consumer<Page> bookmark() {
        var row = table.getSelectionModel().getSelectedItem();
        var saved = applied == null ? null : new SessionManager.JobBookmark(applied, row == null ? null : row.id());
        return page -> ((JobListPage) page).restored = saved;
    }

    @Override
    public void refresh() {
        var bookmark = restored != null ? restored : initialFilter == null ? sessions.jobBookmark() : null;
        JobSearch saved = bookmark != null ? bookmark.search()
                : initialFilter == null ? null : JobFilters.fromAlert(initialFilter);
        UI.db(() -> ctx.dictionaryService().listJobCategories(), categories -> {
            if (!active()) return;
            filters.populate(categories, saved);
            load(filters.query(saved == null ? 1 : saved.page()), bookmark == null ? null : bookmark.selectedId());
        }, error -> {
            if (active()) message("无法读取岗位分类，请重新打开岗位库。" + UI.text(error));
        });
    }

    private boolean active() {
        return nav.isCurrent(this) && sessions.session() == owner && sessions.comparison() == student;
    }

    private void message(String text) {
        status.setText(text);
        status.setVisible(!text.isEmpty());
    }

    private void search() {
        try {
            load(filters.query(1), null);
        } catch (ValidationException error) {
            updateControls();
            message(UI.text(error));
        }
    }

    /** 草稿有改动时保留上次结果供查看，但禁止用未应用的条件翻页、订阅或导出。 */
    private boolean inSync() {
        if (loading || applied == null) return false;
        try {
            return applied.equals(filters.query(applied.page()));
        } catch (ValidationException error) {
            return false;
        }
    }

    private void edited() {
        updateControls();
        if (!inSync()) {
            message("筛选有改动，按回车或点击搜索后更新结果。");
        } else if (applied.salaryMin() != null || applied.salaryMax() != null) {
            message("月薪区间有交集即显示，包含面议岗位。");
        } else {
            message("");
        }
    }

    private void updateControls() {
        boolean ready = inSync();
        prev.setDisable(!ready || applied.page() <= 1);
        next.setDisable(!ready || applied.page() >= pages);
        subscribe.setDisable(!ready || savingSubscription);
        export.setDisable(!ready || table.getItems().isEmpty());
    }

    private void load(JobSearch query, Long selectedId) {
        long token = ++request;
        loading = true;
        table.getSelectionModel().clearSelection();
        table.getItems().clear();
        table.setPlaceholder(new Label("正在查询岗位…"));
        count.setText("查询中");
        pageLabel.setText("");
        message("");
        updateControls();
        UI.db(() -> ctx.jobService().searchPublishedJobs(owner, query), result -> {
            if (token != request || !active()) return;
            if (result.page() > result.totalPages()) {
                // 离开列表后岗位可能下架，回到最后一个有效页。
                load(query.atPage(result.totalPages(), PAGE_SIZE), null);
                return;
            }
            fill(query, result, selectedId);
        }, error -> {
            if (token != request || !active()) return;
            loading = false;
            applied = null;
            count.setText("查询失败");
            table.setPlaceholder(new Label("请再次点击搜索"));
            updateControls();
            message(UI.text(error));
        });
    }

    private void fill(JobSearch query, JobPage result, Long selectedId) {
        applied = query;
        pages = result.totalPages();
        loading = false;
        count.setText("共 " + result.total() + " 个");
        pageLabel.setText(query.page() + " / " + pages);
        table.setItems(FXCollections.observableArrayList(result.jobs()));
        if (result.jobs().isEmpty()) {
            Button resetAll = button("clear-empty", "清空筛选", "btn-ghost");
            resetAll.setOnAction(e -> filters.reset());
            VBox empty = new VBox(10, new Label("没有符合条件的岗位，试试放宽月薪或城市限制。"), resetAll);
            empty.setAlignment(Pos.CENTER);
            table.setPlaceholder(empty);
            sessions.rememberJobs(student, applied, null);
        } else {
            int index = 0;
            if (selectedId != null) {
                for (int i = 0; i < result.jobs().size(); i++) {
                    if (result.jobs().get(i).id() == selectedId) index = i;
                }
            }
            table.getSelectionModel().select(index);
            table.scrollTo(index);
        }
        edited();
    }

    private void openSelected() {
        var job = table.getSelectionModel().getSelectedItem();
        if (active() && job != null) nav.jobDetail(job.id());
    }

    private void selected(JobSummary job) {
        open.setDisable(job == null);
        favorite.setDisable(true);
        favorite.setText("☆ 收藏");
        if (job != null) {
            sessions.rememberJobs(student, applied, job.id());
            int position = (applied.page() - 1) * PAGE_SIZE + table.getItems().indexOf(job) + 1;
            preview.select(job, position);
        }
        readSelection();
    }

    /** 连续方向键移动只读取停留的岗位，旧请求不得覆盖新行或新账号。 */
    private void readSelection() {
        long token = ++rowRequest;
        rowDelay.stop();
        var job = table.getSelectionModel().getSelectedItem();
        if (job == null) return;
        rowDelay.setOnFinished(e -> {
            if (!active() || token != rowRequest) return;
            if (student != null && !saving) {
                UI.db(() -> ctx.interestService().getInterestState(owner, job.id()), state -> {
                    if (active() && token == rowRequest && !saving) showFavorite(state.favorited());
                }, error -> {
                    if (active() && token == rowRequest) favorite.setText("收藏不可用");
                });
            }
            if (preview.isVisible()) {
                UI.db(() -> ctx.jobService().getJobDetail(owner, job.id()), detail -> {
                    if (!active() || token != rowRequest) return;
                    if (detail.job().status() == JobStatus.PUBLISHED) preview.display(detail);
                    else preview.message("岗位已下架，请刷新。");
                }, error -> {
                    if (active() && token == rowRequest) preview.message(UI.text(error));
                });
            }
        });
        rowDelay.playFromStart();
    }

    private void showFavorite(boolean value) {
        favorited = value;
        favorite.setText(value ? "★ 取消收藏" : "☆ 收藏");
        favorite.setDisable(false);
    }

    private void toggleFavorite() {
        var job = table.getSelectionModel().getSelectedItem();
        if (!active() || student == null || job == null || saving || favorite.isDisabled()) return;
        boolean remove = favorited;
        saving = true;
        favorite.setDisable(true);
        UI.db(() -> {
            if (remove) ctx.interestService().removeFavorite(owner, job.id());
            else ctx.interestService().addFavorite(owner, job.id());
            return !remove;
        }, value -> {
            if (!active()) return;
            saving = false;
            if (table.getSelectionModel().getSelectedItem() == job) showFavorite(value);
            else readSelection();
        }, error -> {
            if (!active()) return;
            saving = false;
            readSelection();
            UI.error("收藏未更新", error);
        });
    }

    private void saveSubscription() {
        if (!active() || student == null || !inSync() || savingSubscription) return;
        var query = applied;
        if (query.keyword() != null && !UI.confirm("订阅不包含关键词",
                "只跟踪分类、城市、月薪、用工和办公方式，可能收到其他关键词的岗位。仍要保存吗？")) return;
        savingSubscription = true;
        updateControls();
        UI.db(() -> ctx.jobAlertService().save(owner, JobFilters.asAlert(query)), result -> {
            if (!active()) return;
            savingSubscription = false;
            updateControls();
            UI.info("岗位订阅", result.created() ? "已保存订阅，首页会提醒你新发布的匹配岗位。"
                    : "已有相同条件的订阅，未重复保存。");
        }, error -> {
            if (!active()) return;
            savingSubscription = false;
            updateControls();
            UI.error("保存失败", error);
        });
    }

    private void exportCsv() {
        if (!active() || !inSync()) return;
        var query = applied.atPage(1, EXPORT_MAX_ROWS);
        File file = FileSaver.pickSaveFile(this, "岗位库.csv", "CSV 文件");
        if (file == null) return;
        UI.db(() -> {
            JobPage result = ctx.jobService().searchPublishedJobs(owner, query);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("keyword", query.keyword());
            detail.put("categoryId", query.categoryId());
            detail.put("city", query.city());
            detail.put("employmentType", query.employmentType());
            detail.put("workMode", query.workMode());
            detail.put("salaryMin", query.salaryMin());
            detail.put("salaryMax", query.salaryMax());
            detail.put("resultCount", result.jobs().size());
            detail.put("maxRows", EXPORT_MAX_ROWS);
            ctx.exportAuditService().logExport(owner, "JOB_LIST_EXPORT", "jobs", null, detail);
            return result;
        }, result -> {
            if (sessions.session() != owner) return;
            List<List<String>> rows = result.jobs().stream().map(this::jobCsvRow).toList();
            try {
                FileSaver.writeText(file, CsvExporter.export(JOB_CSV_HEADERS, rows));
            } catch (IOException e) {
                UI.error("导出失败", e);
                return;
            }
            String message = "已导出 " + rows.size() + " 条岗位到：" + file.getName();
            if (result.total() > rows.size()) {
                message += "（筛选命中 " + result.total() + " 条，仅导出前 " + rows.size() + " 条）";
            }
            UI.info("导出成功", message);
        }, e -> {
            if (sessions.session() == owner) UI.error("导出失败", e);
        });
    }

    private List<String> jobCsvRow(JobSummary job) {
        return List.of(job.title(), job.categoryName(), job.companyName(), job.city(),
                salaryText(job), job.employmentType() == null ? "" : job.employmentType().label(),
                job.workMode() == null ? "" : job.workMode().label(), UI.dateTime(job.publishedAt()),
                job.sourceLabel());
    }

    private String salaryText(JobSummary job) {
        Integer min = job.salaryMin(), max = job.salaryMax();
        if (min == null && max == null) return "面议";
        if (max == null) return min + " 元/月起";
        if (min == null) return "≤ " + max + " 元/月";
        return min + "-" + max + " 元/月";
    }
}
