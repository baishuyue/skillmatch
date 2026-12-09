package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 推荐历史页(E.16):历次推荐运行列表(时间/算法版本/候选数/入榜数);
 * 点击某次运行回看该次 Top-N 结果(历史只读,不覆盖当前推荐);
 * 双击结果行进入该次匹配详情(E.13)。
 * 本人/已授权老师/管理员可见(服务层 READ 校验);页面无写操作。
 */
public class HistoryPage extends Page {
    private final TableView<RecommendationRun> runTable = new TableView<>();
    private final TableView<Ranked> resultTable = new TableView<>();
    private final Label resultBanner = new Label();
    private final Label resultHint =
            new Label("双击结果行查看该次匹配详情;历史结果只读,不覆盖当前推荐。");
    private final Label emptyResultLabel =
            new Label("在上方选择一次运行,查看该次推荐结果。");

    private long currentRunId;

    public HistoryPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        TableColumn<RecommendationRun, String> timeCol = Tables.column("生成时间",
                150, r -> UI.dateTime(r.createdAt()));
        TableColumn<RecommendationRun, String> versionCol = Tables.centered(
                Tables.column("算法版本", 100, r -> "v" + r.algorithmVersion()));
        TableColumn<RecommendationRun, Integer> candidateCol = Tables.centered(
                Tables.column("候选岗位数", 100, RecommendationRun::candidateCount));
        TableColumn<RecommendationRun, Integer> topCol = Tables.centered(
                Tables.column("入榜数(Top-N)", 110, RecommendationRun::topN));
        runTable.getColumns().addAll(timeCol, versionCol, candidateCol, topCol);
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
                Tables.column("公司", 150, r -> r.detail().companyName());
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

        Card runCard = new Card("推荐历史", runTable);
        Card resultCard = new Card("历次推荐结果",
                resultBanner, resultTable, resultHint);
        VBox.setVgrow(runCard, javafx.scene.layout.Priority.ALWAYS);
        VBox.setVgrow(resultCard, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(new VBox(0, runCard, resultCard));
    }

    @Override
    public void refresh() {
        UI.db(() -> ctx.recommendationService()
                        .listRuns(sessions.session(), nav.workingStudentId()),
                this::fill, e -> UI.error("加载失败", e));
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
        runTable.getSelectionModel().selectFirst();
    }

    /** 点击某次运行 → 回看该次 Top-N 结果(只读)。 */
    private void loadResults(RecommendationRun run) {
        currentRunId = run.id();
        long runId = run.id();
        Session session = sessions.session();
        UI.db(() -> ctx.recommendationService().getRunResults(session, runId),
                this::fillResults, e -> UI.error("加载失败", e));
    }

    private void fillResults(List<MatchDetail> results) {
        List<Ranked> rows = new ArrayList<>();
        if (results != null) {
            for (int i = 0; i < results.size(); i++) {
                rows.add(new Ranked(i + 1, results.get(i)));
            }
        }
        resultTable.setItems(FXCollections.observableArrayList(rows));
        resultBanner.setText("运行 #" + currentRunId + " · "
                + rows.size() + " 条入榜结果(点击左侧运行切换)");
    }

    private record Ranked(int rank, MatchDetail detail) {
    }
}