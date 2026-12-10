package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.service.CompetitivenessService.CompetitivenessResult;
import com.dgut.skillmatch.service.CompetitivenessService.PeerFilter;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.List;
import java.util.function.Function;

/**
 * 竞争力分析页(P8-D 高级功能 §3):专业/方向/年级同伴筛选 + 目标岗位 →
 * 综合竞争力分 + 百分位(「超过 X% 的模拟同伴」)+ 六维雷达 +
 * 优势/差距(与同伴中位数比)+ 3 条「提升空间」式建议 + 样本量标注。
 *
 * <p>同伴池为演示学生 + 固定种子合成同伴(模拟数据 · 免费 · 课程演示),
 * 不含真实用户对比;N&lt;10 时标注「样本不足,仅供参考」。
 * 老师工作区只读分析(筛选表单不隐藏,服务层写审计)。
 */
public class CompetitivenessPage extends Page {
    private final ComboBox<JobSummary> jobBox = new ComboBox<>();
    private final ComboBox<Major> majorBox = new ComboBox<>();
    private final ComboBox<JobCategory> directionBox = new ComboBox<>();
    private final ComboBox<String> gradeBox = new ComboBox<>();
    private final Button analyzeButton = new Button("开始分析");
    private final VBox resultBox = new VBox(12);

    public CompetitivenessPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        Label title = new Label("竞争力分析");
        title.getStyleClass().add("h1");
        Label banner = new Label("模拟数据 · 免费 · 课程演示:竞争力基于本人技能画像与"
                + "固定种子的模拟同伴池(演示学生 + " + PeerPool.SYNTHETIC_COUNT
                + " 名合成同伴),不含真实招聘数据与真实用户对比。");
        banner.getStyleClass().add("banner-info");
        banner.setWrapText(true);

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
        jobBox.setPromptText("选择对照的目标岗位");
        majorBox.setMaxWidth(Double.MAX_VALUE);
        directionBox.setMaxWidth(Double.MAX_VALUE);
        gradeBox.setMaxWidth(Double.MAX_VALUE);

        Label jobLabel = new Label("目标岗位");
        jobLabel.getStyleClass().add("form-label");
        Label majorLabel = new Label("同伴专业");
        majorLabel.getStyleClass().add("form-label");
        Label directionLabel = new Label("同伴方向");
        directionLabel.getStyleClass().add("form-label");
        Label gradeLabel = new Label("同伴年级");
        gradeLabel.getStyleClass().add("form-label");

        VBox filterPane = new VBox(6, majorLabel, majorBox,
                directionLabel, directionBox, gradeLabel, gradeBox);
        HBox filterRow = new HBox(16, filterPane, new VBox());
        HBox.setHgrow(filterPane, javafx.scene.layout.Priority.ALWAYS);

        analyzeButton.getStyleClass().add("btn-primary");
        analyzeButton.setOnAction(event -> analyze());

        Label sampleHint = new Label("筛选为「不限」时使用全部模拟同伴;"
                + "筛选后样本量相应减少,不足 10 人时结果仅作参考。");
        sampleHint.getStyleClass().add("muted");
        sampleHint.setWrapText(true);

        VBox form = new VBox(10, jobLabel, jobBox, filterRow, analyzeButton, sampleHint);
        Card formCard = new Card("分析设置", form);
        Card resultCard = new Card("分析结果", resultBox);
        getChildren().addAll(title, banner, formCard, resultCard);
    }

    @Override
    public void refresh() {
        Session session = sessions.session();
        UI.db(() -> {
            List<Major> majors = ctx.majorDao().list();
            List<JobCategory> categories = ctx.jobCategoryDao().list();
            List<JobSummary> jobs = ctx.jobService().searchPublishedJobs(session,
                    new JobDao.JobSearch(null, null, null, null, null,
                            "published_at", "DESC", 1, 100)).jobs();
            return new Loaded(majors, categories, jobs);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        fillOptionBox(majorBox, loaded.majors(), Major::name);
        fillOptionBox(directionBox, loaded.categories(), JobCategory::name);
        ObservableList<String> grades = FXCollections.observableArrayList();
        grades.add(null);
        grades.addAll(PeerPool.GRADES);
        gradeBox.setItems(grades);
        gradeBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(String grade) {
                return grade == null ? "不限" : grade;
            }

            @Override
            public String fromString(String string) {
                return null;
            }
        });
        if (gradeBox.getSelectionModel().isEmpty()) {
            gradeBox.getSelectionModel().selectFirst();
        }
        jobBox.setItems(FXCollections.observableArrayList(loaded.jobs()));
        if (jobBox.getSelectionModel().isEmpty() && !loaded.jobs().isEmpty()) {
            jobBox.getSelectionModel().selectFirst();
        }
        if (resultBox.getChildren().isEmpty()) {
            resultBox.getChildren().add(
                    placeholder("选择目标岗位与同伴范围,点击「开始分析」。"));
        }
    }

    /** 填充带「不限」空选项的下拉框(首项 null = 不限)。 */
    private <T> void fillOptionBox(ComboBox<T> box, List<T> items,
                                    Function<T, String> text) {
        ObservableList<T> options = FXCollections.observableArrayList();
        options.add(null);
        options.addAll(items);
        box.setItems(options);
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(T item) {
                return item == null ? "不限" : text.apply(item);
            }

            @Override
            public T fromString(String string) {
                return null;
            }
        });
        if (box.getSelectionModel().isEmpty()) {
            box.getSelectionModel().selectFirst();
        }
    }

    private void analyze() {
        JobSummary job = jobBox.getValue();
        if (job == null) {
            UI.warn("请选择目标岗位", "请先选择要对照的目标岗位");
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long jobId = job.id();
        PeerFilter filter = currentFilter();
        UI.db(() -> ctx.competitivenessService()
                        .analyze(session, studentId, jobId, filter),
                this::fillResult, e -> UI.error("分析失败", e));
    }

    private PeerFilter currentFilter() {
        Major major = majorBox.getValue();
        JobCategory category = directionBox.getValue();
        String grade = gradeBox.getValue();
        return new PeerFilter(major == null ? null : major.id(),
                category == null ? null : category.id(), grade);
    }

    private void fillResult(CompetitivenessResult result) {
        Label scoreLabel = new Label("综合竞争力 "
                + MatchLevel.formatScore(result.score()) + "("
                + MatchLevel.fromScore(result.score()).label() + ")");
        scoreLabel.getStyleClass().add("kpi-value");
        Label jobLabel = new Label("目标岗位:" + result.jobTitle());
        jobLabel.getStyleClass().add("muted");

        String percentileText;
        if (result.percentile().insufficient()) {
            percentileText = "样本不足,仅供参考";
        } else {
            percentileText = "超过 " + result.percentile().value()
                    + "% 的模拟同伴";
        }
        Label percentileLabel = new Label(percentileText);
        Label sampleLabel = new Label("样本:N = " + result.percentile().sampleSize()
                + "(演示学生 " + result.demoPeerCount() + " + 合成同伴 "
                + result.syntheticPeerCount() + ",模拟),仅供参考");
        sampleLabel.getStyleClass().add("muted");
        sampleLabel.setWrapText(true);

        VBox radarBox = new VBox(6);
        radarBox.getChildren().addAll(
                new RadarChart(280, result.dimensionLabels(), result.dimensionValues()),
                new Label("六维均为 0-100% 归一值(本人与模拟同伴同一口径,模拟)。"));

        Label advantageTitle = new Label("优势维度(前 2)");
        advantageTitle.getStyleClass().add("card-title");
        VBox advantageBox = new VBox(6);
        if (result.advantages().isEmpty()) {
            advantageBox.getChildren().add(
                    new Label("暂无领先模拟同伴中位数的维度,持续积累即可。"));
        } else {
            for (String text : result.advantages()) {
                Label line = new Label(text);
                line.setWrapText(true);
                advantageBox.getChildren().add(line);
            }
        }

        Label gapTitle = new Label("提升空间");
        gapTitle.getStyleClass().add("card-title");
        VBox gapBox = new VBox(6);
        if (result.gaps().isEmpty()) {
            gapBox.getChildren().add(new Label("各维度均不落后于模拟同伴中位数。"));
        } else {
            for (String text : result.gaps()) {
                Label line = new Label(text);
                line.setWrapText(true);
                gapBox.getChildren().add(line);
            }
        }

        Label adviceTitle = new Label("建议(" + result.suggestions().size() + " 条)");
        adviceTitle.getStyleClass().add("card-title");
        VBox adviceBox = new VBox(6);
        for (int i = 0; i < result.suggestions().size(); i++) {
            Label line = new Label((i + 1) + ". " + result.suggestions().get(i));
            line.setWrapText(true);
            adviceBox.getChildren().add(line);
        }

        resultBox.getChildren().setAll(
                new VBox(6, scoreLabel, jobLabel, percentileLabel, sampleLabel),
                radarBox,
                new VBox(6, advantageTitle, advantageBox),
                new VBox(6, gapTitle, gapBox),
                new VBox(6, adviceTitle, adviceBox));
    }

    private static Label placeholder(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("muted");
        return label;
    }

    private record Loaded(List<Major> majors, List<JobCategory> categories,
                          List<JobSummary> jobs) {
    }
}