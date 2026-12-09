package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.Project;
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
import javafx.util.StringConverter;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;

/**
 * 项目经历页(E.6):项目列表 + 新增/编辑/删除。
 * 维护:学生本人或管理员代维护(服务层写审计);老师工作区双击只读查看。
 */
public class ProjectsPage extends Page {
    private final TableView<Project> table = new TableView<>();
    private final HBox toolbar = new HBox(10);
    private final Button addButton = new Button("添加项目");
    private final Button editButton = new Button("修改");
    private final Button removeButton = new Button("删除");

    public ProjectsPage(AppContext ctx, SessionManager sessions) {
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
            Project selected = table.getSelectionModel().getSelectedItem();
            if (selected != null && editable()) {
                showDialog(selected);
            }
        });
        removeButton.setOnAction(event -> remove());
        table.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, now) -> {
                    boolean has = now != null && editable();
                    editButton.setDisable(!has);
                    removeButton.setDisable(now == null);
                });
        table.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                Project selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    showDialog(selected);
                }
            }
        });

        TableColumn<Project, String> nameCol =
                Tables.column("项目名称", 150, Project::name);
        TableColumn<Project, String> roleCol =
                Tables.column("担任角色", 100, Project::role);
        TableColumn<Project, String> techCol =
                Tables.column("技术栈", 170, Project::techStack);
        TableColumn<Project, String> startCol =
                Tables.column("开始时间", 105, p -> UI.date(p.startDate()));
        TableColumn<Project, String> endCol =
                Tables.column("结束时间", 105, p -> UI.date(p.endDate()));
        TableColumn<Project, String> urlCol =
                Tables.column("链接", 130, p -> UI.orDash(p.url()));
        table.getColumns().addAll(nameCol, roleCol, techCol, startCol, endCol, urlCol);
        Tables.setup(table, "暂无项目经历,点击「添加项目」记录你的第一个项目");

        Card card = new Card("项目经历", toolbar, table);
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
        table.setItems(FXCollections.observableArrayList(view.projects()));
        boolean edit = editable();
        toolbar.setVisible(edit);
        toolbar.setManaged(edit);
        editButton.setDisable(true);
        removeButton.setDisable(true);
    }

    /** 项目维护:学生本人或管理员代维护;老师工作区只读。 */
    private boolean editable() {
        return sessions.role() != Role.ADVISOR;
    }

    // ------------------------------------------------------------ 对话框

    private void showDialog(Project existing) {
        boolean edit = existing != null;
        boolean readonly = !editable();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(readonly ? "查看项目" : edit ? "修改项目" : "添加项目");
        dialog.setHeaderText(null);
        DialogPane pane = dialog.getDialogPane();
        pane.getStyleClass().add("dialog");
        if (readonly) {
            pane.getButtonTypes().add(ButtonType.CLOSE);
            ((Button) pane.lookupButton(ButtonType.CLOSE)).setText("关闭");
        } else {
            pane.getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            Button ok = (Button) pane.lookupButton(ButtonType.OK);
            ok.setText("保存");
            ((Button) pane.lookupButton(ButtonType.CANCEL)).setText("取消");

            TextField nameField = new TextField();
            nameField.setPromptText("项目名称(2-50 字)");
            TextField roleField = new TextField();
            roleField.setPromptText("如:前端负责人(30 字内)");
            TextField techField = new TextField();
            techField.setPromptText("如:JavaFX / MySQL(200 字内)");
            TextField startField = new TextField();
            startField.setPromptText("如 2026-07-01");
            TextField endField = new TextField();
            endField.setPromptText("如 2026-09-30");
            TextField urlField = new TextField();
            urlField.setPromptText("项目链接(选填)");
            TextArea descArea = new TextArea();
            descArea.setWrapText(true);
            descArea.setPrefRowCount(4);
            descArea.setPromptText("项目背景/你的贡献/成果;不要填写手机号、邮箱等联系方式");

            if (edit) {
                nameField.setText(existing.name());
                roleField.setText(UI.orDash(existing.role()));
                techField.setText(UI.orDash(existing.techStack()));
                startField.setText(existing.startDate() == null ? ""
                        : existing.startDate().toString());
                endField.setText(existing.endDate() == null ? ""
                        : existing.endDate().toString());
                urlField.setText(UI.orDash(existing.url()));
                descArea.setText(existing.description() == null ? ""
                        : existing.description());
            }

            ok.addEventFilter(ActionEvent.ACTION, event -> {
                String name = nameField.getText() == null ? "" : nameField.getText().trim();
                LocalDate start;
                LocalDate end;
                try {
                    start = parseDate(startField.getText());
                    end = parseDate(endField.getText());
                } catch (DateTimeParseException e) {
                    event.consume();
                    UI.warn("日期格式不对",
                            "起止时间请用 yyyy-MM-dd 格式,如 2026-07-01");
                    return;
                }
                if (name.length() < 2) {
                    event.consume();
                    UI.warn("请填写项目名称", "项目名称至少 2 个字");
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
            form.add(caption("项目名称"), 0, 0);
            form.add(nameField, 1, 0);
            form.add(caption("担任角色"), 0, 1);
            form.add(roleField, 1, 1);
            form.add(caption("技术栈"), 0, 2);
            form.add(techField, 1, 2);
            form.add(caption("开始时间"), 0, 3);
            form.add(startField, 1, 3);
            form.add(caption("结束时间"), 0, 4);
            form.add(endField, 1, 4);
            form.add(caption("项目链接"), 0, 5);
            form.add(urlField, 1, 5);
            form.add(caption("项目描述"), 0, 6);
            form.add(descArea, 1, 6);
            form.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
            pane.setContent(form);

            Optional<ButtonType> result = dialog.showAndWait();
            if (result.isEmpty() || result.get() != ButtonType.OK) {
                return;
            }
            String name = nameField.getText().trim();
            String role = trimOrNull(roleField);
            String techStack = trimOrNull(techField);
            LocalDate start = parseDate(startField.getText());
            LocalDate end = parseDate(endField.getText());
            String url = trimOrNull(urlField);
            String description = trimOrNull(descArea);
            Session session = sessions.session();
            long studentId = nav.workingStudentId();
            Long id = edit ? existing.id() : null;
            UI.db(() -> {
                ctx.studentService().saveProject(session, studentId, id, name, role,
                        techStack, description, start, end, url);
                return true;
            }, ok2 -> refresh(), e -> UI.error("保存失败", e));
            return;
        }

        // 只读查看
        GridPane view = new GridPane();
        view.getStyleClass().add("form-grid");
        view.setVgap(12);
        view.setHgap(12);
        view.setPadding(new javafx.geometry.Insets(16, 16, 8, 16));
        view.add(caption("项目名称"), 0, 0);
        view.add(readonlyLabel(existing.name()), 1, 0);
        view.add(caption("担任角色"), 0, 1);
        view.add(readonlyLabel(UI.orDash(existing.role())), 1, 1);
        view.add(caption("技术栈"), 0, 2);
        view.add(readonlyLabel(UI.orDash(existing.techStack())), 1, 2);
        view.add(caption("起止时间"), 0, 3);
        view.add(readonlyLabel(UI.date(existing.startDate()) + " ~ "
                + UI.date(existing.endDate())), 1, 3);
        view.add(caption("项目链接"), 0, 4);
        view.add(readonlyLabel(UI.orDash(existing.url())), 1, 4);
        view.add(caption("项目描述"), 0, 5);
        Label desc = new Label(existing.description() == null ? "—" : existing.description());
        desc.setWrapText(true);
        view.add(desc, 1, 5);
        pane.setContent(view);
        dialog.showAndWait();
    }

    // ------------------------------------------------------------ 删除

    private void remove() {
        Project selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean confirmed = UI.confirm("删除项目",
                "确定删除项目「" + selected.name() + "」吗?删除后不可恢复。");
        if (!confirmed) {
            return;
        }
        Session session = sessions.session();
        long studentId = nav.workingStudentId();
        long id = selected.id();
        UI.db(() -> {
            ctx.studentService().deleteProject(session, studentId, id);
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

    private static String trimOrNull(TextField field) {
        String text = field.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String trimOrNull(TextArea area) {
        String text = area.getText();
        return text == null || text.isBlank() ? null : text.trim();
    }
}