package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchLevel;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;

import java.util.function.Function;

/** TableView 助手:统一列构建、居中样式、表格外观(占位提示见 9.5)。 */
public final class Tables {
    private Tables() {
    }

    public static <S, T> TableColumn<S, T> column(String title, double prefWidth,
                                                  Function<S, T> getter) {
        TableColumn<S, T> column = new TableColumn<>(title);
        column.setPrefWidth(prefWidth);
        column.setCellValueFactory(data ->
                new SimpleObjectProperty<>(getter.apply(data.getValue())));
        column.setReorderable(false);
        textCells(column, Pos.CENTER_LEFT);
        return column;
    }

    /** 列内容居中(徽标/短文本列)。 */
    public static <S, T> TableColumn<S, T> centered(TableColumn<S, T> column) {
        textCells(column, Pos.CENTER);
        return column;
    }

    private static <S, T> void textCells(TableColumn<S, T> column, Pos position) {
        column.setCellFactory(cell -> new TableCell<>() {
            private final Tooltip detail = new Tooltip();
            {
                detail.setMaxWidth(500);
                detail.setWrapText(true);
                setAlignment(position);
            }

            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                String value = empty || item == null ? "" : String.valueOf(item);
                setText(value);
                detail.setText(value);
                setTooltip(value.isBlank() ? null : detail);
            }
        });
    }

    /** 统一表格外观:9.1 卡片化表格 + 斑马纹(css) + 空数据提示。 */
    public static <S> void setup(TableView<S> table, String emptyText) {
        table.getStyleClass().add("table");
        table.setPlaceholder(new Label(emptyText));
        // 窄窗口里不强制均分：保留可读列宽，并使用 TableView 自身的横向滚动条。
        for (TableColumn<S, ?> column : table.getColumns()) {
            String text = column.getText();
            double labelWidth = text == null ? 48 : text.codePoints()
                    .map(c -> c > 127 ? 15 : 9).sum() + 25;
            double usefulWidth = Math.min(160, .85 * column.getPrefWidth());
            column.setMinWidth(Math.max(column.getMinWidth(), Math.max(labelWidth, usefulWidth)));
        }
        table.widthProperty().addListener((obs, old, width) -> fitColumns(table));
        fitColumns(table);
    }

    private static <S> void fitColumns(TableView<S> table) {
        double minTotal = table.getColumns().stream().filter(TableColumn::isVisible)
                .mapToDouble(TableColumn::getMinWidth).sum();
        table.setColumnResizePolicy(table.getWidth() < minTotal + 24
                ? TableView.UNCONSTRAINED_RESIZE_POLICY
                : TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    /** 匹配等级徽标列(彩色小徽标,匹配 9.1 match-badge 样式)。 */
    public static <S> TableColumn<S, String> badgeColumn(String title, double width,
                                                         Function<S, MatchLevel> level) {
        TableColumn<S, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(data -> {
            MatchLevel lvl = level.apply(data.getValue());
            return new SimpleObjectProperty<>(lvl == null ? null : lvl.label());
        });
        column.setCellFactory(cell -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                Label badge = new Label(item);
                badge.getStyleClass().add("match-badge");
                S row = getTableRow() == null ? null : getTableRow().getItem();
                MatchLevel lvl = row == null ? null : level.apply(row);
                if (lvl != null) {
                    badge.getStyleClass().add("match-" + lvl.cssClass());
                }
                setGraphic(badge);
            }
        });
        return column;
    }
}