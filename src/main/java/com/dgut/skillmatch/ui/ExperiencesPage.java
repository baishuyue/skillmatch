package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService.ProfileView;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * 实习经历页(E.7):实习列表 + 新增/编辑/删除。
 * 维护:学生本人或管理员代维护(服务层写审计);老师工作区双击只读查看。
 */
public class ExperiencesPage extends Page {
    private final TableView<Experience> table = new TableView<>();
    private final HBox toolbar = new HBox(10);
    private final Button addButton = new Button("添加实习");
    private final Button editButton = new Button("修改");
    private final Button removeButton = new Button("删除");

    public ExperiencesPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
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

        addButton.setOnAction(event -> showDialog(null));
        editButton.setOnAction(event -> {
            Experience selected = table.getSelectionModel().getSelectedItem();
            if (selected != null && editable()) {
                showDialog(selected);
            }
        });
        removeButton.setOnAction(event -> remove());
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    editButton.setDisable(now == null || !editable());
                    removeButton.setDisable(now == null);
                });
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Experience selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showDialog(selected);
                }
            }
        });

        TableColumn<Experience, String> companyCol =
                Tables.column("用人单位名称", 150, Experience::company);
        TableColumn<Experience, String> positionCol =
                Tables.column("岗位名称", 130, Experience::position);
        TableColumn<Experience, String> startCol =
                Tables.column("开始时间", 105, e -> UI.date(e.startDate()));
        TableColumn<Experience, String> endCol =
                Tables.column("结束时间", 105, e -> UI.date(e.endDate()));
        TableColumn<Experience, String> descCol =
                Tables.column("工作内容", 320, e -> UI.orDash(e.description()));
        table.getColumns().addAll(companyCol, positionCol, startCol, endCol, descCol);
        Tables.setup(table, "暂无实习经历,点击「添加实习」记录你的实习");

        Card card = new Card("实习经历", toolbar, table);
        VBox.setVgrow(card, javafx.scene.layout.Priority.ALWAYS);
        getChildren().add(card);
    }

    @Override
    public void refresh() {
        UI.db(() -> ctx.studentService()
                .getProfileView(sessions.session(), nav.workingStudentId()),
                this::fill, e -> UI.error("加载失败", e));
    }

    private void fill(ProfileView view) {
        table.setItems(FXCollections.observableArrayList(view.experiences()));
        boolean edit = editable();
        toolbar.setVisible(edit);
        toolbar.setManaged(edit);
        editButton.setDisable(true);
        removeButton.setDisable(true);
    }

    /** 实习维护:学生本人或管理员代维护;老师工作区只读。 */
    private boolean editable() {
        return sessions.role() != Role.ADVISOR;
    }

    // ------------------------------------------------------------ 对话框

    private void showDialog(Experience existing) {
        boolean edit = existing != null;
        boolean readonly = !editable();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(readonly ? "查看实习" : edit ? "修改实习" : "添加实习");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        if (readonly) {
            pane.getButtonTypes().add(ButtonType.CLOSE);
            ((Button) pane.lookupButton(ButtonType.CLOSE)).setText("关闭");

            GridPane view = new GridPane();
            view.getStyleClass().add("form-grid");
            view.setVgap(12);
            view.setHgap(12);
            view.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
            view.add(caption("用人单位名称"), 0, 0);
            view.add(readonlyLabel(existing.company()), 1, 0);
            view.add(caption("岗位名称"), 0, 1);
            view.add(readonlyLabel(existing.position()), 1, 1);
            view.add(caption("起止时间"), 0, 2);
            view.add(readonlyLabel(UI.date(existing.startDate()) + " ~ "
                    + UI.date(existing.endDate())), 1, 2);
            view.add(caption("工作内容"), 0, 3);
            Label desc = new Label(existing.description() == null ? "—"
                    : existing.description());
            desc.setWrapText(true);
            view.add(desc, 1, 3);
            pane.setContent(view);
            dialog.showAndWait();
            return;
        }

        pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) pane.lookupButton(ButtonType.OK);
        ok.setText("保存");
        ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

        TextField companyField = new TextField();
        companyField.setPromptText("用人单位名称(2-50 字)");
        TextField positionField = new TextField();
        positionField.setPromptText("岗位名称(2-50 字)");
        TextField startField = new TextField();
        startField.setPromptText("如 2026-07-01");
        TextField endField = new TextField();
        endField.setPromptText("如 2026-09-30");
        TextArea descArea = new TextArea();
        descArea.setWrapText(true);
        descArea.setPrefRowCount(4);
        descArea.setPromptText("主要职责与收获;不要填写手机号、邮箱等联系方式");

        if (edit) {
            companyField.setText(existing.company());
            positionField.setText(existing.position());
            startField.setText(existing.startDate() == null ? ""
                    : existing.startDate().toString());
            endField.setText(existing.endDate() == null ? ""
                    : existing.endDate().toString());
            descArea.setText(existing.description() == null ? ""
                    : existing.description());
        }

        ok.addEventFilter(ActionEvent.ACTION, event -> {
            String company = companyField.getText() == null ? ""
                    : companyField.getText().trim();
            String position = positionField.getText() == null ? ""
                    : positionField.getText().trim();
            LocalDate start;
            LocalDate end;
            try {
                start = parseDate(startField.getText());
                end = parseDate(endField.getText());
            } catch (DateTimeParseException e) {
                event.consume();
                UI.warn("日期格式不对", "起止时间请用 yyyy-MM-dd 格式,如 2026-07-01");
                return;
            }
            if (company.length() < 2) {
                event.consume();
                UI.warn("请填写用人单位名称", "用人单位名称至少 2 个字");
                return;
            }
            if (position.length() < 2) {
                event.consume();
                UI.warn("请填写岗位名称", "岗位名称至少 2 个字");
                return;
            }
            if (start != null && end != null && end.isBefore(start)) {
                event.consume();
                UI.warn("时间范围不对", "结束时间不能早于开始时间");
            }
        });

        GridPane form = new GridPane();
        form.getStyleClass().add("form-grid");
        form.setVgap(12);
        form.setHgap(12);
        form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        form.add(caption("用人单位名称"), 0, 0);
        form.add(companyField, 1, 0);
        form.add(caption("岗位名称"), 0, 1);
        form.add(positionField, 1, 1);
        form.add(caption("开始时间"), 0, 2);
        form.add(startField, 1, 2);
        form.add(caption("结束时间"), 0, 3);
        form.add(endField, 1, 3);
        form.add(caption("工作内容"), 0, 4);
        form.add(descArea, 1, 4);
        pane.setContent(form);

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ButtonType.OK) {
            return;
        }
        String company = companyField.getText().trim();
        String position = positionField.getText().trim();
        LocalDate start = parseDate(startField.getText());
        LocalDate end = parseDate(endField.getText());
        String description = trimOrNull(descArea);
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        Long id = edit ? existing.id() : null;
        UI.db(() -> {
            ctx.studentService().saveExperience(session, studentId, id, company,
                    position, start, end, description);
            return true;
        }, ok2 -> refresh(), e -> UI.error("保存失败", e));
    }

    // ------------------------------------------------------------ 删除

    private void remove() {
        Experience selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("删除实习",
                "确定删除「" + selected.company() + " - " + selected.position()
                        + "」吗?删除后不可恢复。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long id = selected.id();
        UI.db(() -> {
            ctx.studentService().deleteExperience(session, studentId, id);
            return true;
        }, ok -> refresh(), e -> UI.error("删除失败", e));
    }

    // ------------------------------------------------------------ 助手

    private static LocalDate parseDate(String text)
            throws DateTimeParseException {
        if (text == null || text.isBlank()) {
            return null;
        }
        return LocalDate.parse(text.trim());
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("form-label");
        return label;
    }

    private static Label readonlyLabel(String text) {
        Label label = new Label(text == null ? "—" : text);
        label.setWrapText(true);
        return label;
    }

    private static String trimOrNull(TextArea area) {
        String text = area.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }
}