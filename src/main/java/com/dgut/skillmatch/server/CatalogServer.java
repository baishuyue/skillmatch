package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 独立进程的本机目录试点。没有登录、写入、任意查询或远程监听入口。 */
public final class CatalogServer implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final CatalogRepository repository;
    private final HttpServer http;
    private final ThreadPoolExecutor workers;

    CatalogServer(int port, CatalogRepository repository) throws IOException {
        this.repository = repository;
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        workers = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8),
                new ThreadPoolExecutor.CallerRunsPolicy());
        http.setExecutor(workers);
        http.createContext("/", this::handle);
        http.start();
    }

    public static void main(String[] args) {
        try {
            if (args.length != 0) throw new IllegalArgumentException("只接受环境变量配置");
            var config = CatalogConfig.from(System.getenv());
            // 只在本独立 JVM 的入口配置 JDK 21 HTTP 实现；不影响桌面或测试进程。
            System.setProperty("jdk.httpserver.maxConnections", "24");
            System.setProperty("sun.net.httpserver.maxReqTime", "5");
            System.setProperty("sun.net.httpserver.maxRspTime", "10");
            System.setProperty("sun.net.httpserver.maxReqHeaders", "32");
            System.setProperty("sun.net.httpserver.maxReqHeaderSize", "8192");
            var pool = config.open();
            try {
                var server = new CatalogServer(config.port(), new CatalogRepository(pool::getConnection));
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    server.close();
                    pool.close();
                }));
                System.out.println("SkillMatch 本机只读目录已监听 http://127.0.0.1:" + server.port()
                        + "，数据库就绪状态请查看 /readyz");
            } catch (IOException | RuntimeException e) {
                pool.close();
                throw e;
            }
        } catch (IllegalArgumentException e) {
            System.err.println("配置错误：" + e.getMessage());
            System.exit(2);
        } catch (IOException | RuntimeException e) {
            System.err.println("目录服务启动失败，请检查本机端口和目录服务配置。");
            System.exit(1);
        }
    }

    int port() {
        return http.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("X-Request-Id", UUID.randomUUID().toString());
            headers.set("Content-Type", "application/json; charset=utf-8");
            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            var request = exchange.getRequestHeaders();
            var host = request.getFirst("Host");
            if (!("127.0.0.1:" + port()).equals(host) && !("localhost:" + port()).equals(host)
                    || request.containsKey("Origin")) {
                send(exchange, 403, Map.of("error", "LOCAL_ONLY"));
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                headers.set("Allow", "GET");
                send(exchange, 405, Map.of("error", "GET_ONLY"));
                return;
            }
            var uri = exchange.getRequestURI();
            String path = uri.getRawPath();
            String query = uri.getRawQuery();
            if (uri.isAbsolute() || uri.getRawAuthority() != null
                    || request.containsKey("Transfer-Encoding")
                    || (request.containsKey("Content-Length") && !"0".equals(request.getFirst("Content-Length")))
                    || (query != null && (!"/v1/jobs".equals(path) || query.length() > 64))) {
                send(exchange, 400, Map.of("error", "INVALID_REQUEST"));
                return;
            }
            try {
                switch (path) {
                    case "/healthz" -> send(exchange, 200, Map.of("status", "UP"));
                    case "/readyz" -> {
                        repository.page(new CatalogPage.Window(0, 1));
                        send(exchange, 200, Map.of("status", "READY"));
                    }
                    case "/v1/jobs" -> {
                        CatalogPage.Window window;
                        try {
                            window = parse(query);
                        } catch (IllegalArgumentException e) {
                            send(exchange, 400, Map.of("error", "INVALID_PAGE"));
                            return;
                        }
                        send(exchange, 200, repository.page(window));
                    }
                    default -> send(exchange, 404, Map.of("error", "NOT_FOUND"));
                }
            } catch (SQLException | RuntimeException e) {
                send(exchange, 503, Map.of("error", "CATALOG_UNAVAILABLE"));
            }
        }
    }

    private static CatalogPage.Window parse(String query) {
        Long after = null;
        Integer limit = null;
        if (query != null) {
            for (String pair : query.split("&", -1)) {
                if (after == null && pair.matches("after=(0|[1-9][0-9]{0,18})")) {
                    after = Long.parseLong(pair.substring("after=".length()));
                } else if (limit == null && pair.matches("limit=[1-9][0-9]?")) {
                    limit = Integer.parseInt(pair.substring("limit=".length()));
                } else {
                    throw new IllegalArgumentException();
                }
            }
        }
        return new CatalogPage.Window(after == null ? 0 : after,
                limit == null ? CatalogPage.DEFAULT_LIMIT : limit);
    }

    private static void send(HttpExchange exchange, int status, Object value) throws IOException {
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        var bytes = JSON.writeValueAsBytes(value);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        http.stop(0);
        workers.shutdownNow();
    }
}
