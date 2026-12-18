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
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 独立进程的本机目录试点。没有登录、写入、任意查询或远程监听入口。 */
public final class CatalogServer implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_CONNECTIONS = 96;
    private static final int HTTP_THREADS = 40;
    private static final int DRAIN_SECONDS = 5;
    private final CatalogReads reads;
    private final Map<String, CatalogBrowse.Asset> assets;
    private final HttpServer http;
    private final ThreadPoolExecutor workers;
    private boolean closed;

    CatalogServer(int port, CatalogReads.Source repository) throws IOException {
        this(port, repository, false);
    }

    CatalogServer(int port, CatalogReads.Source repository, boolean browseEnabled) throws IOException {
        assets = browseEnabled ? CatalogBrowse.load() : Map.of();
        reads = new CatalogReads(repository);
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 64);
        // 不在接入线程回退执行 SQL。HTTP 工作线程多于准入数，保留处理存活探针和快速拒绝的空间。
        workers = new ThreadPoolExecutor(HTTP_THREADS, HTTP_THREADS, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_CONNECTIONS),
                Thread.ofPlatform().name("catalog-http-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        http.setExecutor(workers);
        http.createContext("/", this::handle);
        http.start();
    }

    public static void main(String[] args) {
        try {
            if (args.length != 0) throw new IllegalArgumentException("只接受环境变量配置");
            var config = CatalogConfig.from(System.getenv());
            // 只在本独立 JVM 的入口配置 JDK 21 HTTP 实现；不影响桌面或测试进程。
            System.setProperty("jdk.httpserver.maxConnections", Integer.toString(MAX_CONNECTIONS));
            System.setProperty("sun.net.httpserver.maxIdleConnections", "64");
            System.setProperty("sun.net.httpserver.idleInterval", "10");
            System.setProperty("sun.net.httpserver.nodelay", "true");
            System.setProperty("sun.net.httpserver.maxReqTime", "5");
            System.setProperty("sun.net.httpserver.maxRspTime", "10");
            System.setProperty("sun.net.httpserver.maxReqHeaders", "32");
            System.setProperty("sun.net.httpserver.maxReqHeaderSize", "8192");
            var pool = config.open();
            try {
                var server = new CatalogServer(config.port(), new CatalogRepository(pool::getConnection),
                        config.browseEnabled());
                var monitor = Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("catalog-monitor").factory());
                monitor.scheduleWithFixedDelay(server::logReads, 30, 30, TimeUnit.SECONDS);
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    monitor.shutdownNow();
                    server.close();
                    pool.close();
                    server.logReads();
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

    private void logReads() {
        System.out.println("[catalog-reads] " + reads.snapshot());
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
            if (host == null || request.get("Host").size() != 1
                    || (!("127.0.0.1:" + port()).equals(host) && !("localhost:" + port()).equals(host))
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
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawFragment() != null
                    || request.containsKey("Transfer-Encoding")
                    || (request.containsKey("Content-Length") && !"0".equals(request.getFirst("Content-Length")))) {
                send(exchange, 400, Map.of("error", "INVALID_REQUEST"));
                return;
            }
            boolean browserJobs = "/catalog/jobs".equals(path);
            if (path.startsWith("/catalog/")) {
                CatalogBrowse.protect(headers);
                if (assets.isEmpty() || (!browserJobs && !assets.containsKey(path))) {
                    send(exchange, 404, Map.of("error", "NOT_FOUND"));
                    return;
                }
            }
            if (query != null && (query.length() > 64 || (!browserJobs && !"/v1/jobs".equals(path)))) {
                send(exchange, 400, Map.of("error", "INVALID_REQUEST"));
                return;
            }
            try {
                switch (path) {
                    case "/healthz" -> send(exchange, 200, Map.of("status", "UP"));
                    case "/readyz" -> {
                        reads.page(new CatalogPage.Window(0, 1));
                        send(exchange, 200, Map.of("status", "READY"));
                    }
                    case "/v1/jobs", "/catalog/jobs" -> {
                        CatalogPage.Window window;
                        try {
                            window = parse(query);
                        } catch (IllegalArgumentException e) {
                            send(exchange, 400, Map.of("error", "INVALID_PAGE"));
                            return;
                        }
                        var page = reads.page(window);
                        if (browserJobs) {
                            var result = CatalogBrowse.asWebPage(page);
                            headers.set("X-SkillMatch-Catalog-Policy", "public-jobs-v1");
                            send(exchange, 200, result);
                        } else {
                            send(exchange, 200, page);
                        }
                    }
                    default -> {
                        var asset = assets.get(path);
                        if (asset == null) send(exchange, 404, Map.of("error", "NOT_FOUND"));
                        else asset.send(exchange);
                    }
                }
            } catch (CatalogReads.Busy e) {
                headers.set("Retry-After", "1");
                send(exchange, 503, Map.of("error", "CATALOG_BUSY"));
            } catch (CatalogReads.Draining | SQLException | RuntimeException e) {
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
    public synchronized void close() {
        if (closed) return;
        reads.beginDrain();
        closed = true;
        try {
            // The listener alone does not prevent new requests on already open connections.
            http.stop(DRAIN_SECONDS);
        } finally {
            workers.shutdownNow();
        }
    }
}
