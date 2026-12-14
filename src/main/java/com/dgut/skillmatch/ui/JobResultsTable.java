package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSummary;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.VBox;

import java.util.function.Function;

/** 岗位与单位、地点与分类、月薪与用工、发布时间成对排列。排序统一走数据库，禁止只排当前页。 */
final class JobResultsTable extends TableView<JobSummary> {
    JobResultsTable(Runnable open) {
        setId("jobs-table");
        getStyleClass().addAll("table", "jobs-table");
        setMinWidth(0);
        setFixedCellSize(60);
        setPrefHeight(400);
        setColumnResizePolicy(CONSTRAINED_RESIZE_POLICY_FLEX_NEXT_COLUMN);
        column("岗位 / 单位", 146, 320, "listing-name", JobSummary::title,
                job -> job.sourceLabel() + " · " + job.companyName());
        column("城市 / 分类", 99, 135, "listing-city", JobSummary::city, JobSummary::categoryName);
        column("月薪（元）/ 方式", 151, 191, "listing-pay", JobResultsTable::salary,
                job -> job.employmentType().label() + " · " + job.workMode().label());
        column("发布时间", 107, 120, "listing-time",
                job -> UI.date(job.publishedAt() == null ? null : job.publishedAt().toLocalDate()),
                job -> job.publishedAt() == null ? "" : UI.dateTime(job.publishedAt()).substring(11));

        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isAltDown() && !e.isShortcutDown()) {
                open.run();
                e.consume();
            }
        });
        setOnMouseClicked(e -> {
            if (e.getButton() != MouseButton.PRIMARY || e.getClickCount() != 2) return;
            if (e.getTarget() instanceof Node n) {
                while (n != null && !(n instanceof TableRow<?>)) n = n.getParent();
                if (!(n instanceof TableRow<?> row) || row.isEmpty()) return;
            }
            open.run();
        });
        setAccessibleHelp("用上下键选择岗位，按回车查看详情。");
    }

    private void column(String title, int min, int pref, String style,
                        Function<JobSummary, String> head, Function<JobSummary, String> foot) {
        TableColumn<JobSummary, JobSummary> col = new TableColumn<>(title);
        col.setMinWidth(min);
        col.setPrefWidth(pref);
        col.setReorderable(false);
        col.setSortable(false);
        col.setCellValueFactory(row -> new ReadOnlyObjectWrapper<>(row.getValue()));
        col.setCellFactory(c -> new TableCell<>() {
            final Label name = new Label();
            final Label meta = new Label();
            final VBox pair = new VBox(1, name, meta);
            final Tooltip detail = new Tooltip();
            {
                name.getStyleClass().add(style);
                meta.getStyleClass().add("listing-meta");
                name.setMinWidth(0);
                meta.setMinWidth(0);
                pair.setAlignment(Pos.CENTER_LEFT);
                pair.setMinWidth(0);
                pair.prefWidthProperty().bind(widthProperty().subtract(18));
                detail.setWrapText(true);
                detail.setMaxWidth(420);
                setAlignment(Pos.CENTER_LEFT);
            }

            @Override
            protected void updateItem(JobSummary job, boolean empty) {
                super.updateItem(job, empty);
                if (empty || job == null) {
                    setGraphic(null);
                    setAccessibleText(null);
                    setTooltip(null);
                    return;
                }
                name.setText(head.apply(job));
                meta.setText(foot.apply(job));
                detail.setText(name.getText() + "\n" + meta.getText());
                setAccessibleText(detail.getText());
                setTooltip(detail);
                setGraphic(pair);
            }
        });
        getColumns().add(col);
    }

    static String salary(JobSummary job) {
        if (job.salaryMin() == null) return job.salaryMax() == null ? "面议" : "≤ " + job.salaryMax();
        return job.salaryMax() == null ? job.salaryMin() + " 起" : job.salaryMin() + " – " + job.salaryMax();
    }
}
