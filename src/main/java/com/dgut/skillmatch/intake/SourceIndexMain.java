package com.dgut.skillmatch.intake;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline bibliography. No HTTP client, job publication, application or recommendation path. */
public final class SourceIndexMain {
    private static final String DB = "skillmatch_sources";
    private static final Set<String> FIELDS = Set.of("url","source","title","sector","kind",
            "checked_at","status","location","deadline","note");
    // Reviewed names only. This is not an assertion of reuse rights, nor a network fetch policy.
    private static final Set<String> HOSTS = Set.of(
            "about.zhipin.com", "career.huawei.com", "careers.dji.com", "careers.tencent.com",
            "data.beijing.gov.cn", "dfem.dongfang.com", "ggfw.hrss.gd.gov.cn", "gxq.huaibei.gov.cn",
            "job-boards.greenhouse.io", "job.chinatelecom.com.cn", "jobs.anywit.com",
            "jobs.smartrecruiters.com", "nvidia.wd5.myworkdayjobs.com", "pudutech.zhiye.com",
            "rst.hunan.gov.cn", "special.zhaopin.com", "talent.baidu.com", "wejob.chinatelecom.com.cn",
            "www.beijing.gov.cn", "www.cfid.cn", "www.crrcgc.cc", "www.gl.gov.cn", "www.shixiseng.com",
            "www.unitree.com", "www.xuanzhou.gov.cn", "zhaopin.sinomach.com.cn", "zhaopin.ubtrobot.com",
            "example.org"); // Reserved fixture host for offline validation only.
    private static final Pattern CONTACT = Pattern.compile(
            "(?i)[<>@￥¥$\\p{Cc}\\p{Cf}]|https?://|www\\.|微信|电话|联系人|邮箱|月薪|年薪|\\d(?:[ ()-]*\\d){9}");
    public record Link(String url, String source, String title, String kind, String sector, Instant checked,
                String status, String location, LocalDate deadline, String note) { }

    // Immutable, public citations. An old edition may be read, never re-indexed as a new observation.
    private static final Instant OBSERVED = Instant.parse("2026-12-16T01:49:42Z");
    private static final String DIGEST = "442291bb4f579d89a735d9bc0305e238ac8451328dd005c4927910203c579bed";
    private static final Pattern JIACHEN = Pattern.compile("https://weloveinterns[.]org/positions/#[A-Z]{1,2}[0-9]{1,4}");

    public static List<Link> archivedReferences() throws IOException {
        try (var stream = SourceIndexMain.class.getResourceAsStream("/intake/jiachen-references.json")) {
            if (stream == null) throw new IOException("Reference file missing");
            byte[] bytes = stream.readNBytes(512 * 1024 + 1);
            if (!DIGEST.equals(IntakeAdapter.sha256(bytes))) throw new IOException("Reference digest mismatch");
            var entries = parse(bytes, OBSERVED);
            require(entries.stream().allMatch(e -> e.checked.equals(OBSERVED) && JIACHEN.matcher(e.url).matches()
                    && e.location != null && e.note != null && e.status.equals("UNKNOWN")));
            return entries;
        }
    }

    public static void main(String[] args) {
        int code = run(args, System.getenv());
        if (code != 0) System.exit(code);
    }

    static int run(String[] args, Map<String,String> env) {
        try {
            if (args.length == 1 && "--summary".equals(args[0])) {
                try (var c=connection(env,true)) {
                    System.out.println(IntakeAdapter.JSON.writeValueAsString(summary(c)));
                }
                return 0;
            }
            if (args.length == 2 && "--list".equals(args[0])) {
                require(Set.of("ALL","INTERNET","ROBOTICS","MANUFACTURING","MULTI").contains(args[1]));
                try (var c=connection(env,true)) {
                    var result = list(c,args[1]);
                    System.out.println(IntakeAdapter.JSON.writeValueAsString(result));
                }
                return 0;
            }
            require(args.length == 2 && Set.of("--check","--index").contains(args[0]));
            byte[] input = IntakeMain.file(args[1], 512 * 1024);
            String pin = IntakeAdapter.sha256(input);
            var entries = parse(input, Instant.now());
            var receipt = new TreeMap<String,Object>();
            receipt.put("scope", "REFERENCE_ONLY");
            receipt.put("sha256",pin);
            receipt.put("uniqueLinks",entries.size());
            receipt.put("byKind", entries.stream().collect(java.util.stream.Collectors.groupingBy(
                    Link::kind, TreeMap::new, java.util.stream.Collectors.counting())));
            if ("--index".equals(args[0])) {
                require(pin.equals(env.get("SKILLMATCH_SOURCES_PIN")));
                require(entries.stream().noneMatch(e -> URI.create(e.url).getHost().equals("example.org")));
                try (var c=connection(env,false)) {
                    receipt.put("observationsAdded", index(c,entries));
                }
            }
            System.out.println(IntakeAdapter.JSON.writeValueAsString(receipt));
            return 0;
        } catch (IOException | RuntimeException ex) {
            System.err.println("Invalid source index input, pin or settings. No remote data requested.");
            return 2;
        } catch (SQLException ex) {
            System.err.println("Check source receipts before retrying: transaction not confirmed.");
            return 1;
        }
    }

    private static Connection connection(Map<String,String> env, boolean reader) throws SQLException {
        String port = env.getOrDefault("SKILLMATCH_SOURCES_DB_PORT", "3307");
        String password = env.getOrDefault(reader ? "SKILLMATCH_SOURCES_READER_PASSWORD" :
                "SKILLMATCH_SOURCES_DB_PASSWORD", "");
        require(!password.isBlank() && port.matches("[1-9][0-9]{3,4}")
                && Integer.parseInt(port)>=1024 && Integer.parseInt(port)<=65535);
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + DB
                + "?sslMode=REQUIRED&connectionTimeZone=UTC&characterEncoding=UTF-8"
                + "&connectTimeout=3000&socketTimeout=8000";
        return DriverManager.getConnection(url, reader ? "sm_sources_reader" : DB,password);
    }

    /** Counts the latest observation per link, independent of the 200-row detail limit. */
    static Map<String,Object> summary(Connection c) throws SQLException {
        var groups = new ArrayList<Map<String,Object>>();
        long total = 0;
        try (var query = c.prepareStatement("""
                SELECT reference_kind,sector,timing,COUNT(*) AS n FROM source_index
                GROUP BY reference_kind,sector,timing ORDER BY reference_kind,sector,timing
                """)) {
            query.setQueryTimeout(5);
            try (var r = query.executeQuery()) {
                while (r.next()) {
                    long n = r.getLong("n");
                    groups.add(Map.of("kind",r.getString("reference_kind"),"sector",r.getString("sector"),
                            "timing",r.getString("timing"),"count",n));
                    total += n;
                }
            }
        }
        return Map.of("scope","REFERENCE_ONLY","uniqueLinks",total,"groups",groups);
    }

    static Map<String,Object> list(Connection c,String sector) throws SQLException {
        var rows = new ArrayList<Map<String,String>>();
        try (var query = c.prepareStatement("""
                SELECT source_url AS url, publisher AS source, reference_label AS title,
                       reference_kind AS kind, sector, location_hint AS location,
                       DATE_FORMAT(checked_utc,'%Y-%m-%dT%H:%i:%s.%fZ') AS checked_at,
                       observed_status AS status, deadline_cn AS deadline, check_note AS note, timing
                FROM source_index WHERE (? = 'ALL' OR sector = ?)
                ORDER BY checked_utc DESC,source_url LIMIT 201
                """)) {
            query.setString(1,sector);
            query.setString(2,sector);
            query.setQueryTimeout(3);
            try (var result = query.executeQuery()) {
                var meta=result.getMetaData();
                while (result.next()) {
                    var row = new LinkedHashMap<String,String>();
                    for (int i=1;i<=meta.getColumnCount();i++) row.put(meta.getColumnLabel(i),result.getString(i));
                    rows.add(row);
                }
            }
        }
        return Map.of("scope","REFERENCE_ONLY","truncated",rows.size()>200,
                "references", rows.subList(0,Math.min(rows.size(),200)));
    }

    static List<Link> parse(byte[] bytes, Instant now) throws IOException {
        var root = IntakeAdapter.JSON.readTree(bytes);
        require(root.isArray() && !root.isEmpty() && root.size() <= 200);
        var unique = new TreeMap<String,Link>();
        for (var row:root) {
            require(row.isObject());
            row.fieldNames().forEachRemaining(f -> require(FIELDS.contains(f)));
            String url = normalize(text(row,"url"));
            String kind = text(row,"kind"), sector = text(row,"sector"), status = text(row,"status");
            require(Set.of("CHANNEL","CAMPAIGN","POSITION").contains(kind)
                    && Set.of("INTERNET","ROBOTICS","MANUFACTURING","MULTI").contains(sector)
                    && Set.of("OPEN","CLOSED","UNKNOWN","RESTRICTED").contains(status));
            var checked = Instant.parse(text(row,"checked_at"));
            require(!checked.isAfter(now) && !checked.isBefore(now.minus(Duration.ofHours(72)))
                    && checked.equals(checked.truncatedTo(ChronoUnit.MICROS)));
            var deadline = row.path("deadline").isNull() || !row.has("deadline") ? null
                    : LocalDate.parse(text(row,"deadline"));
            var note = label(row,"note",120,true);
            if (JIACHEN.matcher(url).matches()) {
                // The directory publishes named anchors but no dated application windows.
                require("POSITION".equals(kind) && !"OPEN".equals(status) && deadline == null);
            }
            if ("OPEN".equals(status)) {
                require(!"CHANNEL".equals(kind) && note != null && deadline != null
                        && deadline.isAfter(LocalDate.ofInstant(checked,ZoneOffset.ofHours(8))));
            }
            Link entry = new Link(url,label(row,"source",100,false),label(row,"title",120,false),
                    kind,sector,checked,status,label(row,"location",100,true),deadline,note);
            Link existing = unique.putIfAbsent(url,entry);
            require(existing == null || existing.equals(entry));
        }
        return List.copyOf(unique.values());
    }

    /** Preserve hash routes and query order. Do not collapse different job IDs on a single SPA path. */
    static String normalize(String value) {
        // Only literal first-party vacancy anchors, not arbitrary paths, redirects or queries.
        if (JIACHEN.matcher(value).matches()) return value;
        URI uri = URI.create(value).normalize();
        String host = uri.getHost();
        require("https".equalsIgnoreCase(uri.getScheme()) && host != null && uri.getUserInfo()==null
                && (uri.getPort()==-1 || uri.getPort()==443) && HOSTS.contains(host.toLowerCase(Locale.ROOT)));
        String path = uri.getRawPath().isEmpty()?"/":uri.getRawPath();
        String result = "https://" + host.toLowerCase(Locale.ROOT) + path
                + (uri.getRawQuery()==null?"":"?"+uri.getRawQuery())
                + (uri.getRawFragment()==null?"":"#"+uri.getRawFragment());
        result = URI.create(result).toASCIIString();
        String decoded = URLDecoder.decode(result,UTF_8);
        require(result.length() <= 768 && !decoded.contains("@") && !decoded.contains("%")
                && decoded.codePoints().noneMatch(Character::isISOControl)
                && !Pattern.compile("(?i)[?&#;](?:utm_[^=]*|token|code|access_token|password|session|"
                    + "jsessionid|email|tel|mobile|phone|auth|signature|referrer|tracking_id)=").matcher(decoded).find());
        return result;
    }

    private static String text(JsonNode n, String name) {
        require(n.path(name).isTextual() && !n.get(name).textValue().isBlank());
        return n.get(name).textValue();
    }

    private static String label(JsonNode n,String key,int max,boolean optional) {
        if (optional && !n.hasNonNull(key)) return null;
        String v = text(n,key).strip();
        require(v.length() <= max && !CONTACT.matcher(v).find());
        return v;
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("REFERENCE");
    }

    static int index(Connection c, List<Link> entries) throws SQLException {
        if (!c.getAutoCommit()) throw new SQLException("Dedicated connection required");
        c.setAutoCommit(false);
        int added = 0;
        try (var insert = c.prepareStatement("""
                    INSERT INTO source_observation(link_sha256,checked_utc,evidence_sha256,source_url,
                        publisher,reference_label,reference_kind,sector,observed_status,location_hint,
                        deadline_cn,check_note) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """);
             var prior = c.prepareStatement("""
                    SELECT evidence_sha256 FROM source_observation WHERE link_sha256=? AND checked_utc=?
                    """)) {
            for (var e:entries) {
                var hash = IntakeAdapter.sha256(e.url.getBytes(UTF_8));
                var time = LocalDateTime.ofInstant(e.checked,ZoneOffset.UTC);
                Object[] fields = {e.url,e.source,e.title,e.kind,e.sector,e.status,e.location,e.deadline,e.note};
                StringBuilder record = new StringBuilder();
                for (var field:fields) {
                    String value = field == null ? "" : field.toString();
                    record.append(value.length()).append(':').append(value);
                }
                var digest = IntakeAdapter.sha256(record.toString().getBytes(UTF_8));
                insert.setString(1,hash);
                insert.setObject(2,time);
                insert.setString(3,digest);
                for (int i=0;i<fields.length;i++) insert.setObject(i+4,fields[i]);
                try {
                    added += insert.executeUpdate();
                } catch (SQLException ex) {
                    if (ex.getErrorCode()!=1062) throw ex;
                    prior.setString(1,hash);
                    prior.setObject(2,time);
                    try (var results=prior.executeQuery()) {
                        if (!results.next() || !digest.equals(results.getString(1))) throw ex;
                    }
                }
            }
            c.commit();
            return added;
        } catch (SQLException | RuntimeException ex) {
            c.rollback();
            throw ex;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private SourceIndexMain() { }
}
