package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Test-only. Input is the *unpaged* joint authorization read, never a desktop recommendation. */
final class MatchScope {
    private MatchScope() {}

    record Terms(CatalogPage.Item item, long categoryId, String category, Integer salaryMin, Integer salaryMax,
                 String education, Integer yearMin, Integer yearMax, LocalDateTime publishedUtc) {}

    // The SQL gate verifies the source, display and matching approvals, including their time windows.
    record Proof(String source, String grant, String content, String release, LocalDateTime released,
                 String matchRights, String review, LocalDateTime approved, String requirements) {}

    record Head(Terms terms, Proof proof) {}
    record Skill(JobSkill jobSkill, String status) {}
    record Member(Head head, Opening opening, List<JobMajor> majors) {
        Member {
            majors = List.copyOf(majors);
        }
    }
    record Snapshot(LocalDateTime utc, Map<Long, Member> members) {
        Snapshot {
            members = Map.copyOf(members);
        }
    }
    interface Read {
        Snapshot fetch() throws SQLException;
    }

    static List<Assessment> rank(Map<Long, Integer> synthetic, Read read) throws SQLException {
        Map<Long, Integer> levels = Map.copyOf(synthetic);
        Snapshot before = read.fetch();
        List<Opening> eligible = before.members.values().stream().map(Member::opening).toList();
        List<Assessment> result = EvidenceRanker.rank(levels, eligible);
        // Even removing one job can invalidate every IDF. Never salvage rows by deleting an ID.
        Snapshot after = read.fetch();
        if (!after.utc.isAfter(before.utc) || !before.members.equals(after.members)) {
            throw new SQLException("M1A_CHANGED", "40001");
        }
        return result;
    }

    static Snapshot freeze(LocalDateTime utc, long expectedRows, List<Head> heads,
                           List<Skill> skills, List<JobMajor> majors) throws SQLException {
        check(utc != null && expectedRows == (long) heads.size() + skills.size() + majors.size());
        Map<Long, Head> byId = new HashMap<>();
        for (Head head : heads) {
            check(byId.put(head.terms.item.id(), head) == null);
        }
        // Partition both child relations independently: a 2 x 2 job has four child rows, not four pairs.
        Map<Long, TreeMap<Long, Skill>> bySkill = new HashMap<>();
        for (Skill skill : skills) {
            JobSkill s = skill.jobSkill;
            check(byId.containsKey(s.jobId()) && s.skillId() > 0 && s.importance() != null
                    && s.minLevel() >= 1 && s.minLevel() <= 5 && s.weight() != null
                    && s.weight().compareTo(BigDecimal.ONE) >= 0 && s.weight().compareTo(BigDecimal.valueOf(3)) <= 0);
            check("ACTIVE".equals(skill.status) || "DISABLED".equals(skill.status));
            BigDecimal exact;
            try {
                exact = s.weight().setScale(1); // DECIMAL(3,1); no rounding
            } catch (ArithmeticException e) {
                throw new SQLException("M1A_WEIGHT", e);
            }
            JobSkill row = new JobSkill(s.jobId(), s.skillId(), s.skillName(), s.importance(), s.minLevel(), exact);
            check(bySkill.computeIfAbsent(s.jobId(), id -> new TreeMap<>())
                    .put(s.skillId(), new Skill(row, skill.status)) == null);
        }
        Map<Long, TreeMap<Long, JobMajor>> byMajor = new HashMap<>();
        for (JobMajor m : majors) {
            check(byId.containsKey(m.jobId()) && m.majorId() > 0 && m.requirementType() != null);
            check(byMajor.computeIfAbsent(m.jobId(), id -> new TreeMap<>()).put(m.majorId(), m) == null);
        }
        Map<Long, Member> matches = new HashMap<>();
        for (Head h : heads) {
            var item = h.terms.item;
            var requirements = List.copyOf(bySkill.getOrDefault(item.id(), new TreeMap<>()).values());
            var fields = List.copyOf(byMajor.getOrDefault(item.id(), new TreeMap<>()).values());
            // Never replace the reviewed digest with whatever happened to be read just now.
            if (!digest(h, requirements, fields).equals(h.proof.requirements)
                    || requirements.stream().anyMatch(s -> !"ACTIVE".equals(s.status))) continue;
            Opening opening = new Opening(item.id(), item.title(), item.companyName(),
                    requirements.stream().map(Skill::jobSkill).toList());
            matches.put(item.id(), new Member(h, opening, fields));
        }
        return new Snapshot(utc, matches);
    }

    static void check(boolean ok) throws SQLException {
        if (!ok) throw new SQLException("M1A_INCOMPLETE");
    }

    private static String digest(Head head, List<Skill> skills, List<JobMajor> majors) throws SQLException {
        Terms t = head.terms;
        var item = t.item;
        Proof p = head.proof;
        check(t.categoryId > 0 && t.publishedUtc != null && p.released != null && p.approved != null);
        check(p.source != null && p.grant != null && p.grant.matches("[0-9A-F]{32}")
                && p.content != null && p.content.matches("[0-9a-f]{64}")
                && p.requirements != null && p.requirements.matches("[0-9a-f]{64}"));
        Wire wire = new Wire();
        wire.fields("m1a-v1", p.source, p.grant, item.id(), item.title(), item.companyName(), item.city(),
                item.employmentType().name(), item.workMode().name(), t.categoryId, t.category);
        wire.optional(t.salaryMin, t.salaryMax);
        wire.fields(t.education);
        wire.optional(t.yearMin, t.yearMax);
        wire.fields(t.publishedUtc.toInstant(ZoneOffset.UTC).toString(), "skills", skills.size());
        for (Skill skill : skills) {
            JobSkill s = skill.jobSkill;
            wire.fields(s.jobId(), s.skillId(), s.skillName(), skill.status, s.importance().name(),
                    s.minLevel(), s.weight());
        }
        wire.fields("majors", majors.size());
        for (JobMajor m : majors) {
            wire.fields(m.jobId(), m.majorId(), m.majorName(), m.majorCategory(), m.requirementType().name());
        }
        return HexFormat.of().formatHex(wire.sha.digest());
    }

    // A type byte + signed 32-bit big-endian byte length + exact UTF-8 (no delimiter/locale folding).
    private static final class Wire {
        private final MessageDigest sha;

        Wire() {
            try {
                sha = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }

        void fields(Object... fields) throws SQLException {
            for (Object field : fields) {
                check(field != null);
                String value = field.toString();
                check(!value.isBlank() && StandardCharsets.UTF_8.newEncoder().canEncode(value));
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                sha.update((byte) (field instanceof String ? 's' : field instanceof BigDecimal ? 'd' : 'i'));
                sha.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                sha.update(bytes);
            }
        }

        void optional(Integer... fields) throws SQLException {
            for (Integer field : fields) {
                if (field != null) fields(field);
                else sha.update(new byte[] {'n', -1, -1, -1, -1});
            }
        }
    }
}
