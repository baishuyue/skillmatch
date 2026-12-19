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
import com.dgut.skillmatch.ui.component.Badge;
import com.dgut.skillmatch.ui.component.DataBar;
import com.dgut.skillmatch.ui.component.EmptyState;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.List;
import java.util.function.Function;

/**
 * 竞争力分析页(P8-D 高级功能 §3):专业/方向/年级同伴筛选 + 目标岗位 →
 * 综合竞争力分 + 百分位(「超过 X% 的模拟同伴」)+ 六维雷达 +
 * 优势/差距(与同伴中位数比)+ 3 条「提升空间」式建议 + 样本量标注。
 *
 * <p>§13.11 布局:KPI 卡(0-100 分大数字 + 等级徽标 + 百分位)→
 * 六维画像卡(左雷达(大 340)+ 右六维 DataBar 条,条色按分数分层)→
 * 优势维度 / 提升空间 / 建议三张并排卡片 → 样本量与口径标注沉底。
 * 结果区卡片直接挂在页面 VBox(不再包一层「分析结果」卡,避免卡中卡);
 * 未分析时用 EmptyState 占位。所有换行标签做宽度中和
 * (min 0 / pref 0 / max MAX_VALUE),抗页面高度亏空级联,
 * 1280×780 无截断;分析后页面超高走既有 page-scroll 滚动。
 *
 * <p>同伴池为演示学生 + 固定种子合成同伴(模拟数据 · 免费 · 课程演示),
 * 不含真实用户对比;N&lt;10 时不作同伴比较，标注「样本不足,仅供参考」。
 * 老师工作区只读分析(筛选表单不隐藏,服务层写审计)。
 */
public class CompetitivenessPage extends Page {
    private final ComboBox<JobSummary> jobBox = new ComboBox<>();
    private final ComboBox<Major> majorBox = new ComboBox<>();
    private final ComboBox<JobCategory> directionBox = new ComboBox<>();
    private final ComboBox<String> gradeBox = new ComboBox<>();
    private final Button analyzeButton = new Button("开始分析");
    private final VBox resultBox = new VBox(14);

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
        HBox.setHgrow(filterPane, Priority.ALWAYS);

        analyzeButton.getStyleClass().add("btn-primary");
        analyzeButton.setOnAction(event -> analyze());

        Label sampleHint = new Label("筛选为「不限」时使用全部模拟同伴;"
                + "筛选后不足 10 人（含本人）时不作同伴比较，仍可查看本人画像和岗位建议。");
        sampleHint.getStyleClass().add("muted");
        sampleHint.setWrapText(true);

        VBox form = new VBox(10, jobLabel, jobBox, filterRow, analyzeButton, sampleHint);
        Card formCard = new Card("分析设置", form);
        getChildren().addAll(title, banner, formCard, resultBox);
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
            resultBox.getChildren().add(new EmptyState("还没有分析结果",
                    "选择目标岗位与同伴范围,点击「开始分析」。"));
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
        // ---- KPI 卡:分数大数字 + 等级徽标 + 百分位(§13.11) ----
        Label scoreValueLabel = new Label(MatchLevel.formatScore(result.score()));
        scoreValueLabel.getStyleClass().add("kpi-value");
        HBox scoreHead = new HBox(12, scoreValueLabel,
                levelBadge(result.score()), new Label(percentileText(result)));
        scoreHead.getStyleClass().add("toolbar");
        Label jobLabel = new Label("目标岗位:" + result.jobTitle());
        jobLabel.getStyleClass().add("muted");
        Label formulaLabel = new Label("构成:目标岗位覆盖 35% + 技能等级 20% + 项目质量 15%"
                + " + 实习 15% + 证书 10% + 偏好匹配 5%(模拟)");
        formulaLabel.getStyleClass().add("muted");
        formulaLabel.setWrapText(true);
        neutralizeWidth(formulaLabel);
        Card scoreCard = new Card("综合竞争力(0-100,模拟)",
                scoreHead, jobLabel, formulaLabel);

        // ---- 六维卡:左雷达(大)+ 右六维条(颜色按分数分层) ----
        VBox barsBox = new VBox(10);
        for (int i = 0; i < result.dimensionLabels().size(); i++) {
            double percent = Math.round(result.dimensionValues().get(i) * 100);
            barsBox.getChildren().add(DataBar.score(
                    result.dimensionLabels().get(i), percent, fillClass(percent)));
        }
        HBox radarRow = new HBox(24,
                new RadarChart(340, result.dimensionLabels(), result.dimensionValues()),
                barsBox);
        HBox.setHgrow(barsBox, Priority.ALWAYS);
        barsBox.setMaxWidth(Double.MAX_VALUE);
        Card radarCard = new Card("六维画像(雷达 + 条形,模拟)", radarRow);

        // ---- 优势 / 提升空间 / 建议三张并排卡片(§13.11) ----
        Card advantageCard = new Card("优势维度(前 2)",
                linesBox(result.advantages(),
                        result.percentile().insufficient() ? "同伴样本不足，不能判断相对优势。"
                                : "暂无领先模拟同伴中位数的维度,持续积累即可。"));
        Card gapCard = new Card("提升空间",
                linesBox(result.gaps(),
                        result.percentile().insufficient() ? "同伴样本不足，不能判断相对差距。"
                                : "各维度均不落后于模拟同伴中位数。"));
        VBox adviceBox = new VBox(6);
        for (int i = 0; i < result.suggestions().size(); i++) {
            Label line = new Label((i + 1) + ". " + result.suggestions().get(i));
            line.setWrapText(true);
            neutralizeWidth(line);
            adviceBox.getChildren().add(line);
        }
        Card adviceCard = new Card("建议(" + result.suggestions().size() + " 条)",
                adviceBox);
        HBox cardRow = new HBox(14, advantageCard, gapCard, adviceCard);
        for (Card card : List.of(advantageCard, gapCard, adviceCard)) {
            HBox.setHgrow(card, Priority.ALWAYS);
            card.setMaxWidth(Double.MAX_VALUE);
            card.setMinWidth(0);
            card.setPrefWidth(0);
        }

        // ---- 样本量与口径标注沉底(§13.11) ----
        Label sampleLabel = new Label("样本:N = " + result.percentile().sampleSize()
                + "(本人 1 + 演示学生 " + result.demoPeerCount() + " + 合成同伴 "
                + result.syntheticPeerCount() + ",模拟),仅供参考");
        sampleLabel.getStyleClass().add("muted");
        sampleLabel.setWrapText(true);
        neutralizeWidth(sampleLabel);
        Label noteLabel = new Label("六维为本人与模拟同伴同一口径的 0-100 归一值;"
                + "条形颜色:绿 ≥ 60、蓝 40-59、橙 < 40。");
        noteLabel.getStyleClass().add("muted");
        noteLabel.setWrapText(true);
        neutralizeWidth(noteLabel);
        VBox bottomNotes = new VBox(6, sampleLabel, noteLabel);

        resultBox.getChildren().setAll(scoreCard, radarCard, cardRow, bottomNotes);
    }

    /** 文本行卡片内容:换行标签宽度中和;空列表给 muted 占位语。 */
    private static VBox linesBox(List<String> lines, String emptyText) {
        VBox box = new VBox(6);
        if (lines.isEmpty()) {
            Label empty = new Label(emptyText);
            empty.getStyleClass().add("muted");
            empty.setWrapText(true);
            neutralizeWidth(empty);
            box.getChildren().add(empty);
            return box;
        }
        for (String line : lines) {
            Label label = new Label(line);
            label.setWrapText(true);
            neutralizeWidth(label);
            box.getChildren().add(label);
        }
        return box;
    }

    /** 分数等级徽标:高/良好匹配 success,中等 neutral,待提升 warning。 */
    private static Badge levelBadge(double score) {
        MatchLevel level = MatchLevel.fromScore(score);
        return switch (level) {
            case HIGH, GOOD -> Badge.success(level.label());
            case MEDIUM -> Badge.neutral(level.label());
            case LOW -> Badge.warning(level.label());
        };
    }

    private static String percentileText(CompetitivenessResult result) {
        if (result.percentile().insufficient()) {
            return "样本不足，不作同伴比较";
        }
        return "超过 " + result.percentile().value() + "% 的模拟同伴";
    }

    /** 六维条填色分层:≥60 绿(强项)、40-59 蓝(中间)、<40 橙(待提升)。 */
    private static String fillClass(double percent) {
        if (percent >= 60) {
            return "bar-fill-green";
        }
        return percent >= 40 ? "bar-fill-blue" : "bar-fill-orange";
    }

    /** 换行标签宽度中和:min/pref 归零 + max 撑满,避免展开宽度虚高与截断。 */
    private static void neutralizeWidth(Label label) {
        label.setMinWidth(0);
        label.setPrefWidth(0);
        label.setMaxWidth(Double.MAX_VALUE);
    }

    private record Loaded(List<Major> majors, List<JobCategory> categories,
                          List<JobSummary> jobs) {
    }
}