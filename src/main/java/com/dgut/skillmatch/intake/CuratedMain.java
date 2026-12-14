package com.dgut.skillmatch.intake;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One pre-reviewed, minimal metadata file. No outbound HTTP, no seed database, no publication.
 * Pinning binds operator review to the two exact input files; it does not establish legal rights.
 */
public final class CuratedMain {
    private static final String SCOPE = "PRIVATE_RESEARCH_ONLY";
    private static final String DB = "skillmatch_snapshot";
    private static final ZoneOffset UTC = ZoneOffset.UTC;
    record Entry(String employer, IntakeAdapter.Job job, LocalDate reported, LocalDate closes) { }
    record Capture(String source, String ref, LocalDate expires, String dataset, String license,
                   String terms, String credit, ZoneId zone, Instant observed, String pin,
                   String payload, List<Entry> entries) { }

    public static void main(String[] args) {
        int result = run(args, System.getenv());
        if (result != 0) System.exit(result);
    }

    static int run(String[] args, Map<String,String> env) {
        try {
            require(args.length == 3 && Set.of("--check", "--stage").contains(args[0]));
            var capture = parse(IntakeMain.file(args[1], 8192), IntakeMain.file(args[2], IntakeAdapter.MAX_BYTES),
                    Instant.now());
            String status = "CHECK_ONLY";
            if ("--stage".equals(args[0])) {
                require(capture.pin.equals(env.get("SKILLMATCH_SNAPSHOT_PIN")));
                var password = env.getOrDefault("SKILLMATCH_SNAPSHOT_DB_PASSWORD", "");
                String port = env.getOrDefault("SKILLMATCH_SNAPSHOT_DB_PORT", "3307");
                require(!password.isBlank() && port.matches("[1-9][0-9]{3,4}")
                        && Integer.parseInt(port) >= 1024 && Integer.parseInt(port) <= 65535);
                String url = "jdbc:mysql://127.0.0.1:" + port + "/" + DB
                        + "?sslMode=REQUIRED&connectionTimeZone=UTC&characterEncoding=UTF-8"
                        + "&connectTimeout=3000&socketTimeout=8000";
                try (var c = DriverManager.getConnection(url, DB, password)) {
                    status = stage(c, capture);
                }
            }
            System.out.println(IntakeAdapter.JSON.writeValueAsString(Map.of("status", status,
                    "source", capture.source, "scope", SCOPE, "checked", capture.entries.size(),
                    "payloadSha256", capture.payload, "manifestSha256", capture.pin)));
            return 0;
        } catch (SQLException ex) {
            System.err.println("Snapshot transaction not confirmed. Check the receipt before retrying.");
            return 1;
        } catch (IOException | RuntimeException ex) {
            System.err.println("Invalid snapshot, operator approval, arguments or settings. No fallback to live feed.");
            return 2;
        }
    }

    static Capture parse(byte[] manifest, byte[] payload, Instant now) throws IOException {
        var m = IntakeAdapter.JSON.readTree(manifest);
        require(m.isObject() && m.size() == 11 && SCOPE.equals(string(m, "scope")));
        String source = string(m, "sourceId"), ref = string(m, "approvalRef");
        String credit = string(m, "attribution"), license = string(m, "licenseId");
        String dataset = url(string(m,"datasetUrl")), terms = url(string(m,"licenseUrl"));
        String prefix = url(string(m,"itemPrefix"));
        require(prefix.endsWith("/") && source.matches("[a-z0-9][a-z0-9_-]{1,17}")
                && ref.matches("[A-Za-z0-9][A-Za-z0-9.-]{2,79}")
                && license.matches("[A-Za-z0-9][A-Za-z0-9./_-]{1,63}")
                && credit.length() >= 10 && credit.length() <= 512
                && credit.codePoints().noneMatch(x -> Character.isISOControl(x) || Character.getType(x) == Character.FORMAT)
                && !credit.contains("@") && !credit.contains("<") && !credit.contains(">"));
        LocalDate expires = LocalDate.parse(string(m, "approvedThrough")), today = LocalDate.ofInstant(now, UTC);
        require(!expires.isBefore(today) && !expires.isAfter(today.plusDays(90)));
        var zone = ZoneId.of(string(m,"sourceZone"));
        require(zone.getId().length() <= 64 && ZoneId.getAvailableZoneIds().contains(zone.getId()));
        String digest = IntakeAdapter.sha256(payload);
        require(digest.equals(string(m, "payloadSha256")));
        var root = IntakeAdapter.JSON.readTree(payload);
        var rows = root.path("jobs");
        require(root.isObject() && root.size() == 2 && rows.isArray() && !rows.isEmpty() && rows.size() <= 100);
        var observed = Instant.parse(string(root, "observedAt"));
        require(!observed.isAfter(now) && !observed.isBefore(now.minus(Duration.ofHours(36))));
        var ids = new HashSet<String>();
        var entries = new ArrayList<Entry>();
        var asOf = LocalDate.ofInstant(observed, zone);
        for (var row : rows) {
            require(row.isObject() && row.size() == 7 && row.has("closesAt"));
            String id = string(row,"id"), link = string(row,"url");
            require(id.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,79}") && ids.add(id)
                    && link.length() <= 384 && link.equals(prefix + id));
            String title = IntakeAdapter.clean(string(row,"title"));
            String location = IntakeAdapter.clean(string(row,"location"));
            String employer = IntakeAdapter.clean(string(row,"employer"));
            LocalDate day = LocalDate.parse(string(row,"reportedAt"));
            LocalDate until = row.get("closesAt").isNull() ? null : LocalDate.parse(string(row,"closesAt"));
            require(!day.isAfter(asOf) && !day.isBefore(asOf.minusDays(90))
                    && (until == null || (!until.isBefore(day) && !until.isAfter(day.plusYears(1)))));
            String fingerprint = String.join("\n",employer,title,location).toLowerCase(Locale.ROOT);
            var job = new IntakeAdapter.Job(id,title,location,link,day.atStartOfDay(zone).toInstant(),
                    IntakeAdapter.sha256(fingerprint.getBytes(UTF_8)));
            entries.add(new Entry(employer, job, day, until));
        }
        return new Capture(source, ref, expires, dataset, license, terms, credit, zone, observed,
                IntakeAdapter.sha256(manifest), digest, List.copyOf(entries));
    }

    private static String string(JsonNode n, String name) {
        require(n.path(name).isTextual() && !n.get(name).textValue().isBlank());
        return n.get(name).textValue();
    }

    private static String url(String s) {
        var u = URI.create(s);
        require(s.length() <= 384 && s.equals(u.toASCIIString()) && s.equals(u.normalize().toString())
                && "https".equals(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null
                && u.getPort() == -1 && u.getRawQuery() == null && u.getRawFragment() == null
                && !s.contains("%"));
        return s;
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("SNAPSHOT");
    }

    static String stage(Connection c, Capture b) throws SQLException {
        if (!c.getAutoCommit()) throw new SQLException("DEDICATED_CONNECTION_REQUIRED");
        c.setAutoCommit(false);
        try {
            try (var a = c.prepareStatement("""
                    INSERT INTO snapshot_rights(payload_sha256,manifest_sha256,source_id,approval_ref,approved_through,
                        source_observed_at,source_zone,source_dataset,license_url,license_id,attribution,scope,received_count)
                    SELECT ?,?,?,?,?,?,?,?,?,?,?,?,? WHERE UTC_DATE() <= ? AND ? BETWEEN
                        UTC_TIMESTAMP(6) - INTERVAL 36 HOUR AND UTC_TIMESTAMP(6)
                    """)) {
                a.setString(1,b.payload); a.setString(2,b.pin); a.setString(3,b.source);
                a.setString(4,b.ref); a.setObject(5,b.expires); a.setObject(6,LocalDateTime.ofInstant(b.observed,UTC));
                a.setString(7,b.zone.getId()); a.setString(8,b.dataset); a.setString(9,b.terms);
                a.setString(10,b.license); a.setString(11,b.credit); a.setString(12,SCOPE);
                a.setInt(13,b.entries.size()); a.setObject(14,b.expires);
                a.setObject(15,LocalDateTime.ofInstant(b.observed,UTC));
                if (a.executeUpdate()!=1) throw new SQLException("EXPIRED");
            } catch (SQLException e) {
                if (e.getErrorCode()!=1062) throw e;
                c.rollback();
                try (var q = c.prepareStatement("""
                        SELECT 1 FROM snapshot_rights s WHERE payload_sha256=? AND manifest_sha256=?
                          AND approved_through >= UTC_DATE()
                          AND received_count=(SELECT COUNT(*) FROM snapshot_dates d WHERE d.payload_sha256=s.payload_sha256)
                        """)) {
                    q.setString(1,b.payload); q.setString(2,b.pin);
                    try (var rs=q.executeQuery()) { if (!rs.next()) throw e; }
                }
                c.commit();
                return "ALREADY_STAGED";
            }

            var groups = new TreeMap<String,List<Entry>>();
            for (var entry : b.entries) groups.computeIfAbsent(entry.employer,k->new ArrayList<>()).add(entry);
            for (var group : groups.entrySet()) {
                String key = "SNAPSHOT:" + b.source + ":" + IntakeAdapter.sha256(group.getKey().getBytes(UTF_8));
                long run;
                try (var q = c.prepareStatement("""
                        INSERT INTO intake_run(source_key,business_day,fetched_at,employer,approval_ref,approved_through,
                            status,payload_sha256,received_count,accepted_count,rejected_counts)
                        SELECT ?,UTC_DATE(),UTC_TIMESTAMP(6),?,?,?,'READY',?,?,?,JSON_OBJECT()
                        WHERE UTC_DATE() <= ?
                        """,Statement.RETURN_GENERATED_KEYS)) {
                    q.setString(1,key); q.setString(2,group.getKey()); q.setString(3,b.ref);
                    q.setObject(4,b.expires); q.setString(5,b.payload); q.setInt(6,group.getValue().size());
                    q.setInt(7,group.getValue().size()); q.setObject(8,b.expires);
                    if (q.executeUpdate()!=1) throw new SQLException("EXPIRED");
                    try (var ids=q.getGeneratedKeys()) {
                        if (!ids.next()) throw new SQLException("MISSING_RUN_ID");
                        run = ids.getLong(1);
                    }
                }
                IntakeWorker.insert(c,run,new IntakeAdapter.Snapshot(group.getValue().size(),
                        group.getValue().stream().map(Entry::job).toList(),Map.of(),b.payload));
                try (var insert=c.prepareStatement("""
                        INSERT INTO snapshot_dates(run_id,external_id,payload_sha256,source_report_date,
                            source_close_date,close_day_start_utc) VALUES (?,?,?,?,?,?)
                        """)) {
                    for (var j:group.getValue()) {
                        insert.setLong(1,run); insert.setString(2,j.job.externalId()); insert.setString(3,b.payload);
                        insert.setObject(4,j.reported); insert.setObject(5,j.closes);
                        insert.setObject(6,j.closes==null ? null : j.closes.atStartOfDay(b.zone).withZoneSameInstant(UTC).toLocalDateTime());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
            }
            c.commit();
            return "STAGED_RESEARCH_ONLY";
        } catch (SQLException | RuntimeException error) {
            c.rollback();
            throw error;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private CuratedMain() { }
}
