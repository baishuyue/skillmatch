package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.SkillMatchApp;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillProficiency;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import com.dgut.skillmatch.ui.component.AdaptiveGrid;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 技能画像页(E.5):技能表格 + 雷达图 + 维护。
 * 学生本人可增删改;管理员代维护(服务层写审计);
 * 老师工作区只读(隐藏工具栏)。
 */
public class SkillsPage extends Page {
    private final TableView<SkillProficiency> table = new TableView<>();
    private final VBox chartBox = new VBox();
    private final HBox toolbar = new HBox(10);
    private final Button addButton = new Button("添加技能");
    private final Button editButton = new Button("修改自评");
    private final Button removeButton = new Button("移除");

    private List<SkillProficiency> current = List.of();
    private List<Skill> activeSkills = List.of();

    record Review(long id, String name, String sourceRole) {}
    private final Review review;
    private final VBox reviewBox = new VBox(6);
    private final Label reviewStatus = EvidencePreview.text("", "muted");
    private boolean savingReview;
    private long reviewedStudentId;

    public SkillsPage(AppContext ctx, SessionManager sessions) {
        this(ctx, sessions, null);
    }

    SkillsPage(AppContext ctx, SessionManager sessions, Review review) {
        super(ctx, sessions);
        this.review = review;
    }

    @Override
    protected void build() {
        addButton.getStyleClass().add("btn-primary");
        editButton.getStyleClass().add("btn-ghost");
        removeButton.getStyleClass().add("btn-danger");
        editButton.setDisable(true);
        removeButton.setDisable(true);
        toolbar.getStyleClass().add("toolbar");
        toolbar.getChildren().addAll(addButton, editButton, removeButton);

        addButton.setOnAction(event -> showEditor(null));
        editButton.setOnAction(event -> {
            if (editable()) {
                showEditor(table.getSelectionModel().getSelectedItem());
            }
        });
        removeButton.setOnAction(event -> remove());
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    boolean has = now != null;
                    editButton.setDisable(!has);
                    removeButton.setDisable(!has);
                });
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2 && editable()) {
                SkillProficiency selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showEditor(selected);
                }
            }
        });

        TableColumn<SkillProficiency, String> nameCol =
                Tables.column("技能名称", 130, SkillProficiency::skillName);
        TableColumn<SkillProficiency, String> categoryCol =
                Tables.column("分类", 90, SkillProficiency::categoryName);
        TableColumn<SkillProficiency, Integer> levelCol =
                Tables.column("能做到什么", 116, SkillProficiency::level);
        levelCol.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(Integer item, boolean empty) {
                super.updateItem(item, empty);
                boolean present = !empty && item != null;
                setText(present ? SkillTaskGuide.action(item) : null);
                setTooltip(present ? new Tooltip("自评量表：" + item + " / 5") : null);
            }
        });
        table.setId("skillSelfList");
        TableColumn<SkillProficiency, String> evidenceCol =
                Tables.column("佐证材料", 162, SkillProficiency::evidence);
        table.getColumns().addAll(nameCol, categoryCol, levelCol, evidenceCol);
        Tables.setup(table, "暂无技能,点击「添加技能」开始构建你的能力画像");

        Label chartHint = new Label("越靠外，代表自评能处理的任务越复杂。各档从讲清用途、跟着做，到独立完成、排查异常和评估取舍。未填不代表不会。");
        chartHint.getStyleClass().add("muted");

        Card tableCard = new Card("技能列表", toolbar, table);
        Card chartCard = new Card("技能雷达图", chartBox, chartHint);
        chartBox.setAlignment(javafx.geometry.Pos.CENTER);
        chartHint.setWrapText(true);
        AdaptiveGrid content = new AdaptiveGrid(516, tableCard, chartCard);
        if (review != null) {
            reviewStatus.visibleProperty().bind(reviewStatus.textProperty().isNotEmpty());
            reviewStatus.managedProperty().bind(reviewStatus.visibleProperty());
            getChildren().add(new Card("来自岗位对比的自评", reviewStatus, reviewBox));
        }
        getChildren().add(content);
    }

    @Override
    public void refresh() {
        Session owner = sessions.session();
        JobComparisonSelection scope = sessions.comparison();
        if (review != null) reviewBox.getChildren().clear();
        UI.db(() -> {
            long id = nav.workingStudentId();
            ProfileView view = ctx.studentService().getProfileView(owner, id);
            return new Loaded(id, view.skills(), ctx.studentService().listActiveSkills());
        }, loaded -> {
            if (nav.isCurrent(this) && sessions.session() == owner && sessions.comparison() == scope) fill(loaded);
        }, e -> {
            if (nav.isCurrent(this) && sessions.session() == owner) UI.error("加载失败", e);
        });
    }

    private void fill(Loaded loaded) {
        this.reviewedStudentId = loaded.studentId();
        this.current = loaded.skills();
        this.activeSkills = loaded.active();
        table.setItems(FXCollections.observableArrayList(current));

        if (review != null && sessions.role() == Role.STUDENT && viewingOwn()) {
            var context = EvidencePreview.text(review.sourceRole() + " · " + review.name(), "card-title");
            reviewBox.getChildren().setAll(context);
            var skill = activeSkills.stream().filter(s -> s.id() == review.id()).findFirst();
            if (current.stream().anyMatch(s -> s.skillId() == review.id())) {
                reviewBox.getChildren().add(EvidencePreview.text("已有这项自评，返回岗位对比可查看最新判断。", "muted"));
            } else if (skill.isEmpty()) {
                reviewBox.getChildren().add(EvidencePreview.text("这项技能当前不可添加，不会改填其他技能。", "muted"));
            } else {
                var start = new Button("填写「" + skill.get().name() + "」自评");
                start.setId("comparison-review-start");
                start.getStyleClass().add("btn-primary");
                start.setOnAction(e -> showEditor(null, skill.get()));
                reviewBox.getChildren().addAll(EvidencePreview.text("只填写你实际能做到的事；暂不填写可直接返回。", "muted"), start);
            }
        }

        boolean edit = editable();
        toolbar.setVisible(edit);
        toolbar.setManaged(edit);
        editButton.setDisable(true);
        removeButton.setDisable(true);

        List<String> labels = current.stream()
                .map(SkillProficiency::skillName).toList();
        List<Double> values = current.stream()
                .map(skill -> (double) skill.level()).toList();
        chartBox.getChildren().setAll(new RadarChart(300, labels, values));
    }

    /** 技能维护:学生本人或管理员代维护;老师工作区只读。 */
    private boolean editable() {
        return sessions.role() != Role.ADVISOR;
    }

    // ------------------------------------------------------------ 添加 / 修改

    private void showEditor(SkillProficiency existing) {
        showEditor(existing, null);
    }

    private void showEditor(SkillProficiency existing, Skill fixedSkill) {
        Session owner = sessions.session();
        var ownerScope = sessions.comparison();
        if (savingReview || (fixedSkill != null && (!nav.isCurrent(this) || ownerScope == null))) return;
        boolean edit = existing != null;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(edit ? "修改技能自评" : "添加技能");
        dialog.setHeaderText(null);
        dialog.initOwner(table.getScene().getWindow());
        dialog.setResizable(true);
        dialog.setOnShowing(event -> SkillMatchApp.applyTheme(dialog.getDialogPane().getScene()));
        DialogPane pane = dialog.getDialogPane();
        pane.getStylesheets().add(SkillsPage.class.getResource("/css/skyrail.css").toExternalForm());
        pane.getStyleClass().addAll("dialog", "main");
        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText(edit ? "保存" : "添加");
        ok.getStyleClass().add("btn-primary");
        ok.setId("skillSelfSave");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        ComboBox<Skill> skillBox = new ComboBox<>();
        skillBox.setMaxWidth(Double.MAX_VALUE);
        skillBox.setId("skillSelfChoice");
        skillBox.setPromptText("选择一项技能");
        skillBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Skill skill) {
                return skill == null ? "" : skill.name();
            }

            @Override
            public Skill fromString(String string) {
                return null;
            }
        });
        List<Skill> choices = new ArrayList<>(activeSkills);
        Skill currentSkill = null;
        if (fixedSkill != null) {
            choices = List.of(fixedSkill);
            currentSkill = fixedSkill;
        } else if (edit) {
            currentSkill = choices.stream()
                    .filter(s -> s.id() == existing.skillId())
                    .findFirst().orElseGet(() ->
                            new Skill(existing.skillId(), existing.skillName(),
                                    null, null, null));
            if (choices.stream().noneMatch(s -> s.id() == existing.skillId())) {
                choices.add(currentSkill);
            }
        } else {
            Set<Long> possessed = new HashSet<>();
            current.forEach(skill -> possessed.add(skill.skillId()));
            choices.removeIf(skill -> possessed.contains(skill.id()));
        }
        skillBox.setItems(FXCollections.observableArrayList(choices));
        skillBox.getSelectionModel().select(currentSkill);
        var levelBox = new SkillActionPicker("skillSelfAction", "自评", edit ? existing.level() : null);
        ok.disableProperty().bind(skillBox.valueProperty().isNull().or(levelBox.selection().isNull()));
        Label example = EvidencePreview.text("", "ai-summary");
        example.setId("skillSelfExample");
        Runnable updateExample = () -> example.setText(SkillReflection.example(
                skillBox.getValue() == null ? null : skillBox.getValue().name(),
                levelBox.value()));
        skillBox.valueProperty().addListener((obs, old, value) -> updateExample.run());
        levelBox.selection().addListener((obs, old, value) -> updateExample.run());
        updateExample.run();

        TextArea evidenceArea = new TextArea();
        evidenceArea.setWrapText(true);
        evidenceArea.setPrefRowCount(2);
        evidenceArea.setId("skillSelfProof");
        evidenceArea.setPrefColumnCount(24);
        evidenceArea.setPromptText(
                "写下你亲自完成的步骤和可复查的结果");
        if (edit && existing.evidence() != null) {
            evidenceArea.setText(existing.evidence());
        }

        Label privacyHint = new Label("最多 200 字，不填写手机号、邮箱等联系方式。");
        privacyHint.setWrapText(true);
        privacyHint.getStyleClass().add("muted");

        Label skillLabel = new Label("技能");
        skillLabel.getStyleClass().add("form-label");
        Label levelLabel = new Label("现在能做到哪一步？");
        levelLabel.getStyleClass().add("form-label");
        Label evidenceLabel = new Label("留下自己的证据（选填）");
        evidenceLabel.getStyleClass().add("form-label");
        VBox evidenceBox = new VBox(6, evidenceLabel, evidenceArea, privacyHint);

        VBox form = new VBox(7);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        if (fixedSkill != null) {
            form.getChildren().add(EvidencePreview.text(review.sourceRole() + " · " + fixedSkill.name(), "card-title"));
        } else if (edit) {
            form.getChildren().add(EvidencePreview.text(existing.skillName(), "card-title"));
        } else {
            form.getChildren().addAll(skillLabel, skillBox);
        }
        form.getChildren().addAll(levelLabel, levelBox, example, evidenceBox);
        form.setMinWidth(0);
        form.getStyleClass().add("card");

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            if (!edit && skillBox.getValue() == null) {
                event.consume();
                UI.warn("请选择技能", "请先选择要添加的技能");
            } else if (levelBox.value() == null) {
                event.consume();
                UI.warn("请完成自评", "选择能做到的任务，或取消后再来填写");
            } else if (fixedSkill != null && !savingReview && reviewOwnerActive(owner, ownerScope)) {
                // Install the barrier before JavaFX dismisses the dialog and processes queued navigation.
                saveReview(owner, ownerScope, fixedSkill.id(), levelBox.value(), evidenceArea.getText());
            }
        });
        var scroll = new ScrollPane(form);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefViewportWidth(Math.min(595, table.getScene().getWidth() - 72));
        scroll.setPrefViewportHeight(Math.min(edit ? 332 : 392, table.getScene().getHeight() - 130));
        pane.setContent(scroll);

        Runnable unsubscribe = sessions.whileContextActive(dialog::close);
        Optional<ButtonType> result;
        try {
            result = dialog.showAndWait();
        } finally {
            unsubscribe.run();
        }
        if (fixedSkill != null) return; // Directed save is handled exactly once by the OK filter above.
        if (!nav.isCurrent(this) || sessions.session() != owner || sessions.comparison() != ownerScope
                || result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        long skillId = edit ? existing.skillId() : skillBox.getValue().id();
        int level = levelBox.value();
        String raw = evidenceArea.getText();
        String evidence = raw == null || raw.isBlank() ? null : raw.trim();
        long studentId = nav.workingStudentId();
        UI.db(() -> {
            ctx.studentService().upsertSkill(owner, studentId, skillId, level, evidence);
            return true;
        }, ok2 -> {
            if (nav.isCurrent(this) && sessions.session() == owner) refresh();
        }, e -> {
            if (nav.isCurrent(this) && sessions.session() == owner) UI.error("保存失败", e);
        });
    }

    private boolean reviewOwnerActive(Session owner, JobComparisonSelection scope) {
        return scope != null && nav.isCurrent(this) && sessions.session() == owner && sessions.comparison() == scope;
    }

    private void setReviewSaving(boolean saving) {
        savingReview = saving;
        reviewBox.setDisable(saving);
        toolbar.setDisable(saving);
        table.setDisable(saving);
        nav.holdRouteChanges(this, saving);
    }

    private void saveReview(Session owner, JobComparisonSelection scope, long skillId, int level, String raw) {
        // The page was loaded with this student ID. Never look up the current account from the worker.
        long studentId = reviewedStudentId;
        String evidence = raw == null || raw.isBlank() ? null : raw.trim();
        reviewStatus.setText("正在保存自评，请稍候。保存后可返回岗位对比。");
        setReviewSaving(true);
        UI.db(() -> {
            ctx.studentService().upsertSkill(owner, studentId, skillId, level, evidence);
            return true;
        }, ignored -> {
            if (!reviewOwnerActive(owner, scope)) return;
            reviewStatus.setText("自评已保存，返回岗位对比即可查看。");
            setReviewSaving(false);
            refresh(); // Clears the old “填写” action before the next UI event.
        }, failure -> {
            if (!reviewOwnerActive(owner, scope)) return;
            reviewStatus.setText("保存失败：" + UI.text(failure) + "。可重新填写，或返回岗位对比。");
            setReviewSaving(false);
        });
    }

    // ------------------------------------------------------------ 移除

    private void remove() {
        SkillProficiency selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("移除技能",
                "确定移除「" + selected.skillName() + "」吗?移除后如需恢复请重新添加。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long skillId = selected.skillId();
        UI.db(() -> {
            ctx.studentService().removeSkill(session, studentId, skillId);
            return true;
        }, ok -> refresh(), e -> UI.error("移除失败", e));
    }

    private record Loaded(long studentId, List<SkillProficiency> skills, List<Skill> active) {
    }
}
