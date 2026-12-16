package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;

/** 专用只读投影。只授予目录视图的六列 SELECT；视图或授权依赖不可用时不回退。 */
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
        // 先由同一语句内的授权视图过滤，再按主键游标取 limit + 1；探针也走这条路径。
        String sql = """
                SELECT id, title, company_name, city, employment_type, work_mode
                FROM catalog_public_jobs_v1
                WHERE id > ?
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
