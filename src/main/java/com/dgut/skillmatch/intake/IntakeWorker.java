package com.dgut.skillmatch.intake;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** One database reservation per UTC day. A fetch does not hold an SQL transaction. */
final class IntakeWorker {
    record Grant(IntakeAdapter.Board board, String approvalRef, LocalDate approvedThrough) {
        Grant {
            if (board == null || approvalRef == null || !approvalRef.matches("[A-Za-z0-9][A-Za-z0-9.-]{2,79}")
                    || approvedThrough == null) throw new IllegalArgumentException("GRANT");
        }
    }

    record Receipt(String source, String status, Long runId, Integer received,
                   Integer accepted, java.util.Map<String, Integer> rejected, String sha256) {
        static Receipt from(String source, String status, Long id, IntakeAdapter.Snapshot snapshot) {
            if (snapshot == null) return new Receipt(source, status, id, null, null, null, null);
            return new Receipt(source, status, id, snapshot.received(), snapshot.accepted().size(),
                    snapshot.rejected(), snapshot.digest());
        }
    }

    static Receipt sync(Connection c, Grant grant, IntakeFeed feed) throws SQLException {
        if (!c.getAutoCommit()) throw new SQLException("INTAKE_REQUIRES_DEDICATED_CONNECTION");
        String source = grant.board().key();
        Long id;
        try (var sql = c.prepareStatement("""
                INSERT INTO intake_run (source_key,business_day,fetched_at,employer,approval_ref,approved_through,status)
                SELECT ?,UTC_DATE(),UTC_TIMESTAMP(6),?,?,?,'RUNNING' WHERE ? >= UTC_DATE()
                """, Statement.RETURN_GENERATED_KEYS)) {
            sql.setString(1, source);
            sql.setString(2, grant.board().employer());
            sql.setString(3, grant.approvalRef());
            sql.setObject(4, grant.approvedThrough());
            sql.setObject(5, grant.approvedThrough());
            if (sql.executeUpdate() == 0) return Receipt.from(source, "EXPIRED", null, null);
            try (var keys = sql.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("MISSING_RUN_ID");
                id = keys.getLong(1);
            }
        } catch (SQLException e) {
            if (e.getErrorCode() != 1062) throw e;
            try (var prior = c.prepareStatement(
                    "SELECT id,status FROM intake_run WHERE source_key=? AND business_day=UTC_DATE()")) {
                prior.setString(1, source);
                try (var rows = prior.executeQuery()) {
                    if (!rows.next()) throw e;
                    String status = "READY".equals(rows.getString(2)) ? "ALREADY_ATTEMPTED" : "INCOMPLETE_PRIOR";
                    return Receipt.from(source, status, rows.getLong(1), null);
                }
            }
        }

        IntakeAdapter.Snapshot snapshot;
        String stage = "FETCH";
        try {
            byte[] bytes = feed.read(grant.board());
            stage = "FORMAT";
            snapshot = IntakeAdapter.parse(grant.board(), bytes, Instant.now());
        } catch (IOException | IllegalArgumentException failure) {
            fail(c, id, stage);
            return Receipt.from(source, "FAILED_" + stage, id, null);
        }
        c.setAutoCommit(false);
        try {
            insert(c, id, snapshot);
            try (var sql = c.prepareStatement("""
                    UPDATE intake_run SET status='READY',fetched_at=UTC_TIMESTAMP(6),
                        payload_sha256=?,received_count=?,accepted_count=?,rejected_counts=?
                    WHERE id=? AND status='RUNNING' AND approved_through >= UTC_DATE()
                    """)) {
                sql.setString(1, snapshot.digest());
                sql.setInt(2, snapshot.received());
                sql.setInt(3, snapshot.accepted().size());
                sql.setString(4, IntakeAdapter.JSON.writeValueAsString(snapshot.rejected()));
                sql.setLong(5, id);
                if (sql.executeUpdate() != 1) throw new SQLException("GRANT_EXPIRED_OR_RUN_CHANGED");
            }
            c.commit();
        } catch (SQLException | IOException | RuntimeException failure) {
            c.rollback();
            c.setAutoCommit(true);
            fail(c, id, "STORE");
            throw new SQLException("INTAKE_STORE", failure);
        }
        c.setAutoCommit(true);
        return Receipt.from(source, "READY", id, snapshot);
    }

    private static void insert(Connection c, long runId, IntakeAdapter.Snapshot snapshot) throws SQLException {
        try (var insert = c.prepareStatement("""
                INSERT INTO intake_job(run_id,external_id,title,location,source_url,reported_at,fingerprint)
                VALUES (?,?,?,?,?,?,?)
                """)) {
            int queued = 0;
            for (var job : snapshot.accepted()) {
                insert.setLong(1, runId);
                insert.setString(2, job.externalId());
                insert.setString(3, job.title());
                insert.setString(4, job.location());
                insert.setString(5, job.sourceUrl());
                insert.setObject(6, LocalDateTime.ofInstant(job.reportedAt(), ZoneOffset.UTC));
                insert.setString(7, job.fingerprint());
                insert.addBatch();
                if (++queued % 100 == 0) insert.executeBatch();
            }
            if (queued % 100 != 0) insert.executeBatch();
        }
    }

    private static void fail(Connection c, long id, String reason) throws SQLException {
        try (var sql = c.prepareStatement(
                "UPDATE intake_run SET status='FAILED',failure_code=? WHERE id=? AND status='RUNNING'")) {
            sql.setString(1, reason);
            sql.setLong(2, id);
            sql.executeUpdate();
        }
    }

    private IntakeWorker() { }
}
