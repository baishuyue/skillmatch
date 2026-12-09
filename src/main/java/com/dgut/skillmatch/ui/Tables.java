package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.MatchLevel;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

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
        return column;
    }

    /** 列内容居中(徽标/短文本列)。 */
    public static <S, T> TableColumn<S, T> centered(TableColumn<S, T> column) {
        column.setCellFactory(cell -> new TableCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setAlignment(Pos.CENTER);
                setText(empty || item == null ? "" : String.valueOf(item));
            }
        });
        return column;
    }

    /** 统一表格外观:9.1 卡片化表格 + 斑马纹(css) + 空数据提示。 */
    public static <S> void setup(TableView<S> table, String emptyText) {
        table.getStyleClass().add("table");
        table.setPlaceholder(new Label(emptyText));
        table.setColumnResizePolicy(
                TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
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