package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.llm.AiTask;
import com.dgut.skillmatch.llm.LlmAdvice;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 求职助手页(E.15):四类场景(匹配解释/简历建议/模拟面试/求职问答)
 * + 目标岗位(最近一次推荐 Top-N)+ 补充问题 → 生成建议并展示。
 * 建议内容由 F.4 schema 结构化;远端未配置/超时/输出不合法时自动降级
 * 本地模板并标记「本地建议」(LLM-001 等);每日上限报清晰错误(E.19/AC-19)。
 * 生成权限在服务层(STUDENT/ADVISOR GENERATE 级);页面只做输入预检。
 */
public class AiAssistantPage extends Page {
    private Long runId;
    private Long jobId;
    private AiTask initialTask;
    private Long activeRunId;

    private final Label banner = new Label();
    private final ComboBox<AiTask> taskBox = new ComboBox<>();
    private final Label taskHint = new Label("请选择 AI 场景。");
    private final ComboBox<JobOption> jobBox = new ComboBox<>();
    private final Label jobHint = new Label(
            "目标岗位来自最近一次推荐结果;从匹配详情页进入时自动带上该岗位。");
    private final Label runSourceLabel = new Label();
    private final TextArea questionArea = new TextArea();
    private final Label privacyHint = new Label(
            "不要在问题里填写姓名、学号、手机号、邮箱等个人信息;问题 500 字以内。");
    private final Button generateButton = new Button("生成建议");

    private final Label fallbackBadge = new Label("本地建议");
    private final Label fallbackHint = new Label();
    private final Label summaryLabel = new Label();
    private final VBox strengthsBlock = new VBox(6);
    private final VBox gapsBlock = new VBox(6);
    private final VBox planBlock = new VBox(6);
    private final VBox interviewBlock = new VBox(6);
    private final VBox resumeBlock = new VBox(6);
    private final FlowPane strengthsTags = new FlowPane(8, 8);
    private final FlowPane gapsTags = new FlowPane(8, 8);
    private final VBox planList = new VBox(4);
    private final VBox interviewList = new VBox(4);
    private final VBox resumeList = new VBox(4);
    private final Label adviceDisclaimer = new Label();
    private final Label fixedDisclaimer = new Label(
            "AI 建议由模型生成,仅供参考,不构成录用承诺。");
    private final VBox adviceBox = new VBox(10);
    private final Label emptyAdviceLabel = new Label(
            "选择 AI 场景与目标岗位后,点击「生成建议」。");

    public AiAssistantPage(AppContext ctx, SessionManager sessions,
                           Long runId, Long jobId, AiTask task) {
        super(ctx, sessions);
        this.runId = runId;
        this.jobId = jobId;
        this.initialTask = task;
    }

    @Override
    protected void build() {
        banner.getStyleClass().add("banner-warn");
        banner.setWrapText(true);
        getChildren().add(banner);

        taskBox.setMaxWidth(260);
        taskBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(AiTask task) {
                return task == null ? "请选择 AI 场景" : task.label();
            }

            @Override
            public AiTask fromString(String string) {
                return null;
            }
        });
        taskBox.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> updateTaskHint(now));
        taskHint.getStyleClass().add("muted");
        taskHint.setWrapText(true);

        jobBox.setMaxWidth(360);
        jobBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(JobOption option) {
                return option == null ? "请选择目标岗位" : option.label();
            }

            @Override
            public JobOption fromString(String string) {
                return null;
            }
        });
        jobHint.getStyleClass().add("muted");
        jobHint.setWrapText(true);
        runSourceLabel.getStyleClass().add("muted");
        runSourceLabel.setWrapText(true);

        questionArea.setWrapText(true);
        questionArea.setPrefRowCount(3);
        questionArea.setPromptText("如:简历里项目经历怎么写更吸引人?(可选,按场景填写)");
        privacyHint.getStyleClass().add("muted");
        privacyHint.setWrapText(true);

        generateButton.getStyleClass().add("btn-primary");
        generateButton.setOnAction(event -> generate());

        HBox taskRow = new HBox(10, taskBox, generateButton);
        taskRow.getStyleClass().add("toolbar");
        VBox formBox = new VBox(10, taskRow, taskHint, caption("目标岗位"), jobBox,
                jobHint, runSourceLabel, caption("补充问题"), questionArea,
                privacyHint);
        getChildren().add(new Card("AI 场景", formBox));

        fallbackBadge.getStyleClass().add("fallback-badge");
        fallbackBadge.setVisible(false);
        fallbackBadge.setManaged(false);
        fallbackHint.getStyleClass().add("muted");
        fallbackHint.setWrapText(true);
        fallbackHint.setVisible(false);
        fallbackHint.setManaged(false);
        summaryLabel.getStyleClass().add("ai-summary");
        summaryLabel.setWrapText(true);
        strengthsBlock.getChildren().addAll(caption("优势"), strengthsTags);
        gapsBlock.getChildren().addAll(caption("差距"), gapsTags);
        planBlock.getChildren().addAll(caption("学习计划"), planList);
        interviewBlock.getChildren().addAll(caption("模拟面试题"), interviewList);
        resumeBlock.getChildren().addAll(caption("简历优化建议"), resumeList);
        adviceDisclaimer.getStyleClass().add("muted");
        adviceDisclaimer.setWrapText(true);
        fixedDisclaimer.getStyleClass().add("disclaimer");
        fixedDisclaimer.setWrapText(true);
        adviceBox.getChildren().addAll(fallbackBadge, fallbackHint, summaryLabel,
                strengthsBlock, gapsBlock, planBlock, interviewBlock,
                resumeBlock, adviceDisclaimer, fixedDisclaimer);
        emptyAdviceLabel.getStyleClass().add("muted");
        adviceBox.setVisible(false);
        adviceBox.setManaged(false);
        getChildren().add(new Card("AI 建议", adviceBox, emptyAdviceLabel));
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            Session session = sessions.session();
            long id = nav.workingStudentId();
            GenerationResult latest =
                    ctx.recommendationService().latestRun(session, id);
            List<JobOption> options = new ArrayList<>();
            if (latest != null && latest.results() != null) {
                for (MatchDetail detail : latest.results()) {
                    options.add(new JobOption(detail.jobId(),
                            detail.jobTitle() + " · " + detail.companyName()));
                }
            }
            Long baseRun = runId != null ? runId
                    : (latest == null ? null : latest.runId());
            if (jobId != null && baseRun != null && options.stream().noneMatch(
                    option -> option.jobId() == jobId.longValue())) {
                MatchDetail preset = ctx.recommendationService()
                        .getMatchDetail(session, baseRun, jobId);
                if (preset != null) {
                    options.add(0, new JobOption(preset.jobId(),
                            preset.jobTitle() + " · " + preset.companyName()));
                }
            }
            return new Loaded(baseRun, options);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        String bannerText = sessions.modeBanner();
        banner.setText(bannerText == null ? "本人使用" : bannerText + " · 以下建议针对该学生生成");
        banner.getStyleClass().remove("muted");
        banner.getStyleClass().add("banner-warn");

        this.activeRunId = loaded.runId();
        jobBox.setItems(FXCollections.observableArrayList(loaded.options()));
        JobOption preset = jobId == null ? null : loaded.options().stream()
                .filter(option -> option.jobId() == jobId.longValue())
                .findFirst().orElse(null);
        if (preset != null) {
            jobBox.getSelectionModel().select(preset);
        } else if (!loaded.options().isEmpty()) {
            jobBox.getSelectionModel().selectFirst();
        }
        taskBox.setItems(FXCollections.observableArrayList(AiTask.values()));
        if (initialTask != null) {
            taskBox.getSelectionModel().select(initialTask);
        }
        updateTaskHint(taskBox.getValue());
        runSourceLabel.setText(activeRunId != null
                ? "「匹配解释」将基于运行 #" + activeRunId
                        + " 落库的匹配快照生成。"
                : "暂无推荐结果:先在「智能推荐」生成结果,才能使用「匹配解释」。");
    }

    // ------------------------------------------------------------ 生成

    private void generate() {
        AiTask task = taskBox.getValue();
        if (task == null) {
            UI.warn("请选择 AI 场景", "请先选择一个 AI 场景。");
            return;
        }
        JobOption option = jobBox.getValue();
        if (task != AiTask.JOB_QA && option == null) {
            UI.warn("请选择目标岗位", "该场景需要一个目标岗位,请在上方选择。");
            return;
        }
        String question = questionArea.getText() == null
                ? "" : questionArea.getText().trim();
        if (task == AiTask.JOB_QA && question.isEmpty()) {
            UI.warn("请输入问题", "「求职问答」需要输入你的问题。");
            return;
        }
        if (question.length() > 500) {
            UI.warn("问题太长", "问题请控制在 500 字以内。");
            return;
        }
        if (task == AiTask.MATCH_EXPLAIN && activeRunId == null) {
            UI.warn("暂无推荐结果", "匹配解释需要先在「智能推荐」生成一次结果。");
            return;
        }
        Long job = option == null ? null : option.jobId();
        Long run = task == AiTask.MATCH_EXPLAIN ? activeRunId : null;
        String trimmed = question.isEmpty() ? null : question;
        generateButton.setDisable(true);
        UI.db(() -> ctx.llmService().generate(sessions.session(),
                nav.workingStudentId(), task, run, job, trimmed),
                this::fillAdvice, e -> {
                    generateButton.setDisable(false);
                    UI.error("生成失败", e);
                });
    }

    private void fillAdvice(LlmAdvice advice) {
        generateButton.setDisable(false);
        adviceBox.setVisible(true);
        adviceBox.setManaged(true);
        emptyAdviceLabel.setVisible(false);
        emptyAdviceLabel.setManaged(false);

        boolean fallback = advice.fallback();
        fallbackBadge.setVisible(fallback);
        fallbackBadge.setManaged(fallback);
        fallbackHint.setVisible(fallback);
        fallbackHint.setManaged(fallback);
        if (fallback) {
            fallbackHint.setText("远端模型未就绪或输出不合法,已切换本地模板建议"
                    + "(降级原因 " + advice.fallbackCode() + ")。");
        }

        summaryLabel.setText(advice.summary() == null ? "" : advice.summary());
        fillTags(strengthsTags, advice.strengths());
        fillTags(gapsTags, advice.gaps());
        fillNumbered(planList, advice.learningPlan());
        fillNumbered(interviewList, advice.interviewQuestions());
        fillNumbered(resumeList, advice.resumeTips());
        toggleBlock(strengthsBlock, advice.strengths());
        toggleBlock(gapsBlock, advice.gaps());
        toggleBlock(planBlock, advice.learningPlan());
        toggleBlock(interviewBlock, advice.interviewQuestions());
        toggleBlock(resumeBlock, advice.resumeTips());
        adviceDisclaimer.setText(advice.disclaimer() == null
                ? "" : advice.disclaimer());
    }

    // ------------------------------------------------------------ 展示助手

    private void updateTaskHint(AiTask task) {
        if (task == null) {
            taskHint.setText("请选择 AI 场景。");
            return;
        }
        switch (task) {
            case MATCH_EXPLAIN -> taskHint.setText(
                    "解释你与目标岗位的匹配结果(总分、五维拆解、优势、缺口),"
                            + "并给出学习建议。");
            case RESUME_ADVICE -> taskHint.setText(
                    "针对目标岗位给出简历优化建议。");
            case MOCK_INTERVIEW -> taskHint.setText(
                    "基于画像与目标岗位生成模拟面试题与准备建议。");
            case JOB_QA -> taskHint.setText(
                    "自由提问求职相关问题(可选附加关注岗位)。");
        }
    }

    private static void fillTags(FlowPane box, List<String> items) {
        box.getChildren().clear();
        if (items == null) {
            return;
        }
        for (String item : items) {
            Label tag = new Label(item);
            tag.getStyleClass().add("tag");
            box.getChildren().add(tag);
        }
    }

    private static void fillNumbered(VBox box, List<String> items) {
        box.getChildren().clear();
        if (items == null) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            Label row = new Label((i + 1) + ". " + items.get(i));
            row.setWrapText(true);
            box.getChildren().add(row);
        }
    }

    private static void toggleBlock(VBox block, List<String> items) {
        boolean visible = items != null && !items.isEmpty();
        block.setVisible(visible);
        block.setManaged(visible);
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    // ------------------------------------------------------------ 数据

    private record JobOption(long jobId, String label) {
    }

    private record Loaded(Long runId, List<JobOption> options) {
    }
}