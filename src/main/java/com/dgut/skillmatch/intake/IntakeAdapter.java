package com.dgut.skillmatch.intake;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Official board metadata only. No job description HTML, contacts, applications or credentials. */
final class IntakeAdapter {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int MAX_JOBS = 2_000;
    static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(32).maxStringLength(256 * 1024).maxNumberLength(32).build());
    }
    private static final Pattern UNSAFE = Pattern.compile(
            "(?i)[<>@\\p{Cf}\\p{Cc}\\p{Cs}]|(?:https?://|www\\.|微信|加群|保证金|培训贷|缴费|日赚|刷单|返利|\\d(?:[ .()-]*\\d){6})");
    private static final Set<String> PLACEHOLDERS = Set.of(
            "未知", "待定", "暂无", "未提供", "不限", "null", "n/a", "unknown", "tbd", "not provided");
    private static final Pattern SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern ASHBY_ID = Pattern.compile(
            "[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");

    enum Provider { GREENHOUSE, ASHBY }

    record Board(Provider provider, String board, String employer) {
        Board {
            if (provider == null || board == null || !board.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}")) {
                throw new IllegalArgumentException("BOARD");
            }
            employer = clean(employer);
        }
        String key() {
            return provider.name() + ":" + board.toLowerCase(Locale.ROOT);
        }
        URI endpoint() {
            return URI.create(switch (provider) {
                case GREENHOUSE -> "https://boards-api.greenhouse.io/v1/boards/" + board + "/jobs";
                case ASHBY -> "https://api.ashbyhq.com/posting-api/job-board/" + board;
            });
        }
    }

    record Job(String externalId, String title, String location, String sourceUrl,
               Instant reportedAt, String fingerprint) { }

    record Snapshot(int received, List<Job> accepted, Map<String, Integer> rejected, String digest) {
        Snapshot {
            accepted = List.copyOf(accepted);
            rejected = Map.copyOf(rejected);
            if (received != accepted.size() + rejected.values().stream().mapToInt(Integer::intValue).sum()) {
                throw new IllegalArgumentException("COUNTS");
            }
        }
    }

    static Snapshot parse(Board board, byte[] bytes, Instant now) throws IOException {
        if (bytes.length > MAX_BYTES) throw new IOException("LIMIT");
        JsonNode root = JSON.readTree(bytes);
        if (root == null || !root.isObject()) throw new IOException("INCOMPLETE");
        JsonNode rows = root.path("jobs");
        if (!rows.isArray() || rows.size() > MAX_JOBS || !completeEnvelope(root)
                || (root.has("meta") && !completeEnvelope(root.get("meta")))) {
            throw new IOException("INCOMPLETE");
        }
        if (board.provider() == Provider.GREENHOUSE) {
            var total = root.path("meta").path("total");
            if (!total.isIntegralNumber() || !total.canConvertToInt() || total.intValue() != rows.size()) {
                throw new IOException("INCOMPLETE");
            }
        } else if (!"1".equals(root.path("apiVersion").textValue())) {
            throw new IOException("VERSION");
        }
        var jobs = new LinkedHashMap<String, Job>();
        var rejected = new TreeMap<String, Integer>();
        var blocked = new HashSet<String>();
        for (JsonNode item : rows) {
            Job job;
            try {
                job = parseJob(board, item, now);
            } catch (IllegalArgumentException invalid) {
                rejected.merge(invalid.getMessage(), 1, Integer::sum);
                String key = recognizableId(board, item);
                if (key != null) {
                    blocked.add(key);
                    if (jobs.remove(key) != null) rejected.merge("CONFLICTING_ID", 1, Integer::sum);
                }
                continue;
            }
            // A withdrawn/invalid duplicate must never be rescued by a listed copy in the same feed.
            if (blocked.contains(job.externalId())) {
                rejected.merge("CONFLICTING_ID", 1, Integer::sum);
                continue;
            }
            Job existing = jobs.putIfAbsent(job.externalId(), job);
            if (existing != null) {
                if (!existing.equals(job)) throw new IOException("CONFLICTING_IDS");
                rejected.merge("DUPLICATE_ID", 1, Integer::sum);
            }
        }
        return new Snapshot(rows.size(), List.copyOf(jobs.values()), rejected, sha256(bytes));
    }

    // An incomplete or ambiguous empty page must not supersede yesterday's valid review queue.
    // Cursor absence/null and a JSON boolean false are the only explicit terminal signals accepted.
    private static boolean completeEnvelope(JsonNode envelope) {
        if (!envelope.isObject() || envelope.has("error") || envelope.has("errors")
                || envelope.hasNonNull("next") || envelope.hasNonNull("nextPage")
                || envelope.hasNonNull("nextCursor") || envelope.hasNonNull("continuationToken")) {
            return false;
        }
        return absentOrFalse(envelope.get("hasMore")) && absentOrFalse(envelope.get("partial"));
    }

    private static boolean absentOrFalse(JsonNode marker) {
        return marker == null || (marker.isBoolean() && !marker.booleanValue());
    }

    private static String recognizableId(Board board, JsonNode row) {
        if (board.provider() == Provider.GREENHOUSE) {
            var jobId = row.path("id");
            return jobId.isIntegralNumber() && jobId.canConvertToLong() && jobId.longValue() > 0
                    ? Long.toString(jobId.longValue()) : null;
        }
        String url = row.path("jobUrl").textValue();
        String prefix = "https://jobs.ashbyhq.com/" + board.board() + "/";
        if (url == null || !url.startsWith(prefix)) return null;
        String id = url.substring(prefix.length());
        return ASHBY_ID.matcher(id).matches() ? id.toLowerCase(Locale.ROOT) : null;
    }

    private static Job parseJob(Board board, JsonNode row, Instant now) {
        String id = recognizableId(board, row);
        String url;
        String timestamp;
        String location;
        if (board.provider() == Provider.GREENHOUSE) {
            if (id == null) throw new IllegalArgumentException("ID");
            url = row.path("absolute_url").textValue();
            String path = "/" + board.board() + "/jobs/" + id;
            if (!(("https://job-boards.greenhouse.io" + path).equals(url)
                    || ("https://boards.greenhouse.io" + path).equals(url))) {
                throw new IllegalArgumentException("LINK");
            }
            timestamp = row.path("updated_at").textValue();
            location = row.path("location").path("name").textValue();
        } else {
            if (!row.path("isListed").isBoolean() || !row.path("isListed").booleanValue()) {
                throw new IllegalArgumentException("UNLISTED");
            }
            url = row.path("jobUrl").textValue();
            if (id == null) throw new IllegalArgumentException("LINK");
            timestamp = row.path("publishedAt").textValue();
            location = row.path("location").textValue();
        }
        Instant reported;
        try {
            reported = OffsetDateTime.parse(timestamp == null ? "" : timestamp).toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("TIME");
        }
        if (reported.isAfter(now)) throw new IllegalArgumentException("FUTURE");
        if (reported.isBefore(now.minus(Duration.ofDays(90)))) throw new IllegalArgumentException("STALE");
        String title = clean(row.path("title").textValue());
        location = clean(location);
        String fingerprint = String.join("\n", board.employer(), title, location).toLowerCase(Locale.ROOT);
        return new Job(id, title, location, url, reported, sha256(fingerprint.getBytes(StandardCharsets.UTF_8)));
    }

    static String clean(String value) {
        if (value == null || value.length() > 512) throw new IllegalArgumentException("METADATA");
        String s = SPACE.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).replaceAll(" ").strip();
        if (s.length() > 120 || s.codePointCount(0, s.length()) < 2 || UNSAFE.matcher(s).find()
                || PLACEHOLDERS.contains(s.toLowerCase(Locale.ROOT)) || s.codePoints().noneMatch(Character::isLetter)) {
            throw new IllegalArgumentException("METADATA");
        }
        return s;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private IntakeAdapter() { }
}
