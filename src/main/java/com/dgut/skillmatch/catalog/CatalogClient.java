package com.dgut.skillmatch.catalog;

import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 不持有数据库账号的本机消费者。须在后台线程调用；失败时不回退到 JDBC。
 * 仅用于独立验证目录边界，不能替代桌面版的搜索、鉴权或其他数据访问。
 */
public final class CatalogClient {
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final List<String> PAGE_FIELDS = List.of("items", "nextAfter");
    private static final List<String> ITEM_FIELDS = List.of(
            "id", "title", "companyName", "city", "employmentType", "workMode");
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
            if (!hasJsonContentType(connection)) throw invalid();
            if (connection.getContentLengthLong() > MAX_BYTES) throw new IOException("目录响应过大");
            try (var body = connection.getInputStream()) {
                var bytes = body.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IOException("目录响应过大");
                return decode(bytes, window);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static boolean hasJsonContentType(HttpURLConnection connection) {
        var values = connection.getHeaderFields().entrySet().stream()
                .filter(e -> "Content-Type".equalsIgnoreCase(e.getKey()))
                .flatMap(e -> e.getValue().stream()).toList();
        return values.size() == 1 && values.getFirst().trim().matches(
                "(?i)application/json(?:[ \t]*;[ \t]*charset[ \t]*=[ \t]*(?:utf-8|\"utf-8\"))?");
    }

    // Keep the numeric /v1 contract distinct from the browser's decimal-string contract.
    private static CatalogPage decode(byte[] bytes, CatalogPage.Window window) throws IOException {
        try {
            var json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            JsonNode root = JSON.readTree(json);
            if (!exact(root, PAGE_FIELDS)) throw invalid();
            var rows = root.get("items");
            if (!rows.isArray() || rows.size() > window.limit()) throw invalid();
            var items = new ArrayList<CatalogPage.Item>(rows.size());
            long previous = window.after();
            for (var row : rows) {
                if (!exact(row, ITEM_FIELDS)) throw invalid();
                long id = id(row.get("id"));
                if (id <= previous) throw invalid();
                previous = id;
                items.add(new CatalogPage.Item(id, text(row.get("title"), 100),
                        text(row.get("companyName"), 100), text(row.get("city"), 50),
                        EmploymentType.valueOf(text(row.get("employmentType"), 16)),
                        WorkMode.valueOf(text(row.get("workMode"), 16))));
            }
            Long next = root.get("nextAfter").isNull() ? null : id(root.get("nextAfter"));
            if (next != null && (items.size() != window.limit() || next != previous
                    || previous == Long.MAX_VALUE)) throw invalid();
            return new CatalogPage(items, next);
        } catch (JsonProcessingException | CharacterCodingException | IllegalArgumentException e) {
            // Parser diagnostics may contain the response. Do not pass them to callers.
            throw invalid();
        }
    }

    private static boolean exact(JsonNode node, List<String> fields) {
        return node != null && node.isObject() && node.size() == fields.size()
                && fields.stream().allMatch(node::has);
    }

    private static long id(JsonNode node) throws IOException {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 1) throw invalid();
        return node.longValue();
    }

    private static String text(JsonNode node, int maxCodePoints) throws IOException {
        if (!node.isTextual()) throw invalid();
        String value = node.textValue();
        if (value.codePointCount(0, value.length()) > maxCodePoints || value.codePoints()
                .allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) throw invalid();
        return value;
    }

    private static IOException invalid() {
        return new IOException("目录分页响应不符合契约");
    }
}
