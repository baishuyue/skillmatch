package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.server.identity.ScopeReader;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Test-only, one guard request, one owning thread. Never handed a writer or an observer connection. */
final class JdbcScopeReader implements ScopeReader<Member>, AutoCloseable {
    @FunctionalInterface
    interface Checkout {
        Connection open() throws SQLException;
    }

    /** Test interlocks and independent observation. No callback can supply an authorization. */
    interface Probe {
        void preflight(long connectionId);
        void preflightClosed();
        void started(long connectionId, long epoch);
        void metadata(List<Profile> profiles);
        void beforeRatings();
        boolean injectUnknownColumn();
        void executing();
        void unknownColumn();
        void afterRatings();
        void beforeRollback() throws SQLException;
        void rolledBack() throws SQLException;
        void disconnected() throws SQLException;
    }

    private record Header(long connectionId, long epoch, int count, Instant utc) {}
    private record Current(Mapping mapping, SelfAuthorization self) {}

    private final Thread owner = Thread.currentThread();
    private final int caseId;
    private final Map<Long, Member> expected;
    private final Checkout checkout;
    private final Probe probe;
    private Registration registered;
    private Connection active;
    private int serial;
    private long firstEpoch;
    private boolean attempted, ready, closed;

    JdbcScopeReader(int caseId, Map<Long, Member> expected, Checkout checkout, Probe probe) {
        this.caseId = caseId;
        this.expected = Map.copyOf(expected);
        this.checkout = checkout;
        this.probe = probe;
    }

    @Override public Approval approvalOf(Member member) {
        return SyntheticAuthenticatedPreviewTest.receipt(member);
    }

    @Override public List<Registration> registrations(TokenRef verified) throws SQLException {
        check(Thread.currentThread() == owner && !closed && !attempted);
        attempted = true;
        List<Registration> records;
        try (var connection = checkout.open()) {
            check(connection.getAutoCommit());
            probe.preflight(one(query(connection, "SELECT CONNECTION_ID()", r -> r.getLong(1))));
            records = registrations(connection, verified);
        } finally {
            probe.preflightClosed();
        }
        if (records.size() == 1 && verified.equals(records.getFirst().token())) {
            registered = records.getFirst();
            ready = true;
        }
        return records;
    }

    @Override public Snapshot<Member> readFresh(TokenRef verified) throws SQLException {
        check(Thread.currentThread() == owner && !closed && ready && active == null && serial < 2
                && registered.token().equals(verified));
        ready = false;
        // Ownership transfers before any JDBC configuration. The outer try-with-resources
        // also releases this lease on a pre-Ratings denial, failure or cancellation.
        var connection = active = checkout.open();
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
        var head = one(query(connection, """
                SELECT CONNECTION_ID(),auth_epoch,expected_count,UTC_TIMESTAMP(6) AS observed_utc,
                       @@transaction_isolation,@@transaction_read_only,@@autocommit
                FROM m1d_batch WHERE case_id=?
                """, r -> {
            check("REPEATABLE-READ".equals(r.getString(5)) && r.getBoolean(6) && !r.getBoolean(7));
            return new Header(r.getLong(1), r.getLong(2), r.getInt(3), utc(r,"observed_utc"));
        }, caseId));
        probe.started(head.connectionId(), head.epoch());
        // serial counts actual new reads. epoch is the persisted, non-reusable writer fence.
        if (++serial == 1) firstEpoch = head.epoch();
        var sessions = registrations(connection, verified);
        var current = current(connection, verified.subject());
        var binding = registered.issuedTo();
        var profiles = query(connection, """
                SELECT profile_id,owner_id,tenant_id,profile_rev,readable_flag FROM m1d_profile
                WHERE case_id=? AND owner_id=? AND tenant_id=? ORDER BY profile_id
                """, r -> new Profile(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getBoolean(5)),
                caseId, binding.userId(), binding.tenantId());
        var uses = uses(connection); // No grant, selection, status or page filter on the candidate set.
        probe.metadata(profiles);
        check(firstEpoch > 0 && head.epoch() == firstEpoch && head.count() == expected.size()
                && uses.size() == expected.size());
        // The guard also checks the exact set, purposes and visibility before invoking Ratings.
        for (var use : uses) {
            var approval = use.approvedVersion();
            var member = expected.get(approval.jobId());
            check(member != null && approval.equals(approvalOf(member)));
        }
        var authority = new Authority(sessions, List.of(current.mapping()), profiles, current.self(), uses);
        return new Snapshot<>(serial, head.utc(), true, authority, expected, new Ratings() {
            private boolean consumed;
            @Override public Map<Long, Integer> read(Profile owned) throws SQLException {
                check(Thread.currentThread() == owner && !closed && !consumed && active == connection);
                consumed = true;
                Map<Long, Integer> result;
                try {
                    check(one(profiles).equals(owned) && owned.id() == binding.profileId()
                            && owned.ownerUserId() == binding.userId() && owned.tenantId() == binding.tenantId()
                            && owned.readable() && owned.revision() > 0);
                    result = ratings(connection, owned);
                } finally {
                    release(); // Do not keep a transaction open across ranking.
                }
                ready = true;
                return result;
            }
        });
    }

    private List<Registration> registrations(Connection c, TokenRef ref) throws SQLException {
        return query(c, """
                SELECT issuer,token_ref,external_subject,client_ref,issued_utc,nbf_utc,expires_utc,
                       session_ref,owner_id,tenant_id,member_gen,auth_gen,profile_id,consent_rev,policy_rev,
                       flow_kind,purpose_kind,active_flag,from_utc,until_utc
                FROM m1d_registration WHERE case_id=? AND issuer=? AND token_ref=?
                """, r -> new Registration(new TokenRef(subject(r), r.getString("client_ref"),
                        r.getString("token_ref"), utc(r,"issued_utc"), utc(r,"nbf_utc"), utc(r,"expires_utc")),
                        r.getString("session_ref"), binding(r), Flow.valueOf(r.getString("flow_kind")),
                        Purpose.valueOf(r.getString("purpose_kind")), r.getBoolean("active_flag"),
                        utc(r,"from_utc"), utc(r,"until_utc")), caseId, ref.subject().issuer(), ref.tokenId());
    }

    private Current current(Connection c, Subject subject) throws SQLException {
        return one(query(c, """
                SELECT issuer,external_subject,owner_id,tenant_id,member_gen,auth_gen,profile_id,
                       consent_rev,policy_rev,role_kind,enabled_flag,member_flag,
                       consent_kind,consent_ok,consent_from,consent_until,policy_kind,policy_ok,policy_from,policy_until
                FROM m1d_current WHERE case_id=? AND issuer=? AND external_subject=?
                """, r -> new Current(new Mapping(subject(r), binding(r), Role.valueOf(r.getString("role_kind")),
                        r.getBoolean("enabled_flag"), r.getBoolean("member_flag")),
                        new SelfAuthorization(binding(r), permission(r,"consent"), permission(r,"policy"))),
                caseId, subject.issuer(), subject.subject()));
    }

    private List<Use> uses(Connection c) throws SQLException {
        return query(c, """
                SELECT tenant_id,job_id,source_ref,grant_ref,content_hash,release_ref,released_utc,
                       match_rights,review_ref,approved_utc,requirements_hash,
                       source_from,source_until,release_until,match_from,match_until,review_until,
                       aggregate_kind,aggregate_ok,aggregate_rev,aggregate_from,aggregate_until,
                       display_kind,display_ok,display_rev,display_from,display_until
                FROM m1d_use WHERE case_id=? ORDER BY job_id
                """, r -> {
            var approval = new Approval(r.getLong("job_id"), r.getString("source_ref"), r.getString("grant_ref"),
                    r.getString("content_hash"), r.getString("release_ref"), utc(r,"released_utc"),
                    r.getString("match_rights"), r.getString("review_ref"), utc(r,"approved_utc"),
                    r.getString("requirements_hash"));
            var aggregate = permission(r,"aggregate");
            // Carry the whole intersection through the final release check, not just SQL read time.
            var start = Stream.of(aggregate.from(), utc(r,"source_from"), approval.released(),
                    utc(r,"match_from"), approval.approved()).max(Instant::compareTo).orElseThrow();
            var end = Stream.of(aggregate.until(), utc(r,"source_until"), utc(r,"release_until"),
                    utc(r,"match_until"), utc(r,"review_until")).min(Instant::compareTo).orElseThrow();
            var effective = new Permission(aggregate.purpose(), aggregate.allowed(), aggregate.revision(), start, end);
            return new Use(r.getLong("tenant_id"), approval, effective, permission(r,"display"));
        }, caseId);
    }

    private Map<Long, Integer> ratings(Connection c, Profile p) throws SQLException {
        probe.beforeRatings();
        // Use a fixed derived table that needs no extra column grant. Referencing a missing
        // rating column directly would instead fail the column privilege check on MySQL.
        boolean inject = probe.injectUnknownColumn();
        String sql = "SELECT skill_id,skill_level"
                + (inject ? ",(SELECT const_fixture.absent_fixture_column"
                        + " FROM (SELECT 1 AS known_value) AS const_fixture)" : "")
                + " FROM m1d_rating WHERE case_id=? AND owner_id=? AND tenant_id=? AND profile_id=? AND profile_rev=?";
        var levels = new HashMap<Long, Integer>();
        try (var q = c.prepareStatement(sql)) {
            q.setInt(1, caseId);
            q.setLong(2, p.ownerUserId());
            q.setLong(3, p.tenantId());
            q.setLong(4, p.id());
            q.setLong(5, p.revision());
            probe.executing();
            try (var rows = q.executeQuery()) {
                while (rows.next()) check(levels.put(rows.getLong(1), rows.getInt(2)) == null);
            } catch (SQLException failure) {
                if (inject && failure.getErrorCode() == 1054 && "42S22".equals(failure.getSQLState())) {
                    probe.unknownColumn();
                }
                throw failure;
            }
        }
        probe.afterRatings();
        return Map.copyOf(levels);
    }

    private void release() throws SQLException {
        var connection = active;
        active = null;
        if (connection == null) return;
        try (connection) {
            probe.beforeRollback();
            connection.rollback();
            probe.rolledBack();
        } finally {
            probe.disconnected(); // Also on injected rollback failure; no successful result on any cleanup error.
        }
    }

    @Override public void close() throws SQLException {
        check(Thread.currentThread() == owner);
        closed = true;
        release();
    }

    private static Subject subject(ResultSet r) throws SQLException {
        return new Subject(r.getString("issuer"), r.getString("external_subject"));
    }

    private static Binding binding(ResultSet r) throws SQLException {
        return new Binding(r.getLong("owner_id"), r.getLong("tenant_id"), r.getLong("member_gen"),
                r.getLong("auth_gen"), r.getLong("profile_id"), r.getLong("consent_rev"), r.getLong("policy_rev"));
    }

    private static Permission permission(ResultSet r, String part) throws SQLException {
        return new Permission(Purpose.valueOf(r.getString(part+"_kind")), r.getBoolean(part+"_ok"),
                r.getLong(part+"_rev"), utc(r,part+"_from"), utc(r,part+"_until"));
    }

    private static Instant utc(ResultSet r, String name) throws SQLException {
        return r.getObject(name, LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }

    @FunctionalInterface
    private interface Read<T> { T get(ResultSet row) throws SQLException; }

    private static <T> List<T> query(Connection c, String sql, Read<T> read, Object... args) throws SQLException {
        try (var s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            var result = new ArrayList<T>();
            try (var rows = s.executeQuery()) {
                while (rows.next()) result.add(read.get(rows));
            }
            return List.copyOf(result);
        }
    }

    private static <T> T one(List<T> rows) throws SQLException {
        check(rows.size() == 1);
        return rows.getFirst();
    }

    private static void check(boolean accepted) throws SQLException {
        if (!accepted) throw new SQLException("fixture unavailable");
    }
}
