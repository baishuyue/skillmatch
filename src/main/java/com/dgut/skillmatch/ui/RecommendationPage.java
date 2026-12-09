package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 智能推荐页(E.12):生成按钮 + 最近一次推荐结果表。
 * 学生本人生成;老师(已授权)/管理员可在学生工作区代生成。
 */
public class RecommendationPage extends Page {
    private final Button generateButton = new Button("生成推荐");
    private final Label introLabel = new Label("基于技能画像、求职偏好与岗位要求生成 Top-N 匹配;"
            + "结果可在「推荐历史」中回看。");
    private final Label runBanner = new Label();
    private final TableView<Ranked> table = new TableView<>();
    private final Label emptyLabel =
            new Label("还没有推荐结果,点击「生成推荐」开始。");

    private long currentRunId;

    public RecommendationPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        generateButton.getStyleClass().add("btn-primary");
        generateButton.setOnAction(event -> generate());
        introLabel.getStyleClass().add("muted");
        introLabel.setWrapText(true);
        VBox actionBar = new VBox(10);
        actionBar.getChildren().addAll(generateButton, introLabel);

        TableColumn<Ranked, Integer> rankCol =
                Tables.centered(Tables.column("排名", 60, Ranked::rank));
        TableColumn<Ranked, String> titleCol =
                Tables.column("岗位", 190, r -> r.detail().jobTitle());
        TableColumn<Ranked, String> companyCol =
                Tables.column("公司", 150, r -> r.detail().companyName());
        TableColumn<Ranked, String> scoreCol =
                Tables.centered(Tables.column("总分", 80,
                        r -> MatchLevel.formatScore(r.detail().totalScore().doubleValue())));
        TableColumn<Ranked, String> confidenceCol =
                Tables.centered(Tables.column("置信度", 90,
                        r -> MatchLevel.formatScore(
                                r.detail().confidence().doubleValue() * 100) + "%"));
        TableColumn<Ranked, String> levelCol =
                Tables.badgeColumn("匹配等级", 110, r -> r.detail().matchLevel());
        table.getColumns().addAll(rankCol, titleCol, companyCol, scoreCol,
                confidenceCol, levelCol);
        Tables.setup(table, "暂无推荐结果");
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Ranked selected = table.getSelectionModel().getSelectedItem();
                if (selected != null && currentRunId > 0) {
                    nav.matchDetail(currentRunId, selected.detail().jobId());
                }
            }
        });

        runBanner.getStyleClass().add("muted");
        emptyLabel.getStyleClass().add("muted");
        Card card = new Card("智能推荐", actionBar, runBanner, table, emptyLabel);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        UI.db(() -> ctx.recommendationService()
                        .latestRun(sessions.session(), nav.workingStudentId()),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(GenerationResult latest) {
        if (latest == null) {
            currentRunId = 0;
            runBanner.setVisible(false);
            runBanner.setManaged(false);
            table.setVisible(false);
            table.setManaged(false);
            emptyLabel.setVisible(true);
            emptyLabel.setManaged(true);
            return;
        }
        currentRunId = latest.runId();
        runBanner.setVisible(true);
        runBanner.setManaged(true);
        runBanner.setText("算法版本 v" + latest.algorithmVersion()
                + " · 候选 " + latest.candidateCount() + " 个岗位"
                + " · 入榜 Top " + latest.topN());
        table.setVisible(true);
        table.setManaged(true);
        emptyLabel.setVisible(false);
        emptyLabel.setManaged(false);
        List<Ranked> rows = new ArrayList<>();
        List<MatchDetail> all = latest.results();
        for (int i = 0; i < all.size(); i++) {
            rows.add(new Ranked(i + 1, all.get(i)));
        }
        table.setItems(FXCollections.observableArrayList(rows));
    }

    private void generate() {
        generateButton.setDisable(true);
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            return ctx.recommendationService().generate(session, id);
        }, result -> {
            generateButton.setDisable(false);
            UI.info("生成完成", "已生成 Top-" + result.topN() + " 推荐,"
                    + "共评估 " + result.candidateCount() + " 个岗位。");
            this.fill(result);
        }, e -> {
            generateButton.setDisable(false);
            UI.error("生成失败", e);
        });
    }

    private record Ranked(int rank, MatchDetail detail) {
    }
}