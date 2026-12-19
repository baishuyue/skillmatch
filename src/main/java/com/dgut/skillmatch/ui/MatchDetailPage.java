package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AiTask;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.service.JobInterestService.InterestState;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.ClassicSkillSynopsis;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementGuidance;
import com.dgut.skillmatch.util.JsonUtils;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import com.dgut.skillmatch.ui.component.AdaptiveGrid;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

import java.util.Map;

/**
 * 匹配详情页(E.13):总分/等级徽标/置信度 + 五维文字拆解(每维无分值字段,
 * 按解释 JSON 文字行呈现,GAP-03) + 优势/差距表 + 岗位详情入口。
 * 分数拆解全部来自该次推荐落库的 match_results 快照,非前端计算。
 * 只读页:「生成学习路径」「收藏岗位」仅学生本人;「AI 求职建议」
 * 对本人/已授权老师/管理员显示(点击进入 E.15 并带上这次匹配)。
 */
public class MatchDetailPage extends Page {
    private final long runId;
    private final long jobId;

    private final VBox advanced = new VBox(12);
    private final Button toggle = new Button("展开计算依据与技能明细");
    private final Label titleLabel = new Label();
    private final Label companyLine = new Label();
    private final Label scoreValue = new Label();
    private final Label levelBadge = new Label();
    private final Label confidenceValue = new Label();
    private final Label snapshotHint =
            new Label("以下是推荐生成时的记录。修改档案后，重新生成即可查看新的分析。");
    private final Button jobDetailButton = new Button("查看岗位详情");
    private final Button aiAdviceButton = new Button("AI 求职建议");
    private final Button pathButton = new Button("生成学习路径");
    private final Button favoriteButton = new Button();
    private final RequirementsReport requirements = new RequirementsReport();
    private final VBox dimBox = new VBox(8);
    private final VBox insightBox = new VBox(8);
    private final Label emptyInsightLabel = new Label("暂无更多匹配依据。");
    private final TableView<Map<String, Object>> strengthTable = new TableView<>();
    private final TableView<Map<String, Object>> gapTable = new TableView<>();
    private final Label emptyDimLabel =
            new Label("该次推荐未写入解释数据。");
    private ActionJournalCard journal;
    private boolean favorited;

    public MatchDetailPage(AppContext ctx, SessionManager sessions,
                           long runId, long jobId) {
        super(ctx, sessions);
        this.runId = runId;
        this.jobId = jobId;
    }

    @Override
    protected void build() {
        titleLabel.getStyleClass().add("h1");
        companyLine.getStyleClass().add("muted");
        snapshotHint.getStyleClass().add("muted");
        snapshotHint.setWrapText(true);

        scoreValue.getStyleClass().add("kpi-value");
        Label scoreLabel = new Label("总分(/100)");
        scoreLabel.getStyleClass().add("kpi-label");
        VBox scoreCard = new VBox(scoreValue, scoreLabel);
        scoreCard.getStyleClass().add("kpi-card");

        levelBadge.getStyleClass().add("match-badge");
        Label levelLabel = new Label("匹配等级");
        levelLabel.getStyleClass().add("kpi-label");
        VBox levelCard = new VBox(levelBadge, levelLabel);
        levelCard.getStyleClass().add("kpi-card");

        confidenceValue.getStyleClass().add("kpi-value");
        Label confidenceLabel = new Label("画像完整度");
        confidenceLabel.getStyleClass().add("kpi-label");
        VBox confidenceCard = new VBox(confidenceValue, confidenceLabel);
        confidenceCard.getStyleClass().add("kpi-card");

        HBox kpiRow = new HBox(14, scoreCard, levelCard, confidenceCard);

        jobDetailButton.getStyleClass().add("btn-ghost");
        jobDetailButton.setOnAction(event -> nav.jobDetail(jobId));
        aiAdviceButton.getStyleClass().add("btn-primary");
        aiAdviceButton.setOnAction(event ->
                nav.aiAssistant(runId, jobId, AiTask.MATCH_EXPLAIN));
        pathButton.getStyleClass().add("btn-ghost");
        pathButton.setVisible(false);
        pathButton.managedProperty().bind(pathButton.visibleProperty());
        pathButton.setOnAction(event -> generatePath());
        favoriteButton.getStyleClass().add("btn-ghost");
        favoriteButton.setOnAction(event -> toggleFavorite());
        FlowPane actions = new FlowPane(10, 10, jobDetailButton, aiAdviceButton,
                pathButton, favoriteButton);
        actions.getStyleClass().add("toolbar");

        dimBox.getStyleClass().add("ai-list");
        emptyDimLabel.getStyleClass().add("muted");
        insightBox.getStyleClass().add("ai-list");
        emptyInsightLabel.getStyleClass().add("muted");

        strengthTable.getColumns().addAll(skillCol(), levelCol(), requiredCol(),
                weightCol(), coverageCol("覆盖率"));
        Tables.setup(strengthTable, "无优势技能记录");
        gapTable.getColumns().addAll(skillCol(), levelCol(), requiredCol(),
                weightCol(), gapCol());
        Tables.setup(gapTable, "无差距技能记录");

        VBox header = new VBox(8, titleLabel, companyLine, kpiRow, snapshotHint);
        Card headerCard = new Card("匹配概览", header, actions);
        Card dimCard = new Card("五维拆解(逐维说明)", dimBox, emptyDimLabel);
        VBox.setVgrow(dimCard, javafx.scene.layout.Priority.ALWAYS);
        Card insightCard = new Card("匹配依据与提升建议",
                insightBox, emptyInsightLabel);
        Card strengthCard = new Card("优势技能", strengthTable);
        VBox.setVgrow(strengthCard, javafx.scene.layout.Priority.ALWAYS);
        Card gapCard = new Card("技能待核对（含未填项）", gapTable);
        VBox.setVgrow(gapCard, javafx.scene.layout.Priority.ALWAYS);
        AdaptiveGrid tables = new AdaptiveGrid(490, strengthCard, gapCard);

        Label conditionNote = new Label("明细按推荐当时的岗位记录展示。优先项不是必需条件；未区分表示记录中没有可识别的类别。");
        conditionNote.getStyleClass().add("muted");
        conditionNote.setWrapText(true);
        advanced.getChildren().addAll(dimCard, insightCard, conditionNote, tables);
        advanced.setId("match-calculation");
        advanced.setVisible(false);
        advanced.managedProperty().bind(advanced.visibleProperty());
        toggle.setId("match-expand");
        toggle.getStyleClass().add("btn-ghost");
        toggle.setOnAction(event -> {
            advanced.setVisible(!advanced.isVisible());
            toggle.setText(advanced.isVisible() ? "收起计算依据与技能明细" : "展开计算依据与技能明细");
        });
        getChildren().addAll(headerCard, requirements);
        if (sessions.role() == Role.STUDENT && viewingOwn()) {
            journal = new ActionJournalCard(this);
            getChildren().add(journal);
        }
        getChildren().addAll(toggle, advanced);
    }

    @Override
    java.util.function.Consumer<Page> bookmark() {
        boolean expanded = advanced.isVisible();
        return page -> {
            if (expanded) ((MatchDetailPage) page).toggle.fire();
        };
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        boolean own = sessions.role() == Role.STUDENT && viewingOwn();
        if (journal != null) journal.reset();
        long run = runId;
        long job = jobId;
        UI.db(() -> {
            var snapshot = ctx.recommendationService().getMatchSnapshot(session, run, job);
            InterestState state = own
                    ? ctx.interestService().getInterestState(session, job) : null;
            return new Loaded(snapshot.detail(), snapshot.createdAt(), state);
        }, loaded -> {
            if (sessions.session() == session && nav.isCurrent(this)) fill(loaded);
        }, e -> {
            if (sessions.session() == session && nav.isCurrent(this)) UI.error("加载失败", e);
        });
    }

    private void fill(Loaded loaded) {
        MatchDetail detail = loaded.detail();
        if (detail == null) {
            showEmpty("该次推荐中不含此岗位,或推荐记录已被删除。");
            return;
        }
        boolean own = sessions.role() == Role.STUDENT && viewingOwn();
        requirements.show(detail, loaded.createdAt());
        if (own && journal != null) journal.detail(runId, jobId);
        snapshotHint.setText("推荐生成于 " + UI.dateTime(loaded.createdAt())
                + "。评分和条件按当时记录，岗位名称、公司和城市为当前资料。修改档案后请重新生成。");
        titleLabel.setText(detail.jobTitle());
        companyLine.setText(detail.companyName() + " · "
                + UI.orDash(detail.city()));

        scoreValue.setText(MatchLevel.formatScore(
                detail.totalScore().doubleValue()));
        levelBadge.setText(detail.matchLevel().label());
        levelBadge.getStyleClass().add("match-" + detail.matchLevel().cssClass());
        confidenceValue.setText(MatchLevel.formatScore(
                detail.confidence().doubleValue() * 100) + "%");

        Map<String, Object> explanation =
                JsonUtils.readMap(detail.explanationJson());
        var strengths = JsonUtils.readListOfMaps(detail.strengthsJson());
        var gaps = JsonUtils.readListOfMaps(detail.gapsJson());
        dimBox.getChildren().clear();
        for (String[] line : DIMENSIONS) {
            String key = line[0];
            Object value = explanation == null ? null : explanation.get(key);
            if (value == null) {
                continue;
            }
            Label name = new Label(line[1]);
            name.getStyleClass().add("form-label");
            name.setMinWidth(120);
            String synopsis = String.valueOf(value);
            Label text = new Label("skill".equals(key) ? ClassicSkillSynopsis.checkedText(synopsis, strengths, gaps) : synopsis);
            text.setWrapText(true);
            text.getStyleClass().add("ai-summary");
            HBox row = new HBox(10, name, text);
            row.getStyleClass().add("score-row");
            dimBox.getChildren().add(row);
        }
        emptyDimLabel.setVisible(dimBox.getChildren().isEmpty());
        emptyDimLabel.setManaged(dimBox.getChildren().isEmpty());

        strengthTable.setItems(FXCollections.observableArrayList(strengths));
        gapTable.setItems(FXCollections.observableArrayList(gaps));
        fillInsights(detail, explanation);

        InterestState state = loaded.state();
        favorited = state != null && state.favorited();
        pathButton.setVisible(own && RequirementAudit.read(detail)
                .filter(audit -> ActionGuidance.plan(audit).kind() == ActionGuidance.Kind.PRACTICE).isPresent());
        favoriteButton.setVisible(own);
        favoriteButton.setManaged(own);
        if (own) {
            favoriteButton.setText(favorited ? "★ 已收藏(点击取消)" : "☆ 收藏岗位");
        }
    }

    /** 算法洞察:反事实、图谱路径、v4 校准与特征归因(全部来自落库快照)。 */
    private void fillInsights(MatchDetail detail, Map<String, Object> explanation) {
        insightBox.getChildren().clear();

        Object ltrSummary = explanation == null ? null : explanation.get("ltrSummary");
        if (ltrSummary != null) {
            addInsightLine("综合评分", String.valueOf(ltrSummary));
        }
        Object attribution = explanation == null ? null : explanation.get("featureAttribution");
        if (attribution instanceof java.util.List<?> rows && !rows.isEmpty()) {
            StringBuilder text = new StringBuilder();
            for (Object row : rows) {
                if (row instanceof Map<?, ?> m) {
                    if (!text.isEmpty()) {
                        text.append(";");
                    }
                    text.append(m.get("feature")).append(" = ").append(m.get("value"))
                            .append("(贡献 ").append(m.get("contribution")).append(")");
                }
            }
            addInsightLine("特征归因 Top5", text.toString());
        }

        MatchInsights insights = detail.insights();
        SkillEvidence.read(detail).ifPresent(e -> addInsightLine("技能核对", EvidencePreview.summary(e)
                + "。区间下限不计未填项，上限假设未填项全部达标；这不是综合分或录用概率。"));
        if (sessions.role() == Role.ADMIN && explanation != null && explanation.get("recommendationPolicy") != null) {
            addInsightLine("推荐策略", explanation.get("recommendationPolicy").toString());
        }
        if (sessions.role() == Role.ADMIN && insights.effectiveVersion() != null) {
            StringBuilder text = new StringBuilder("v").append(insights.effectiveVersion());
            if (insights.requestedVersion() != null
                    && !insights.requestedVersion().equals(insights.effectiveVersion())) {
                text.append("(请求 v").append(insights.requestedVersion()).append(")");
            }
            if (insights.fallbackReason() != null) {
                text.append(" · 回退原因 ").append(insights.fallbackReason());
            }
            addInsightLine("生效版本", text.toString());
        }
        RequirementAudit.read(detail).ifPresent(audit -> {
            var scenario = RequirementGuidance.scenario(detail, audit).strip();
            if (!scenario.isEmpty()) {
                addInsightLine("单项试算", ActionGuidance.plan(audit).focus().name() + " · " + scenario);
            }
        });
        if (insights.graphPaths() != null && !insights.graphPaths().isEmpty()) {
            StringBuilder text = new StringBuilder();
            for (MatchInsights.GraphPath path : insights.graphPaths()) {
                if (!text.isEmpty()) {
                    text.append(";");
                }
                text.append(path.target()).append(":")
                        .append(String.join(" → ", path.path()));
            }
            addInsightLine("技能图谱路径", text.toString());
        }
        if (Boolean.TRUE.equals(insights.mmrApplied())) {
            addInsightLine("岗位多样性调整",
                    "已生效" + (insights.rankBeforeMmr() == null ? ""
                            : ",重排前第 " + insights.rankBeforeMmr() + " 名"));
        }

        boolean empty = insightBox.getChildren().isEmpty();
        emptyInsightLabel.setVisible(empty);
        emptyInsightLabel.setManaged(empty);
    }

    private void addInsightLine(String name, String text) {
        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("form-label");
        nameLabel.setMinWidth(120);
        Label textLabel = new Label(text);
        textLabel.setWrapText(true);
        textLabel.getStyleClass().add("ai-summary");
        HBox row = new HBox(10, nameLabel, textLabel);
        row.getStyleClass().add("score-row");
        insightBox.getChildren().add(row);
    }

    private void showEmpty(String message) {
        requirements.clear();
        pathButton.setVisible(false);
        titleLabel.setText("未找到匹配详情");
        companyLine.setText("");
        scoreValue.setText("—");
        levelBadge.setText("—");
        confidenceValue.setText("—");
        dimBox.getChildren().clear();
        insightBox.getChildren().clear();
        emptyInsightLabel.setVisible(true);
        emptyInsightLabel.setManaged(true);
        emptyDimLabel.setText(message);
        emptyDimLabel.setVisible(true);
        emptyDimLabel.setManaged(true);
        strengthTable.getItems().clear();
        gapTable.getItems().clear();
        pathButton.setVisible(false);
        favoriteButton.setVisible(false);
        favoriteButton.setManaged(false);
    }

    // ------------------------------------------------------------ 操作

    /** 收藏/取消收藏(E.11 同款开关逻辑;仅本人按钮可见)。 */
    private void toggleFavorite() {
        Session session = sessions.session();
        long job = jobId;
        if (favorited) {
            UI.db(() -> {
                ctx.interestService().removeFavorite(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        } else {
            UI.db(() -> {
                ctx.interestService().addFavorite(session, job);
                return true;
            }, ok -> refresh(), e -> UI.error("操作失败", e));
        }
    }

    /** 基于最近一次推荐中该岗位的差距生成学习路径(仅本人)。 */
    private void generatePath() {
        boolean confirmed = UI.confirm("生成学习路径",
                "仅当这次推荐仍是最新记录时生成。除已知必需差距外，路径还会加入优势或当前档案中的技能作巩固，并非额外岗位要求。继续吗？");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long job = jobId;
        UI.db(() -> {
            ctx.learningPathService().generateFromLatest(session,
                    nav.workingStudentId(), job, runId);
            return true;
        }, ok -> {
            UI.info("已生成", "学习路径已生成,正在进入「学习路径」页。");
            nav.learningPath();
        }, e -> UI.error("生成失败", e));
    }

    // ------------------------------------------------------------ 列构建

    private static TableColumn<Map<String, Object>, String> skillCol() {
        return Tables.column("技能", 150, m -> text(m.get("skill")));
    }

    private static TableColumn<Map<String, Object>, String> levelCol() {
        return Tables.centered(Tables.column("当前等级", 90,
                m -> missing(m) ? "未填" : text(m.get("level")) + " 级"));
    }

    private static TableColumn<Map<String, Object>, String> requiredCol() {
        return Tables.centered(Tables.column("岗位条件与目标", 140,
                m -> RequirementType.recordedLabel(m.get("importance")) + " · " + text(m.get("requiredLevel")) + " 级"));
    }

    private static TableColumn<Map<String, Object>, String> weightCol() {
        return Tables.centered(Tables.column("权重", 80,
                m -> text(m.get("weight"))));
    }

    private static TableColumn<Map<String, Object>, String> coverageCol(
            String title) {
        return Tables.centered(Tables.column(title, 90,
                m -> text(m.get("coverage"))));
    }

    private static TableColumn<Map<String, Object>, String> gapCol() {
        return Tables.centered(Tables.column("距目标", 90,
                m -> missing(m) ? "待核对" : text(m.get("gap")) + " 级"));
    }

    private static boolean missing(Map<String, Object> row) {
        return Boolean.FALSE.equals(row.get("selfRated")) || !ClassicSkillSynopsis.validLevel(row.get("level"));
    }

    private static String text(Object value) {
        return value == null ? "—" : String.valueOf(value);
    }

    private record Loaded(MatchDetail detail, java.time.LocalDateTime createdAt, InterestState state) {
    }

    /** 五维拆解行的解释 JSON key → 展示名(逐维文字行,GAP-03)。 */
    private static final String[][] DIMENSIONS = {
            {"summary", "总分拆解"},
            {"skill", "技能匹配(45 分)"},
            {"preference", "求职意向(20 分)"},
            {"background", "专业背景(15 分)"},
            {"experience", "项目实习(10 分)"},
            {"potential", "成长潜力(10 分)"},
            {"confidence", "置信度"},
            {"relatedExperience", "相关实习"}
    };
}