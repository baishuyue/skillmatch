package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.ResumeExportService.ResumeData;
import com.dgut.skillmatch.service.Session;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 简历导出页(F-03):画像 + 目标岗位 → 预览 Markdown/HTML → 保存文件。
 *
 * <p>目标岗位可选(最近一次推荐 Top-N 的岗位;不指定则按求职偏好渲染);
 * 保存走 FileSaver 两步走(FX 线程选文件,后台取数+写审计),
 * 写审计 RESUME_EXPORT;文件写入失败弹「导出失败」不中断程序。
 * 模板默认不含手机号、邮箱、学号(画像数据模型里本就没有手机/邮箱)。
 */
public class ResumeExportPage extends Page {
    private final ComboBox<TargetOption> targetBox = new ComboBox<>();
    private final ComboBox<String> formatBox = new ComboBox<>();
    private final TextArea previewArea = new TextArea();
    private final Button saveButton = new Button("保存到文件");

    /** 预览用素材(取数在后台线程;渲染为纯计算)。 */
    private ResumeData current;
    private Long currentTargetId;

    /** 目标岗位选项(jobId 为空 = 不指定,按求职偏好渲染)。 */
    private record TargetOption(Long jobId, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** 保存结果(文件名对应的最终素材与正文)。 */
    private record Saved(ResumeData data, String content) {
    }

    public ResumeExportPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
    }

    @Override
    protected void build() {
        formatBox.getItems().addAll("Markdown(.md)", "HTML(.html)");
        formatBox.getSelectionModel().selectFirst();
        formatBox.valueProperty().addListener((obs, old, now) -> renderPreview());

        targetBox.setPrefWidth(300);
        targetBox.setOnAction(event -> reloadPreview());

        saveButton.getStyleClass().add("btn-primary");
        saveButton.setOnAction(event -> save());

        Label targetLabel = new Label("目标岗位:");
        Label formatLabel = new Label("格式:");
        Label privacyHint = new Label(
                "导出文件含个人信息(姓名、在校情况等),请妥善保管;"
                        + "模板默认不写手机号、邮箱和学号。");
        privacyHint.getStyleClass().add("muted");
        privacyHint.setWrapText(true);

        HBox toolbar = new HBox(10);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(targetLabel, targetBox, formatLabel, formatBox,
                saveButton);

        previewArea.setEditable(false);
        previewArea.setWrapText(true);
        previewArea.setPrefHeight(420);

        Card card = new Card("简历导出", toolbar, privacyHint, previewArea);
        VBox.setVgrow(card, Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        UI.db(() -> {
            ResumeData data = ctx.resumeExportService().load(sessions.session(), null);
            List<TargetOption> options = targetOptions();
            return new Loaded(data, options);
        }, this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(Loaded loaded) {
        List<TargetOption> items = new ArrayList<>();
        items.add(new TargetOption(null, "不指定(按求职偏好)"));
        items.addAll(loaded.options());
        targetBox.setItems(FXCollections.observableArrayList(items));
        targetBox.getSelectionModel().selectFirst();
        current = loaded.data();
        currentTargetId = null;
        renderPreview();
    }

    /** 目标岗位候选:最近一次推荐的 Top-N(无推荐则只有「不指定」)。 */
    private List<TargetOption> targetOptions() {
        GenerationResult latest = ctx.recommendationService()
                .latestRun(sessions.session(), nav.workingStudentId());
        List<MatchDetail> results = latest == null ? List.of() : latest.results();
        List<TargetOption> options = new ArrayList<>();
        for (MatchDetail detail : results) {
            options.add(new TargetOption(detail.jobId(),
                    detail.jobTitle() + " · " + detail.companyName()));
        }
        return options;
    }

    /** 切换目标岗位 → 后台重取素材(选择未变则跳过)。 */
    private void reloadPreview() {
        TargetOption option = targetBox.getValue();
        Long jobId = option == null ? null : option.jobId();
        if (Objects.equals(jobId, currentTargetId)) {
            return;
        }
        Session session = sessions.session();
        UI.db(() -> ctx.resumeExportService().load(session, jobId), data -> {
            current = data;
            currentTargetId = jobId;
            renderPreview();
        }, e -> UI.error("加载失败", e));
    }

    private void renderPreview() {
        if (current == null) {
            return;
        }
        boolean html = "HTML(.html)".equals(formatBox.getValue());
        previewArea.setText(html
                ? ctx.resumeExportService().toHtml(current)
                : ctx.resumeExportService().toMarkdown(current));
    }

    /** 保存文件:FX 线程选目标 → 后台重取数据(校验目标岗位仍有效)+ 渲染 + 写审计。 */
    private void save() {
        if (current == null) {
            return;
        }
        TargetOption option = targetBox.getValue();
        Long jobId = option == null ? null : option.jobId();
        boolean html = "HTML(.html)".equals(formatBox.getValue());
        String defaultName = "我的简历" + (html ? ".html" : ".md");
        File file = FileSaver.pickSaveFile(this, defaultName,
                html ? "HTML 文件" : "Markdown 文件");
        if (file == null) {
            return;
        }
        Session session = sessions.session();
        UI.db(() -> {
            ResumeData data = ctx.resumeExportService().load(session, jobId);
            String content = html
                    ? ctx.resumeExportService().toHtml(data)
                    : ctx.resumeExportService().toMarkdown(data);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("format", html ? "HTML" : "MARKDOWN");
            detail.put("targetJobId", jobId);
            detail.put("hasTargetJob", jobId != null);
            // 取数已按会话本人;导出统一经 ExportAuditService 留痕。
            ctx.exportAuditService().logExport(session, "RESUME_EXPORT",
                    "resume", jobId, detail);
            return new Saved(data, content);
        }, saved -> {
            try {
                FileSaver.writeText(file, saved.content());
            } catch (IOException e) {
                UI.error("导出失败", e);
                return;
            }
            current = saved.data();
            currentTargetId = jobId;
            renderPreview();
            UI.info("导出成功", "已导出简历到:" + file.getName()
                    + ";导出文件含个人信息,请妥善保管。");
        }, e -> UI.error("导出失败", e));
    }

    private record Loaded(ResumeData data, List<TargetOption> options) {
    }
}