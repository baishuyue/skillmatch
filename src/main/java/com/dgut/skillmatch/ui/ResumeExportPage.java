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
    private final Button retry = new Button("重新加载");
    private final Label exportStatus = new Label();
    private Session owner;
    private long generation, visit;
    private boolean filling, saving;
    private Runnable unsubscribe;

    /** 目标岗位选项(jobId 为空 = 不指定,按求职偏好渲染)。 */
    private record TargetOption(Long jobId, String label) {
        @Override
        public String toString() {
            return label;
        }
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
        targetBox.valueProperty().addListener((obs, old, now) -> {
            if (!filling && !targetBox.isDisabled()) {
                if (now != null) reloadPreview();
                else {
                    beginLoad();
                    previewArea.setPromptText("请选择目标岗位，或选择不指定。");
                }
            }
        });
        retry.setId("resume-retry");
        retry.setOnAction(e -> {
            if (targetBox.isDisabled()) refresh(); else reloadPreview();
        });
        retry.managedProperty().bind(retry.visibleProperty());
        retry.setVisible(false);
        saveButton.setDisable(true);
        exportStatus.setWrapText(true);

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
                saveButton, retry);

        previewArea.setEditable(false);
        previewArea.setWrapText(true);
        previewArea.setPrefHeight(420);

        Card card = new Card("简历导出", toolbar, privacyHint, exportStatus, previewArea);
        VBox.setVgrow(card, Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        if (unsubscribe == null) unsubscribe = sessions.whileContextActive(this::onLeave);
        Session session = sessions.session();
        owner = session;
        long request = beginLoad();
        targetBox.setDisable(true);
        targetBox.getItems().clear();
        UI.db(() -> {
            ResumeData data = ctx.resumeExportService().load(session, null);
            return new Loaded(data, targetOptions(session, data.student().id()));
        }, loaded -> {
            if (!matches(session, request)) return;
            filling = true;
            try {
                List<TargetOption> items = new ArrayList<>();
                items.add(new TargetOption(null, "不指定(按求职偏好)"));
                items.addAll(loaded.options());
                targetBox.setItems(FXCollections.observableArrayList(items));
                targetBox.getSelectionModel().selectFirst();
            } finally {
                filling = false;
            }
            targetBox.setDisable(false);
            showData(loaded.data());
        }, error -> failed(session, request));
    }

    /** Use the student authorized by the same load, never the later active workspace. */
    private List<TargetOption> targetOptions(Session session, long studentId) {
        GenerationResult latest = ctx.recommendationService().latestRun(session, studentId);
        List<MatchDetail> results = latest == null ? List.of() : latest.results();
        List<TargetOption> options = new ArrayList<>();
        for (MatchDetail detail : results) {
            options.add(new TargetOption(detail.jobId(),
                    detail.jobTitle() + " · " + detail.companyName()));
        }
        return options;
    }

    private boolean ownsView(Session session) {
        return session != null && session == owner && session == sessions.session() && nav.isCurrent(this);
    }

    private boolean matches(Session session, long request) {
        return ownsView(session) && request == generation;
    }

    private long beginLoad() {
        current = null;
        previewArea.clear();
        previewArea.setPromptText("正在加载简历…");
        saveButton.setDisable(true);
        retry.setVisible(false);
        return ++generation;
    }

    private void failed(Session session, long request) {
        if (!matches(session, request)) return;
        previewArea.setPromptText("简历未能加载，请重新加载或更换岗位。");
        retry.setVisible(true);
    }

    private void showData(ResumeData data) {
        current = data;
        renderPreview();
        saveButton.setDisable(saving);
    }

    private void reloadPreview() {
        TargetOption option = targetBox.getValue();
        Session session = owner;
        if (option == null || !ownsView(session)) return;
        long request = beginLoad();
        UI.db(() -> ctx.resumeExportService().load(session, option.jobId()), data -> {
            if (matches(session, request)) showData(data);
        }, error -> failed(session, request));
    }

    @Override
    void onLeave() {
        if (unsubscribe != null) {
            unsubscribe.run();
            unsubscribe = null;
        }
        owner = null;
        ++visit;
        saving = false;
        ++generation;
        current = null;
        previewArea.clear();
        previewArea.setPromptText("");
        targetBox.getItems().clear();
        targetBox.setDisable(true);
        saveButton.setDisable(true);
        retry.setVisible(false);
        exportStatus.setText("");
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
        Session session = owner;
        long request = generation;
        if (saving || current == null || !ownsView(session)) return;
        TargetOption option = targetBox.getValue();
        if (option == null) return;
        Long jobId = option.jobId();
        boolean html = "HTML(.html)".equals(formatBox.getValue());
        String defaultName = "我的简历" + (html ? ".html" : ".md");
        File file = FileSaver.pickSaveFile(this, defaultName,
                html ? "HTML 文件" : "Markdown 文件");
        if (file == null || !matches(session, request) || saving) return;
        long exportVisit = visit;
        saving = true;
        saveButton.setDisable(true);
        exportStatus.setText("");
        String selected = option.label();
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
            return content;
        }, content -> {
            if (visit != exportVisit || !ownsView(session)) return;
            saving = false;
            saveButton.setDisable(current == null);
            try {
                FileSaver.writeText(file, content);
                exportStatus.setText("已保存「" + selected + "」简历：" + file.getName()
                        + "。文件含个人信息，请妥善保管。");
            } catch (IOException e) {
                UI.error("导出失败：" + selected, e);
            }
            // Export is a separate action. It must never replace the currently selected preview.
        }, e -> {
            if (visit != exportVisit || !ownsView(session)) return;
            saving = false;
            saveButton.setDisable(current == null);
            UI.error("导出失败：" + selected, e);
        });
    }

    private record Loaded(ResumeData data, List<TargetOption> options) {
    }
}