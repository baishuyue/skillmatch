package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 浏览器适配层。没有数据库依赖；资源名和对外字段都以固定清单为准。 */
final class CatalogBrowse {
    private CatalogBrowse() {}

    record Asset(String mime, byte[] bytes) {
        void send(HttpExchange exchange) throws IOException {
            exchange.getResponseHeaders().set("Content-Type", mime + "; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    static Map<String, Asset> load() throws IOException {
        // 启动时确认打包完整，不根据 URL 拼接路径，不从工作目录加载。
        return Map.of("/catalog/", resource("/catalog/index.html", "text/html"),
                "/catalog/app.css", resource("/catalog/app.css", "text/css"),
                "/catalog/app.js", resource("/catalog/app.js", "text/javascript"));
    }

    private static Asset resource(String path, String mime) throws IOException {
        try (var stream = CatalogBrowse.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("目录页面资源缺失");
            byte[] bytes = stream.readAllBytes();
            if (bytes.length == 0) throw new IOException("目录页面资源为空");
            return new Asset(mime, bytes);
        }
    }

    static void protect(Headers headers) {
        headers.set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; "
                + "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Cross-Origin-Resource-Policy", "same-origin");
    }

    // 不能让浏览器在 JSON.parse 时把 BIGINT 舍入为另一个岗位的 ID。
    record Item(String id, String title, String companyName, String city,
                EmploymentType employmentType, WorkMode workMode) {}
    record Page(List<Item> items, String nextAfter) {}

    static Page asWebPage(CatalogPage page) {
        return new Page(page.items().stream().map(item -> new Item(
                Long.toString(item.id()), item.title(), item.companyName(), item.city(),
                item.employmentType(), item.workMode())).toList(),
                page.nextAfter() == null ? null : page.nextAfter().toString());
    }
}
