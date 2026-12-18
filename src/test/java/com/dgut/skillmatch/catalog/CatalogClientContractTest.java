package com.dgut.skillmatch.catalog;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class CatalogClientContractTest {
    private static final String ROW = """
            {"id":41,"title":"开发","companyName":"合成单位","city":"东莞","employmentType":"INTERNSHIP","workMode":"HYBRID"}""";
    private static String page(String rows, String next) {
        return "{\"items\":[" + rows + "],\"nextAfter\":" + next + "}";
    }
    private static final String VALID = page(ROW, "null");
    private static final CatalogPage.Window WINDOW = new CatalogPage.Window(0, 1);

    static Stream<Arguments> incompatible() {
        return Stream.of(
                Arguments.of("类型不是 JSON", "text/plain", VALID),
                Arguments.of("缺协议媒体类型", null, VALID),
                Arguments.of("文本 ID 来自不同接口", "application/json", VALID.replace("\"id\":41", "\"id\":\"41\"")),
                Arguments.of("小数 ID 不可截断", "application/json", VALID.replace("\"id\":41", "\"id\":41.8")),
                Arguments.of("不能以序号指代枚举", "application/json", VALID.replace("\"HYBRID\"", "0")),
                Arguments.of("岗位标题不能自动变成数字串", "application/json", VALID.replace("\"开发\"", "999")),
                Arguments.of("不猜测缺失的末页", "application/json", "{\"items\":[]}"),
                Arguments.of("游标不能是数值文本", "application/json", page(ROW, "\"41\"")),
                Arguments.of("游标不能丢失小数位", "application/json", page(ROW, "41.4")),
                Arguments.of("重复游标字段", "application/json", VALID.replace("\"nextAfter\":null", "\"nextAfter\":41,\"nextAfter\":null")),
                Arguments.of("重复岗位字段", "application/json", VALID.replace("\"id\":41", "\"id\":75,\"id\":41")),
                Arguments.of("末尾有第二个对象", "application/json", VALID + "{}"),
                Arguments.of("未知字段不对外透传", "application/json", VALID.replace("\"开发\"", "\"开发\",\"internals\":\"DO_NOT_ECHO\"")),
                Arguments.of("枚举大小写不自动补正", "application/json", VALID.replace("HYBRID","DO_NOT_ECHO")),
                Arguments.of("缺公司名", "application/json", VALID.replace("\"companyName\":\"合成单位\",", "")),
                Arguments.of("空白标题", "application/json", VALID.replace("开发", " \u00a0 ")),
                Arguments.of("城市越过字段长度", "application/json", VALID.replace("东莞", "城".repeat(51))),
                Arguments.of("long 溢出", "application/json", VALID.replace(":41", ":9223372036854775808")),
                Arguments.of("没有可继续的 ID", "application/json", page(ROW.replace(":41", ":"+Long.MAX_VALUE), ""+Long.MAX_VALUE)),
                Arguments.of("请求窗口装不下", "application/json", page(ROW+","+ROW.replace(":41",":42"),"null"))
        );
    }

    @ParameterizedTest(name="{0}")
    @MethodSource("incompatible")
    void ambiguousPageDoesNotBecomeAJobOrLastPage(String reason, String media, String json) throws Exception {
        try (var f = new Fixture(media, json)) {
            var failure = assertThrows(IOException.class, () -> f.client().page(WINDOW), reason);
            assertEquals("目录分页响应不符合契约", failure.getMessage());
            assertNull(failure.getCause(), "不让服务器正文进入异常链");
            assertEquals(1, f.requests.get(), "不自动重试");
        }
    }

    @Test void correctNumericEdgesUnicodeAndEmptyPage() throws Exception {
        long big = 9007199254740993L;
        var title = "🛠".repeat(100);
        try (var f = new Fixture("application/json; charset=utf-8", page(ROW.replace(":41", ":"+big).replace("开发", title), Long.toString(big)))) {
            var result = f.client().page(WINDOW);
            assertEquals(big, result.items().getFirst().id());
            assertEquals(big, result.nextAfter());
            assertEquals(title, result.items().getFirst().title());
            assertEquals("after=0&limit=1", f.rawQuery);
        }
        try (var f = new Fixture("APPLICATION/JSON", page(ROW.replace(":41", ":"+Long.MAX_VALUE), "null"))) {
            var result = f.client().page(new CatalogPage.Window(big, 1));
            assertEquals(Long.MAX_VALUE, result.items().getFirst().id());
            assertNull(result.nextAfter());
        }
        try (var f = new Fixture("application/json", "{\"nextAfter\":null,\"items\":[]}")) {
            assertEquals(new CatalogPage(java.util.List.of(), null), f.client().page(WINDOW));
        }
    }

    @Test void pagesMustAdvanceInRequestWindowAndOwnCursor() throws Exception {
        var two = new CatalogPage.Window(40,2);
        for (var body : new String[]{page(ROW.replace(":41",":40"),"null"),page(ROW,"41"),
                page(ROW+","+ROW,"null"),page(ROW+","+ROW.replace(":41",":42"),"41")}) {
            try (var f = new Fixture("application/json",body)) {
                assertThrows(IOException.class, () -> f.client().page(two));
                assertEquals(1,f.requests.get());
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        final AtomicInteger requests = new AtomicInteger();
        volatile String rawQuery;
        Fixture(String media, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/v1/jobs", e -> {
                try (e) {
                    requests.incrementAndGet(); rawQuery = e.getRequestURI().getRawQuery();
                    if (media != null) e.getResponseHeaders().set("Content-Type",media);
                    e.sendResponseHeaders(200,bytes.length);
                    e.getResponseBody().write(bytes);
                }
            });
            server.start();
        }
        CatalogClient client() { return new CatalogClient(server.getAddress().getPort()); }
        public void close() { server.stop(0); }
    }
}
