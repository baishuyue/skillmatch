package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;

/** 专用只读投影。限于 jobs 的七列，无需访问学生、投递、账号或其他表。 */
final class CatalogRepository implements CatalogReads.Source {
    @FunctionalInterface
    interface Connections {
        Connection open() throws SQLException;
    }

    private final Connections connections;

    CatalogRepository(Connections connections) {
        this.connections = connections;
    }

    @Override
    public CatalogPage page(CatalogPage.Window window) throws SQLException {
        // 用主键游标而非 OFFSET，下一页前先前的岗位被下架不会跳过后续项。
        String sql = """
                SELECT id, title, company_name, city, employment_type, work_mode
                FROM jobs
                WHERE status='PUBLISHED' AND id > ?
                ORDER BY id ASC LIMIT ?
                """;
        try (var c = connections.open(); var statement = c.prepareStatement(sql)) {
            statement.setQueryTimeout(2);
            statement.setLong(1, window.after());
            statement.setInt(2, window.limit() + 1);
            try (var rs = statement.executeQuery()) {
                var items = new ArrayList<CatalogPage.Item>();
                while (rs.next()) {
                    if (items.size() == window.limit()) {
                        return new CatalogPage(items, items.getLast().id());
                    }
                    items.add(new CatalogPage.Item(rs.getLong("id"), rs.getString("title"),
                            rs.getString("company_name"), rs.getString("city"),
                            EmploymentType.valueOf(rs.getString("employment_type")),
                            WorkMode.valueOf(rs.getString("work_mode"))));
                }
                return new CatalogPage(items, null);
            }
        }
    }
}
