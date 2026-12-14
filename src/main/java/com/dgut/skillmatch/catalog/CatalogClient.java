package com.dgut.skillmatch.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;

/**
 * 不持有数据库账号的本机消费者。须在后台线程调用；失败时不回退到 JDBC。
 * 仅用于独立验证目录边界，不能替代桌面版的搜索、鉴权或其他数据访问。
 */
public final class CatalogClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_BYTES = 128 * 1024;
    private final int port;

    public CatalogClient(int port) {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("invalid port");
        this.port = port;
    }

    public CatalogPage page(CatalogPage.Window window) throws IOException {
        var url = URI.create("http://127.0.0.1:" + port + "/v1/jobs?after="
                + window.after() + "&limit=" + window.limit()).toURL();
        var connection = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(5000);
        connection.setUseCaches(false);
        try {
            int status = connection.getResponseCode();
            if (status == 503 && "1".equals(connection.getHeaderField("Retry-After"))) {
                // 绝不自行重试，避免每个客户端在同一秒内重复请求。
                throw new IOException("岗位目录繁忙，请至少等待 1 秒再试");
            }
            if (status != 200) throw new IOException("岗位目录暂不可用");
            if (connection.getContentLengthLong() > MAX_BYTES) throw new IOException("目录响应过大");
            try (var body = connection.getInputStream()) {
                var bytes = body.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IOException("目录响应过大");
                var page = JSON.readValue(bytes, CatalogPage.class);
                if (page == null || page.items().size() > window.limit()
                        || !page.items().isEmpty() && page.items().getFirst().id() <= window.after()
                        || page.nextAfter() != null && page.items().size() != window.limit()) {
                    throw new IOException("目录分页响应不符合契约");
                }
                return page;
            }
        } finally {
            connection.disconnect();
        }
    }
}
