package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;

import java.sql.SQLException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 本机目录读取边界。HTTP 层只做协议映射，不持有连接；仓储不知道并发和 HTTP。
 * 准入只包住一次取连接、执行和归还。慢客户端发回响应时不再占用读取名额。
 */
final class CatalogReads {
    static final int PARALLEL = 4;
    static final int PENDING = 28;
    static final int WAIT_MS = 80;

    @FunctionalInterface
    interface Source {
        CatalogPage page(CatalogPage.Window window) throws SQLException;
    }

    static final class Busy extends Exception {}
    static final class Draining extends Exception {}

    /** 自进程启动以来的读取计数，含 /readyz。不等于最终发送到客户端的 HTTP 成功数。 */
    record Snapshot(long succeeded, long failed, long full, long timedOut, long interrupted,
                    int admitted, int peakAdmitted, int running, int peakRunning) {}

    private final Source source;
    private final int waitMs;
    private final Semaphore queries = new Semaphore(PARALLEL, true);
    private int admitted, peakAdmitted, running, peakRunning;
    private long succeeded, failed, full, timedOut, interrupted;
    private boolean draining;

    CatalogReads(Source source) {
        this(source, WAIT_MS);
    }

    CatalogReads(Source source, int waitMs) {
        this.source = source;
        this.waitMs = waitMs;
    }

    synchronized void beginDrain() {
        draining = true;
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(succeeded, failed, full, timedOut, interrupted,
                admitted, peakAdmitted, running, peakRunning);
    }

    CatalogPage page(CatalogPage.Window window) throws SQLException, Busy, Draining {
        synchronized (this) {
            if (draining) throw new Draining();
            if (admitted == PARALLEL + PENDING) {
                full++;
                throw new Busy();
            }
            peakAdmitted = Math.max(peakAdmitted, ++admitted);
        }
        boolean acquired = false;
        boolean executing = false;
        boolean success = false;
        try {
            acquired = queries.tryAcquire(waitMs, TimeUnit.MILLISECONDS);
            synchronized (this) {
                // 显式排空与开始数据源读取共用一个顺序；排队不代表已经开始读取。
                if (draining) throw new Draining();
                if (!acquired) {
                    timedOut++;
                    throw new Busy();
                }
                peakRunning = Math.max(peakRunning, ++running);
                executing = true;
            }
            var page = source.page(window);
            success = true;
            return page;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            synchronized (this) {
                interrupted++;
                if (draining) throw new Draining();
            }
            throw new Busy();
        } finally {
            synchronized (this) {
                if (executing) {
                    running--;
                    if (success) succeeded++;
                    else failed++;
                }
                if (acquired) queries.release();
                admitted--;
            }
        }
    }
}
