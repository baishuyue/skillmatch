package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.LlmLog;
import com.dgut.skillmatch.model.LlmStatus;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.RecommendationPolicy;
import com.dgut.skillmatch.repository.AuditLogDao.AuditLogFilter;
import com.dgut.skillmatch.repository.AuditLogDao.AuditLogView;
import com.dgut.skillmatch.repository.LlmLogDao.LlmDailyUsage;
import com.dgut.skillmatch.repository.LlmLogDao.LlmLogFilter;
import com.dgut.skillmatch.repository.LlmLogDao.LlmUserUsage;
import com.dgut.skillmatch.service.AuditQueryService;
import com.dgut.skillmatch.service.AuditQueryService.AuditLogPage;
import com.dgut.skillmatch.service.AuditQueryService.LlmUsageSummary;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.CsvExporter;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计与 AI 用量页(F-01,仅管理员):Tabs「审计日志」+「AI 用量」。
 * 审计日志:动作/操作人/时间范围筛选 + 服务端分页,详情列可读 JSON,
 * 双击行看完整详情;导出 CSV(含 BOM + 公式注入防护,上限 1000 条)。
 * AI 用量:按日聚合 + 按用户聚合 + 明细分页(同一筛选)。
 * 查看/导出经 AuditQueryService 写审计;页面不显示口令哈希/
 * API Key/prompt/响应正文/简历原文(数据本身不含这些字段)。
 */
public class AuditAdminPage extends Page {
    private static final int PAGE_SIZE = 20;
    private static final int EXPORT_MAX_ROWS = AuditQueryService.EXPORT_MAX_ROWS;
    private static final int DETAIL_CLIP = 120;

    // ------------------------------------------------------------ 审计日志 Tab
    private final ComboBox<String> actionBox = new ComboBox<>();
    private final ComboBox<User> operatorBox = new ComboBox<>();
    private final DatePicker fromDate = new DatePicker();
    private final DatePicker toDate = new DatePicker();
    private final Button queryButton = new Button("查询");
    private final Button resetButton = new Button("重置");
    private final Button exportAuditButton = new Button("导出 CSV");
    private final TableView<AuditRow> auditTable = new TableView<>();
    private final Button auditPrevButton = new Button("上一页");
    private final Button auditNextButton = new Button("下一页");
    private final Label auditPageLabel = new Label();
    private int auditPage = 1;
    private long auditTotal = 0;
    private int auditTotalPages = 1;

    // ------------------------------------------------------------ AI 用量 Tab
    private final ComboBox<User> llmUserBox = new ComboBox<>();
    private final DatePicker llmFromDate = new DatePicker();
    private final DatePicker llmToDate = new DatePicker();
    private final Button llmQueryButton = new Button("查询");
    private final Button llmResetButton = new Button("重置");
    private final Button exportLlmButton = new Button("导出明细 CSV");
    private final TableView<LlmDailyUsage> dailyTable = new TableView<>();
    private final TableView<LlmUserUsage> usageTable = new TableView<>();
    private final TableView<LlmLog> llmTable = new TableView<>();
    private final Button llmPrevButton = new Button("上一页");
    private final Button llmNextButton = new Button("下一页");
    private final Label llmPageLabel = new Label();
    private int llmPageNo = 1;
    private long llmTotal = 0;
    private int llmTotalPages = 1;

    /** 操作人/用户下拉的用户名缓存(导出明细解析用户名用)。 */
    private Map<Long, String> userNames = new LinkedHashMap<>();

    public AuditAdminPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getStyleClass().add("audit-tabs");
        tabs.getTabs().add(buildAuditTab());
        tabs.getTabs().add(buildUsageTab());
        if (sessions.role() == Role.ADMIN && viewingOwn()) {
            tabs.getTabs().add(buildPolicyTab());
        }
        VBox.setVgrow(tabs, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(tabs);
    }

    // ------------------------------------------------------------ 审计日志 Tab

    private Tab buildAuditTab() {
        actionBox.setPrefWidth(170);
        actionBox.setConverter(actionConverter());
        operatorBox.setPrefWidth(150);
        operatorBox.setConverter(userConverter("全部操作人"));
        fromDate.setPromptText("开始日期");
        fromDate.setPrefWidth(120);
        toDate.setPromptText("结束日期");
        toDate.setPrefWidth(120);
        Tooltip dateTip = new Tooltip("时间范围按日筛选:含开始日、结束日(闭区间)");
        Tooltip.install(fromDate, dateTip);
        Tooltip.install(toDate, dateTip);
        queryButton.getStyleClass().add("btn-primary");
        resetButton.getStyleClass().add("btn-ghost");
        exportAuditButton.getStyleClass().add("btn-ghost");
        queryButton.setOnAction(event -> {
            auditPage = 1;
            loadAuditLogs();
        });
        resetButton.setOnAction(event -> {
            actionBox.getSelectionModel().selectFirst();
            operatorBox.getSelectionModel().selectFirst();
            fromDate.setValue(null);
            toDate.setValue(null);
            auditPage = 1;
            loadAuditLogs();
        });
        exportAuditButton.setOnAction(event -> exportAuditCsv());

        FlowPane filterBar = new FlowPane(10, 10);
        filterBar.getStyleClass().add("toolbar");
        filterBar.getChildren().addAll(actionBox, operatorBox, fromDate, toDate,
                queryButton, resetButton, exportAuditButton);

        TableColumn<AuditRow, String> timeCol = Tables.column("时间", 140,
                r -> UI.dateTime(r.view().log().createdAt()));
        TableColumn<AuditRow, String> operatorCol = Tables.column("操作人", 110,
                AuditRow::username);
        TableColumn<AuditRow, String> actCol = Tables.column("动作", 170,
                r -> r.view().log().action());
        TableColumn<AuditRow, String> objectCol = Tables.column("对象", 130, this::objectText);
        TableColumn<AuditRow, String> detailCol = Tables.column("详情", 430, this::detailText);
        auditTable.getColumns().addAll(timeCol, operatorCol, actCol, objectCol, detailCol);
        Tables.setup(auditTable, "没有符合条件的审计日志");
        auditTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                AuditRow selected = auditTable.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    UI.info("审计详情 #" + selected.view().log().id(),
                            prettyJson(selected.view().log().detailJson()));
                }
            }
        });

        HBox pager = pager(auditPrevButton, auditNextButton, auditPageLabel);
        auditPrevButton.setOnAction(event -> {
            if (auditPage > 1) {
                auditPage--;
                loadAuditLogs();
            }
        });
        auditNextButton.setOnAction(event -> {
            if (auditPage < auditTotalPages) {
                auditPage++;
                loadAuditLogs();
            }
        });

        Label hint = new Label("双击行查看完整详情;导出上限 "
                + EXPORT_MAX_ROWS + " 条(按当前筛选,时间倒序)。");
        hint.getStyleClass().add("muted");

        Card card = new Card("审计日志", filterBar, auditTable, pager, hint);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        Tab tab = new Tab("审计日志", card);
        return tab;
    }

    // ------------------------------------------------------------ AI 用量 Tab

    private Tab buildUsageTab() {
        llmUserBox.setPrefWidth(150);
        llmUserBox.setConverter(userConverter("全部用户"));
        llmFromDate.setPromptText("开始日期");
        llmFromDate.setPrefWidth(120);
        llmToDate.setPromptText("结束日期");
        llmToDate.setPrefWidth(120);
        Tooltip dateTip = new Tooltip("时间范围按日筛选:含开始日、结束日(闭区间)");
        Tooltip.install(llmFromDate, dateTip);
        Tooltip.install(llmToDate, dateTip);
        llmQueryButton.getStyleClass().add("btn-primary");
        llmResetButton.getStyleClass().add("btn-ghost");
        exportLlmButton.getStyleClass().add("btn-ghost");
        llmQueryButton.setOnAction(event -> {
            llmPageNo = 1;
            loadLlmUsage();
        });
        llmResetButton.setOnAction(event -> {
            llmUserBox.getSelectionModel().selectFirst();
            llmFromDate.setValue(null);
            llmToDate.setValue(null);
            llmPageNo = 1;
            loadLlmUsage();
        });
        exportLlmButton.setOnAction(event -> exportLlmCsv());

        FlowPane filterBar = new FlowPane(10, 10);
        filterBar.getStyleClass().add("toolbar");
        filterBar.getChildren().addAll(llmUserBox, llmFromDate, llmToDate,
                llmQueryButton, llmResetButton, exportLlmButton);

        // 按日聚合
        TableColumn<LlmDailyUsage, String> dayCol = Tables.column("日期", 110,
                d -> UI.date(d.date()));
        TableColumn<LlmDailyUsage, Long> totalDayCol = Tables.centered(
                Tables.column("调用量", 90, LlmDailyUsage::total));
        TableColumn<LlmDailyUsage, Long> successCol = Tables.centered(
                Tables.column("成功", 90, LlmDailyUsage::success));
        TableColumn<LlmDailyUsage, Long> fallbackCol = Tables.centered(
                Tables.column("降级", 90, LlmDailyUsage::fallback));
        TableColumn<LlmDailyUsage, Long> failedCol = Tables.centered(
                Tables.column("失败", 90, LlmDailyUsage::failed));
        dailyTable.getColumns().addAll(dayCol, totalDayCol, successCol, fallbackCol, failedCol);
        Tables.setup(dailyTable, "时间范围内没有 AI 调用记录");

        // 按用户聚合
        TableColumn<LlmUserUsage, String> userCol = Tables.column("用户", 130, this::usageUserText);
        TableColumn<LlmUserUsage, Long> userTotalCol = Tables.centered(
                Tables.column("调用次数", 110, LlmUserUsage::total));
        usageTable.getColumns().addAll(userCol, userTotalCol);
        Tables.setup(usageTable, "时间范围内没有 AI 调用记录");

        // 明细
        TableColumn<LlmLog, String> logTimeCol = Tables.column("时间", 140,
                l -> UI.dateTime(l.createdAt()));
        TableColumn<LlmLog, String> logUserCol = Tables.column("用户", 120,
                l -> llmUsername(l.userId()));
        TableColumn<LlmLog, String> sceneCol = Tables.column("场景", 90,
                l -> sceneLabel(l.scene()));
        TableColumn<LlmLog, String> modelCol = Tables.column("模型", 130, LlmLog::model);
        TableColumn<LlmLog, String> statusCol = Tables.centered(Tables.column("状态", 70,
                l -> statusLabel(l.status())));
        TableColumn<LlmLog, Integer> tokenCol = Tables.centered(Tables.column("tokens", 110,
                this::totalTokens));
        TableColumn<LlmLog, Integer> durationCol = Tables.centered(Tables.column("耗时(ms)", 90,
                LlmLog::durationMs));
        TableColumn<LlmLog, String> errorCodeCol = Tables.column("错误码", 90, LlmLog::errorCode);
        llmTable.getColumns().addAll(logTimeCol, logUserCol, sceneCol, modelCol, statusCol,
                tokenCol, durationCol, errorCodeCol);
        Tables.setup(llmTable, "没有符合条件的调用明细");
        llmPrevButton.setOnAction(event -> {
            if (llmPageNo > 1) {
                llmPageNo--;
                loadLlmUsage();
            }
        });
        llmNextButton.setOnAction(event -> {
            if (llmPageNo < llmTotalPages) {
                llmPageNo++;
                loadLlmUsage();
            }
        });

        HBox pager = pager(llmPrevButton, llmNextButton, llmPageLabel);
        Label summaryHint = new Label("明细上限同上;导出不含 prompt/响应正文(日志本身不记录)。");
        summaryHint.getStyleClass().add("muted");

        Card dailyCard = new Card("按日用量", dailyTable);
        Card userCard = new Card("按用户用量", usageTable);
        Card detailCard = new Card("调用明细", filterBar, llmTable, pager, summaryHint);
        VBox.setVgrow(dailyTable, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(llmTable, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(detailCard, javafx.scene.layout.Priority.ALWAYS);

        VBox box = new VBox(14);
        box.getChildren().addAll(dailyCard, userCard, detailCard);
        Tab tab = new Tab("AI 用量", box);
        return tab;
    }

    private final ComboBox<RecommendationPolicy> policies = new ComboBox<>();
    private final Button savePolicy = new Button("保存设置");
    private final Label policyStatus = new Label();
    private final Label policyHint = new Label();
    private long policyRequest;

    private Tab buildPolicyTab() {
        policies.setId("recommendationPolicy");
        policies.setDisable(true);
        savePolicy.setId("saveRecommendationPolicy");
        savePolicy.setDisable(true);
        savePolicy.getStyleClass().add("btn-primary");
        savePolicy.setOnAction(event -> loadPolicy(policies.getValue()));
        policyStatus.setWrapText(true);
        policyHint.setText("保存后全员下次生成推荐时生效，历史结果不变。"
                + "E1 在图谱综合排序上补充技能分区间，必需技能超过一半未填或未列出时不打技能分。"
                + "综合分引擎在图谱或模型不可用时会回退，可在推荐历史查看实际引擎。");
        policyHint.setWrapText(true);
        policyHint.setVisible(false);
        policyHint.managedProperty().bind(policyHint.visibleProperty());
        return new Tab("推荐设置", new Card("全局推荐策略",
                new FlowPane(10, 8, policies, savePolicy), policyStatus, policyHint));
    }

    private void loadPolicy(RecommendationPolicy change) {
        Session user = sessions.session();
        if (user == null || user.role() != Role.ADMIN || !viewingOwn()) return;
        long request = ++policyRequest;
        policies.setDisable(true);
        savePolicy.setDisable(true);
        policies.getItems().clear();
        policyHint.setVisible(false);
        policyStatus.setText(change == null ? "读取中…" : "保存中…");
        UI.db(() -> {
            if (change != null) ctx.recommendationService().savePolicy(user, change.code());
            return ctx.recommendationService().policyForAdmin(user);
        }, actual -> {
            if (request != policyRequest || sessions.session() != user || !viewingOwn() || !nav.isCurrent(this)) return;
            policyHint.setVisible(true);
            policies.getItems().setAll(RecommendationPolicy.values());
            policies.setValue(actual);
            policies.setDisable(false);
            savePolicy.setDisable(false);
            policyStatus.setText("当前生效：" + actual);
        }, error -> {
            if (request != policyRequest || sessions.session() != user || !viewingOwn() || !nav.isCurrent(this)) return;
            policies.setValue(null);
            policyStatus.setText("请重新进入本页核实当前设置。");
            UI.error("无法确认推荐设置", error);
        });
    }

    // ------------------------------------------------------------ 数据加载

    @Override
    public void refresh() {
        loadPolicy(null);
        Session session = sessions.session();
        UI.db(() -> {
            List<String> actions = ctx.auditQueryService().listAuditActions(session);
            List<User> users = ctx.userService().listUsers(session, null, null, null);
            // 筛选下拉数据:实际出现过的动作 + 用户列表(管理员可见全部用户)
            List<String> actionList = new ArrayList<>(actions);
            List<User> userList = new ArrayList<>(users);
            return new ComboData(actionList, userList);
        }, this::fillComboData, e -> UI.error("加载失败", e));
    }

    private record ComboData(List<String> actions, List<User> users) {
    }

    private void fillComboData(ComboData data) {
        userNames = new LinkedHashMap<>();
        data.users().forEach(u -> userNames.put(u.id(), u.username()));

        List<String> actionItems = new ArrayList<>();
        actionItems.add(null);
        actionItems.addAll(data.actions());
        actionBox.setItems(FXCollections.observableArrayList(actionItems));
        actionBox.getSelectionModel().selectFirst();

        List<User> userItems = new ArrayList<>();
        userItems.add(null);
        userItems.addAll(data.users());
        operatorBox.setItems(FXCollections.observableArrayList(userItems));
        operatorBox.getSelectionModel().selectFirst();

        List<User> llmUserItems = new ArrayList<>();
        llmUserItems.add(null);
        llmUserItems.addAll(data.users());
        llmUserBox.setItems(FXCollections.observableArrayList(llmUserItems));
        llmUserBox.getSelectionModel().selectFirst();

        loadAuditLogs();
        loadLlmUsage();
    }

    /** 审计日志查询(当前筛选 + 当前页)。 */
    private void loadAuditLogs() {
        if (!dateRangeValid(fromDate, toDate)) {
            return;
        }
        AuditLogFilter filter = new AuditLogFilter(
                trimOrNull(actionBox.getValue()),
                operatorBox.getValue() == null ? null : operatorBox.getValue().id(),
                dayStart(fromDate.getValue()), nextDayStart(toDate.getValue()));
        int current = auditPage;
        Session session = sessions.session();
        UI.db(() -> ctx.auditQueryService().listAuditLogs(session, filter, current,
                        PAGE_SIZE),
                this::fillAuditLogs, e -> UI.error("加载失败", e));
    }

    private void fillAuditLogs(AuditLogPage result) {
        auditTotal = result.total();
        auditTotalPages = auditTotal <= 0 ? 1
                : (int) Math.ceil(auditTotal / (double) PAGE_SIZE);
        List<AuditRow> rows = new ArrayList<>();
        for (AuditLogView view : result.rows()) {
            rows.add(new AuditRow(view, view.username() == null
                    ? "—" : view.username()));
        }
        auditTable.setItems(FXCollections.observableArrayList(rows));
        auditPrevButton.setDisable(auditPage <= 1);
        auditNextButton.setDisable(auditPage >= auditTotalPages);
        auditPageLabel.setText("第 " + auditPage + " / " + auditTotalPages + " 页 · 共 "
                + auditTotal + " 条");
    }

    /** AI 用量查询(当前筛选 + 当前页:明细 + 按日 + 按用户)。 */
    private void loadLlmUsage() {
        if (!dateRangeValid(llmFromDate, llmToDate)) {
            return;
        }
        LlmLogFilter filter = new LlmLogFilter(
                llmUserBox.getValue() == null ? null : llmUserBox.getValue().id(),
                dayStart(llmFromDate.getValue()), nextDayStart(llmToDate.getValue()));
        int current = llmPageNo;
        Session session = sessions.session();
        UI.db(() -> ctx.auditQueryService().llmUsage(session, filter, current, PAGE_SIZE),
                this::fillLlmUsage, e -> UI.error("加载失败", e));
    }

    private void fillLlmUsage(LlmUsageSummary result) {
        llmTotal = result.total();
        llmTotalPages = llmTotal <= 0 ? 1 : (int) Math.ceil(llmTotal / (double) PAGE_SIZE);
        dailyTable.setItems(FXCollections.observableArrayList(result.daily()));
        usageTable.setItems(FXCollections.observableArrayList(result.byUser()));
        llmTable.setItems(FXCollections.observableArrayList(result.logs()));
        llmPrevButton.setDisable(llmPageNo <= 1);
        llmNextButton.setDisable(llmPageNo >= llmTotalPages);
        llmPageLabel.setText("第 " + llmPageNo + " / " + llmTotalPages + " 页 · 共 "
                + llmTotal + " 条");
    }

    // ------------------------------------------------------------ 导出

    /** 审计日志导出:先选目标文件(FX 线程),再后台取数写盘 + 审计。 */
    private void exportAuditCsv() {
        if (!dateRangeValid(fromDate, toDate)) {
            return;
        }
        File target = FileSaver.pickSaveFile(this, "审计日志.csv", "CSV 文件");
        if (target == null) {
            return;
        }
        AuditLogFilter filter = new AuditLogFilter(
                trimOrNull(actionBox.getValue()),
                operatorBox.getValue() == null ? null : operatorBox.getValue().id(),
                dayStart(fromDate.getValue()), nextDayStart(toDate.getValue()));
        Session session = sessions.session();
        UI.db(() -> {
            List<AuditLogView> rows = ctx.auditQueryService()
                    .exportAuditLogs(session, filter);
            List<List<String>> lines = new ArrayList<>();
            for (AuditLogView view : rows) {
                lines.add(List.of(
                        UI.dateTime(view.log().createdAt()),
                        view.username() == null ? "" : view.username(),
                        view.log().action(),
                        objectTextOf(view),
                        view.log().detailJson() == null ? "" : view.log().detailJson()));
            }
            String csv = CsvExporter.export(
                    List.of("时间", "操作人", "动作", "对象", "详情"), lines);
            FileSaver.writeText(target, csv);
            return rows.size();
        }, count -> UI.info("已导出 " + count + " 条审计日志(上限 " + EXPORT_MAX_ROWS + " 条)"),
                e -> UI.error("导出失败", e));
    }

    /** AI 用量明细导出:同上;列不含 prompt/响应正文(日志本身不记录)。 */
    private void exportLlmCsv() {
        if (!dateRangeValid(llmFromDate, llmToDate)) {
            return;
        }
        File target = FileSaver.pickSaveFile(this, "AI用量明细.csv", "CSV 文件");
        if (target == null) {
            return;
        }
        LlmLogFilter filter = new LlmLogFilter(
                llmUserBox.getValue() == null ? null : llmUserBox.getValue().id(),
                dayStart(llmFromDate.getValue()), nextDayStart(llmToDate.getValue()));
        Session session = sessions.session();
        UI.db(() -> {
            List<LlmLog> rows = ctx.auditQueryService().exportLlmLogs(session, filter);
            List<List<String>> lines = new ArrayList<>();
            for (LlmLog log : rows) {
                lines.add(List.of(
                        UI.dateTime(log.createdAt()),
                        llmUsername(log.userId()),
                        sceneLabel(log.scene()),
                        log.model() == null ? "" : log.model(),
                        statusLabel(log.status()),
                        totalTokens(log) == null ? "" : String.valueOf(totalTokens(log)),
                        log.durationMs() == null ? "" : String.valueOf(log.durationMs()),
                        log.errorCode() == null ? "" : log.errorCode()));
            }
            String csv = CsvExporter.export(
                    List.of("时间", "用户", "场景", "模型", "状态", "tokens",
                            "耗时(ms)", "错误码"), lines);
            FileSaver.writeText(target, csv);
            return rows.size();
        }, count -> UI.info("已导出 " + count + " 条调用明细(上限 "
                + EXPORT_MAX_ROWS + " 条)"),
                e -> UI.error("导出失败", e));
    }

    // ------------------------------------------------------------ 格式化辅助

    /** 行内容:对象 = 实体类型#实体 id。 */
    private String objectText(AuditRow row) {
        return objectTextOf(row.view());
    }

    private static String objectTextOf(AuditLogView view) {
        Long id = view.log().entityId();
        return view.log().entityType() + (id == null ? "" : "#" + id);
    }

    /** 行内容:详情截断(双击看全)。 */
    private String detailText(AuditRow row) {
        String json = row.view().log().detailJson();
        if (json == null || json.isBlank()) {
            return "—";
        }
        return json.length() <= DETAIL_CLIP ? json : json.substring(0, DETAIL_CLIP) + "…";
    }

    /** 紧凑 JSON → 缩进可读形式(解析失败按原样返回)。 */
    private static String prettyJson(String json) {
        if (json == null || json.isBlank()) {
            return "—";
        }
        try {
            return JsonUtils.mapper().writerWithDefaultPrettyPrinter()
                    .writeValueAsString(JsonUtils.parseTree(json));
        } catch (Exception e) {
            return json;
        }
    }

    private static String sceneLabel(String scene) {
        return switch (scene == null ? "" : scene) {
            case "SELF" -> "学生本人";
            case "COACH" -> "老师辅导";
            case "TEST" -> "测试模式";
            default -> scene == null ? "—" : scene;
        };
    }

    private static String statusLabel(LlmStatus status) {
        if (status == null) {
            return "—";
        }
        return switch (status) {
            case SUCCESS -> "成功";
            case FALLBACK -> "降级";
            case FAILED -> "失败";
        };
    }

    private String llmUsername(Long userId) {
        if (userId == null) {
            return "—";
        }
        return userNames.getOrDefault(userId, "#" + userId);
    }

    private String usageUserText(LlmUserUsage usage) {
        return usage.username() == null ? "—" : usage.username();
    }

    private Integer totalTokens(LlmLog log) {
        if (log.promptTokens() == null && log.completionTokens() == null) {
            return null;
        }
        return (log.promptTokens() == null ? 0 : log.promptTokens())
                + (log.completionTokens() == null ? 0 : log.completionTokens());
    }

    // ------------------------------------------------------------ 日期/控件辅助

    /** 日期范围自检:开始晚于结束 → 警告并拒绝查询。 */
    private static boolean dateRangeValid(DatePicker from, DatePicker to) {
        LocalDate f = from.getValue();
        LocalDate t = to.getValue();
        if (f != null && t != null && f.isAfter(t)) {
            UI.warn("筛选有误", "开始日期不能晚于结束日期");
            return false;
        }
        return true;
    }

    private static LocalDateTime dayStart(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    /** 结束日期 → 排他上界(次日零点),含结束日全天。 */
    private static LocalDateTime nextDayStart(LocalDate date) {
        return date == null ? null : date.plusDays(1).atStartOfDay();
    }

    private static String trimOrNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static StringConverter<String> actionConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(String value) {
                return value == null ? "全部动作" : value;
            }

            @Override
            public String fromString(String string) {
                return null;
            }
        };
    }

    private static StringConverter<User> userConverter(String nullText) {
        return new StringConverter<>() {
            @Override
            public String toString(User value) {
                return value == null ? nullText
                        : value.username() + (value.realName() == null
                        ? "" : "(" + value.realName() + ")");
            }

            @Override
            public User fromString(String string) {
                return null;
            }
        };
    }

    private static HBox pager(Button prev, Button next, Label label) {
        HBox pager = new HBox(10);
        pager.getStyleClass().add("pager");
        prev.getStyleClass().add("btn-ghost");
        next.getStyleClass().add("btn-ghost");
        pager.getChildren().addAll(prev, label, next);
        return pager;
    }

    /** 审计日志表行:DAO 视图 + 解析好的操作人名。 */
    private record AuditRow(AuditLogView view, String username) {
    }
}