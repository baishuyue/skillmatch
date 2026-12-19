package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.ResumeAnalysisDao.ResumeAnalysisRow;
import com.dgut.skillmatch.service.ResumeAnalysisService.AnalysisOutcome;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.List;

/**
 * 简历诊断页(P8-D 高级功能 §2.10):目标岗位选择 + 简历文本粘贴 +
 * 隐私提示(先脱敏,不保存原文)+ 诊断结果(总分/雷达六维/缺失关键词/
 * 建议/改写示例)+ 本人历史与删除。老师工作区只读(隐藏诊断表单,
 * 只看历史,服务层写审计)。全程本地计算,无大模型调用(设计预留,
 * 默认关闭);所有结果标注「模拟数据 · 免费 · 课程演示」。
 */
public class ResumeAnalysisPage extends Page {
    private final ComboBox<JobSummary> jobBox = new ComboBox<>();
    private final TextArea resumeArea = new TextArea();
    private final Button analyzeButton = new Button("开始诊断");
    private final VBox resultBox = new VBox(12);
    private final TableView<ResumeAnalysisRow> historyTable = new TableView<>();
    private final Button deleteButton = new Button("删除本条");
    private final VBox formCard = new VBox(10);

    public ResumeAnalysisPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        Label title = new Label("简历诊断");
        title.getStyleClass().add("h1");
        Label banner = new Label("模拟数据 · 免费 · 课程演示:诊断基于技能词典与本地模板,"
                + "不含真实招聘数据与大模型调用。");
        banner.getStyleClass().add("banner-info");

        jobBox.setMaxWidth(Double.MAX_VALUE);
        jobBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(JobSummary job) {
                return job == null ? "" : job.title() + "(" + job.companyName() + ")";
            }

            @Override
            public JobSummary fromString(String string) {
                return null;
            }
        });
        resumeArea.setWrapText(true);
        resumeArea.setPrefRowCount(10);
        resumeArea.setPromptText("粘贴简历全文(100-5000 字):建议包含教育经历、项目经历、"
                + "实习经历、专业技能、证书荣誉、自我评价六类段落。");
        analyzeButton.getStyleClass().add("btn-primary");
        analyzeButton.setOnAction(event -> analyze());

        Label privacy = new Label("隐私提示:简历会先脱敏(手机号/邮箱/身份证/档案姓名/学号"
                + "替换为占位标记);原文不会保存,只保存 SHA-256 哈希与脱敏文本。");
        privacy.getStyleClass().add("muted");
        Label jobLabel = new Label("目标岗位");
        jobLabel.getStyleClass().add("form-label");
        Label resumeLabel = new Label("简历文本");
        resumeLabel.getStyleClass().add("form-label");
        formCard.getChildren().addAll(jobLabel, jobBox, resumeLabel, resumeArea,
                analyzeButton, privacy);

        Card analyzeCard = new Card("新建诊断", formCard);
        Card resultCard = new Card("诊断结果", resultBox);
        deleteButton.getStyleClass().add("btn-danger");
        deleteButton.setDisable(true);
        deleteButton.setOnAction(event -> deleteSelected());

        Label historyHint = new Label("本人最近 50 次诊断记录;老师/管理员经学生工作区查看"
                + "(审计留痕),删除仅限本人或管理员。");
        historyHint.getStyleClass().add("muted");

        TableColumn<ResumeAnalysisRow, String> timeCol =
                Tables.column("时间", 150, row -> UI.dateTime(row.createdAt()));
        TableColumn<ResumeAnalysisRow, String> jobCol =
                Tables.column("目标岗位", 200, ResumeAnalysisRow::jobTitle);
        TableColumn<ResumeAnalysisRow, String> scoreCol =
                Tables.centered(Tables.column("总分", 80, row ->
                        MatchLevel.formatScore(row.score())));
        TableColumn<ResumeAnalysisRow, String> missingCol =
                Tables.column("缺失关键词", 340,
                        row -> String.join("、", row.missingKeywords()));
        historyTable.getColumns().addAll(timeCol, jobCol, scoreCol, missingCol);
        historyTable.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> deleteButton.setDisable(now == null));
        Tables.setup(historyTable, "暂无诊断记录");

        Card historyCard = new Card("诊断历史", historyHint, historyTable, deleteButton);
        getChildren().addAll(title, banner, analyzeCard, resultCard, historyCard);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> {
            List<JobSummary> jobs = ctx.jobService().searchPublishedJobs(session,
                    new JobDao.JobSearch(null, null, null, null, null,
                            "published_at", "DESC", 1, 100)).jobs();
            List<ResumeAnalysisRow> history = ctx.resumeAnalysisService()
                    .listHistory(session, nav.workingStudentId());
            return new Loaded(jobs, history);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        boolean editable = sessions.role() != Role.ADVISOR;
        formCard.setVisible(editable);
        formCard.setManaged(editable);
        jobBox.setItems(FXCollections.observableArrayList(loaded.jobs()));
        if (!loaded.jobs().isEmpty() && jobBox.getValue() == null) {
            jobBox.getSelectionModel().selectFirst();
        }
        historyTable.setItems(FXCollections.observableArrayList(loaded.history()));
        if (loaded.history().isEmpty()) {
            resultBox.getChildren().setAll(placeholder("暂无诊断结果,填写后点击「开始诊断」。"));
        }
    }

    private void analyze() {
        JobSummary job = jobBox.getValue();
        String text = resumeArea.getText();
        if (job == null) {
            UI.warn("请选择目标岗位", "请先选择要对照的目标岗位");
            return;
        }
        if (text == null || text.isBlank()) {
            UI.warn("请填写简历文本", "请粘贴简历全文(100-5000 字)");
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long jobId = job.id();
        UI.db(() -> ctx.resumeAnalysisService()
                        .analyze(session, studentId, jobId, text),
                this::fillResult, e -> UI.error("诊断失败", e));
    }

    private void fillResult(AnalysisOutcome outcome) {
        Label scoreLabel = new Label("总分 " + MatchLevel.formatScore(outcome.score())
                + "(" + MatchLevel.fromScore(outcome.score()).label() + ")");
        scoreLabel.getStyleClass().add("kpi-value");
        Label sampleLabel = new Label("模拟数据 · 免费 · 课程演示");
        sampleLabel.getStyleClass().add("muted");

        List<String> labels = List.of("结构", "关键词", "证据", "表达", "格式", "契合");
        List<Double> values = outcome.dimensionValues();
        VBox radarBox = new VBox(6);
        radarBox.getChildren().setAll(
                new RadarChart(280, labels, values),
                new Label("六维得分均为 0-100% 归一值(模拟)。"));

        Label missingTitle = new Label("缺失关键词");
        missingTitle.getStyleClass().add("card-title");
        VBox missingBox = new VBox(6);
        if (outcome.missingKeywords().isEmpty()) {
            missingBox.getChildren().add(new Label("目标岗位关键词均已覆盖。"));
        } else {
            for (String keyword : outcome.missingKeywords()) {
                Label tag = new Label(keyword);
                tag.getStyleClass().add("tag");
                missingBox.getChildren().add(tag);
            }
        }

        Label adviceTitle = new Label("改进建议(" + outcome.suggestions().size() + " 条)");
        adviceTitle.getStyleClass().add("card-title");
        VBox adviceBox = new VBox(6);
        for (int i = 0; i < outcome.suggestions().size(); i++) {
            adviceBox.getChildren().add(new Label((i + 1) + ". " + outcome.suggestions().get(i)));
        }

        Label rewriteTitle = new Label("改写建议");
        rewriteTitle.getStyleClass().add("card-title");
        VBox rewriteBox = new VBox(6, rewriteTitle);
        if (!outcome.rewriteOriginal().isBlank()) {
            Label originalLabel = new Label("简历原句：" + outcome.rewriteOriginal());
            originalLabel.setWrapText(true);
            originalLabel.getStyleClass().add("muted");
            rewriteBox.getChildren().add(originalLabel);
        }
        Label prompt = new Label("写作提示：" + outcome.rewriteExample());
        prompt.setWrapText(true);
        rewriteBox.getChildren().add(prompt);

        Label previewTitle = new Label("脱敏预览");
        previewTitle.getStyleClass().add("card-title");
        Label previewLabel = new Label(outcome.redactedPreview() + "……");
        previewLabel.setWrapText(true);
        previewLabel.getStyleClass().add("small");
        VBox previewBox = new VBox(6, previewTitle, previewLabel);

        resultBox.getChildren().setAll(
                new VBox(6, scoreLabel, sampleLabel), radarBox,
                new VBox(6, missingTitle, missingBox),
                new VBox(6, adviceTitle, adviceBox),
                rewriteBox, previewBox);
        refreshHistoryQuiet();
    }

    private void refreshHistoryQuiet() {
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        UI.db(() -> ctx.resumeAnalysisService().listHistory(session, studentId),
                rows -> historyTable.setItems(FXCollections.observableArrayList(rows)),
                e -> UI.error("加载失败", e));
    }

    private void deleteSelected() {
        ResumeAnalysisRow selected = historyTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("删除诊断记录",
                "确定删除 " + UI.dateTime(selected.createdAt()) + " 的诊断记录吗?");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long analysisId = selected.id();
        UI.db(() -> {
            ctx.resumeAnalysisService().delete(session, analysisId);
            return true;
        }, ok -> refreshHistoryQuiet(), e -> UI.error("删除失败", e));
    }

    private static Label placeholder(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("muted");
        return label;
    }

    private record Loaded(List<JobSummary> jobs, List<ResumeAnalysisRow> history) {
    }
}