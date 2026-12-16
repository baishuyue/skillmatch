package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.CsvExporter;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 推荐历史页(E.16):历次推荐运行列表(时间/算法版本/候选数/入榜数);
 * 点击某次运行回看该次 Top-N 结果(历史只读,不覆盖当前推荐);
 * 双击结果行进入该次匹配详情(E.13)。
 * 本人/已授权老师/管理员可见(服务层 READ 校验);页面无写操作。
 */
public class HistoryPage extends Page {
    /** F-06:推荐结果 CSV 列头(用人单位口径)。 */
    private static final List<String> RESULT_CSV_HEADERS = List.of(
            "排名", "岗位", "用人单位", "城市", "总分", "置信度", "匹配等级");

    private final TableView<RecommendationRun> runTable = new TableView<>();
    private final TableView<Ranked> resultTable = new TableView<>();
    private final Label resultBanner = new Label();
    private final Button exportButton = new Button("导出结果 CSV");
    private final Label resultHint =
            new Label("双击结果行查看该次匹配详情;历史结果只读,不覆盖当前推荐。");
    private final Label emptyResultLabel =
            new Label("在上方选择一次运行,查看该次推荐结果。");

    private long currentRunId;
    private long restoreRun;
    private long restoreJob;

    public HistoryPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        runTable.setId("history-runs");
        resultTable.setId("history-results");
        TableColumn<RecommendationRun, String> timeCol = Tables.column("生成时间",
                150, r -> UI.dateTime(r.createdAt()));
        runTable.getColumns().add(timeCol);
        if (sessions.role() == Role.ADMIN) {
            runTable.getColumns().add(Tables.centered(
                    Tables.column("综合分引擎", 108, (RecommendationRun r) -> r.algorithmVersion())));
        }
        TableColumn<RecommendationRun, Integer> candidateCol = Tables.centered(
                Tables.column("候选岗位数", 100, RecommendationRun::candidateCount));
        TableColumn<RecommendationRun, Integer> topCol = Tables.centered(
                Tables.column("入榜数(Top-N)", 110, RecommendationRun::topN));
        runTable.getColumns().addAll(candidateCol, topCol);
        Tables.setup(runTable, "暂无推荐历史,先到「智能推荐」生成第一次推荐");
        runTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    if (now != null) {
                        loadResults(now);
                    }
                });

        TableColumn<Ranked, Integer> rankCol =
                Tables.centered(Tables.column("排名", 60, Ranked::rank));
        TableColumn<Ranked, String> titleCol =
                Tables.column("岗位", 200, r -> r.detail().jobTitle());
        TableColumn<Ranked, String> companyCol =
                Tables.column("用人单位", 150, r -> r.detail().companyName());
        TableColumn<Ranked, String> scoreCol = Tables.centered(Tables.column("总分",
                80, r -> MatchLevel.formatScore(
                        r.detail().totalScore().doubleValue())));
        TableColumn<Ranked, String> confidenceCol = Tables.centered(
                Tables.column("置信度", 90, r -> MatchLevel.formatScore(
                        r.detail().confidence().doubleValue() * 100) + "%"));
        TableColumn<Ranked, String> levelCol =
                Tables.badgeColumn("匹配等级", 110, r -> r.detail().matchLevel());
        resultTable.getColumns().addAll(rankCol, titleCol, companyCol, scoreCol,
                confidenceCol, levelCol);
        Tables.setup(resultTable, "该次运行暂无结果数据");
        resultTable.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Ranked selected = resultTable.getSelectionModel().getSelectedItem();
                if (selected != null && currentRunId > 0) {
                    nav.matchDetail(currentRunId, selected.detail().jobId());
                }
            }
        });

        resultBanner.getStyleClass().add("muted");
        resultHint.getStyleClass().add("muted");
        emptyResultLabel.getStyleClass().add("muted");

        // F-06:导出当前选中运行的 Top-N 结果 CSV(写导出审计 RECOMMENDATION_EXPORT)。
        exportButton.getStyleClass().add("btn-ghost");
        exportButton.setOnAction(event -> exportCsv());
        FlowPane resultToolbar = new FlowPane(10, 10);
        resultToolbar.getStyleClass().add("toolbar");
        resultToolbar.getChildren().add(exportButton);

        Card runCard = new Card("推荐历史", runTable);
        Card resultCard = new Card("历次推荐结果",
                resultBanner, resultToolbar, resultTable, resultHint);
        VBox.setVgrow(runCard, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(resultCard, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(new VBox(0, runCard, resultCard));
    }

    @Override
    java.util.function.Consumer<Page> bookmark() {
        long run = currentRunId;
        Ranked row = resultTable.getSelectionModel().getSelectedItem();
        long job = row == null ? 0 : row.detail().jobId();
        return page -> {
            HistoryPage history = (HistoryPage) page;
            history.restoreRun = run;
            history.restoreJob = job;
        };
    }

    @Override
    public void refresh() {
        Session owner = sessions.session();
        UI.db(() -> ctx.recommendationService().listRuns(owner, nav.workingStudentId()), rows -> {
            if (nav.isCurrent(this)) fill(rows);
        }, e -> {
            if (nav.isCurrent(this)) UI.error("加载失败", e);
        });
    }

    private void fill(List<RecommendationRun> runs) {
        runTable.setItems(FXCollections.observableArrayList(runs));
        if (runs.isEmpty()) {
            currentRunId = 0;
            resultTable.getItems().clear();
            resultBanner.setVisible(false);
            resultBanner.setManaged(false);
            resultTable.setVisible(false);
            resultTable.setManaged(false);
            resultHint.setVisible(false);
            resultHint.setManaged(false);
            emptyResultLabel.setVisible(true);
            emptyResultLabel.setManaged(true);
            return;
        }
        resultBanner.setVisible(true);
        resultBanner.setManaged(true);
        resultTable.setVisible(true);
        resultTable.setManaged(true);
        resultHint.setVisible(true);
        resultHint.setManaged(true);
        emptyResultLabel.setVisible(false);
        emptyResultLabel.setManaged(false);
        var resume = runs.stream().filter(r -> r.id() == restoreRun).findFirst().orElse(runs.getFirst());
        runTable.getSelectionModel().select(resume);
        runTable.scrollTo(resume);
    }

    /** 点击某次运行 → 回看该次 Top-N 结果(只读)。 */
    private void loadResults(RecommendationRun run) {
        currentRunId = run.id();
        long runId = run.id();
        Session session = sessions.session();
        resultTable.getItems().clear();
        UI.db(() -> ctx.recommendationService().getRunResults(session, runId), rows -> {
            if (nav.isCurrent(this) && currentRunId == runId) fillResults(rows);
        }, e -> {
            if (nav.isCurrent(this) && currentRunId == runId) UI.error("加载失败", e);
        });
    }

    private void fillResults(List<MatchDetail> results) {
        List<Ranked> rows = new ArrayList<>();
        if (results != null) {
            for (int i = 0; i < results.size(); i++) {
                rows.add(new Ranked(i + 1, results.get(i)));
            }
        }
        resultTable.setItems(FXCollections.observableArrayList(rows));
        if (currentRunId == restoreRun && restoreJob != 0) {
            rows.stream().filter(row -> row.detail().jobId() == restoreJob).findFirst().ifPresent(row -> {
                resultTable.getSelectionModel().select(row);
                resultTable.scrollTo(row);
            });
        }
        restoreRun = restoreJob = 0;
        resultBanner.setText("运行 #" + currentRunId + " · "
                + rows.size() + " 条入榜结果(点击左侧运行切换)");
    }

    /** F-06:导出当前选中运行的 Top-N 结果 CSV(未选运行时提示;写导出审计)。 */
    private void exportCsv() {
        long runId = currentRunId;
        if (runId <= 0) {
            UI.warn("导出结果", "请先在上方选择一次推荐运行,再导出该次结果。");
            return;
        }
        File file = FileSaver.pickSaveFile(this, "推荐结果.csv", "CSV 文件");
        if (file == null) {
            return;
        }
        Session session = sessions.session();
        UI.db(() -> {
            List<MatchDetail> results =
                    ctx.recommendationService().getRunResults(session, runId);
            List<MatchDetail> safe = results == null ? List.of() : results;
            // 查看结果已过服务层 READ 校验;导出统一经 ExportAuditService 留痕。
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("runId", runId);
            detail.put("resultCount", safe.size());
            ctx.exportAuditService().logExport(session, "RECOMMENDATION_EXPORT",
                    "recommendation_runs", runId, detail);
            return safe;
        }, results -> {
            List<List<String>> rows = new ArrayList<>();
            for (int i = 0; i < results.size(); i++) {
                rows.add(resultCsvRow(i + 1, results.get(i)));
            }
            String csv = CsvExporter.export(RESULT_CSV_HEADERS, rows);
            try {
                FileSaver.writeText(file, csv);
            } catch (IOException e) {
                UI.error("导出失败", e);
                return;
            }
            UI.info("导出成功", "已导出运行 #" + runId + " 的 " + rows.size()
                    + " 条推荐结果到:" + file.getName());
        }, e -> UI.error("导出失败", e));
    }

    /** 推荐结果行 → CSV 单元格(总分/置信度与表格同口径文本)。 */
    private static List<String> resultCsvRow(int rank, MatchDetail detail) {
        return List.of(
                String.valueOf(rank),
                detail.jobTitle(),
                detail.companyName(),
                detail.city(),
                MatchLevel.formatScore(detail.totalScore().doubleValue()),
                MatchLevel.formatScore(detail.confidence().doubleValue() * 100) + "%",
                detail.matchLevel().label());
    }

    private record Ranked(int rank, MatchDetail detail) {
    }
}