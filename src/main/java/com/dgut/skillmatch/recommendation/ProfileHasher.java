package com.dgut.skillmatch.recommendation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;

/**
 * 画像哈希:对画像的规范化串做 SHA-256,
 * 与 recommendation_runs.profile_hash 对应 ——
 * 相同哈希代表画像未变化,推荐结果可直接复用。
 */
public final class ProfileHasher {
    private ProfileHasher() {
    }

    public static String hash(StudentProfile p) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical(p).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("画像哈希计算失败", e);
        }
    }

    /** 规范化串:字段定序 + 空值约定,不含任何时间戳/自增 ID。 */
    static String canonical(StudentProfile p) {
        StringBuilder sb = new StringBuilder("profile-v1|");
        sb.append(s(p.student().studentNo())).append('|');
        sb.append(p.student().majorId() == null ? "-" : p.student().majorId()).append('|');
        sb.append(s(p.student().educationLevel().name())).append('|');
        sb.append(p.student().graduationYear() == null ? "-" : p.student().graduationYear())
                .append('|');
        sb.append(p.student().shareWithAdvisor()).append('|');
        sb.append(p.skills().stream()
                .sorted(Comparator.comparingLong(sk -> sk.skillId()))
                .map(sk -> sk.skillId() + ":" + sk.level() + ":" + s(sk.evidence()))
                .collect(Collectors.joining(",")))
                .append('|');
        sb.append(p.projects().stream()
                .map(pr -> s(pr.name()) + "/" + s(pr.role()) + "/" + s(pr.techStack())
                        + "/" + s(pr.description()))
                .collect(Collectors.joining(";")))
                .append('|');
        sb.append(p.experiences().stream()
                .map(e -> s(e.company()) + "/" + s(e.position()) + "/" + s(e.description()))
                .collect(Collectors.joining(";")))
                .append('|');
        sb.append(p.certificates().stream()
                .map(c -> s(c.name()) + "/" + s(c.issuer()) + "/" + c.obtainedDate())
                .collect(Collectors.joining(";")))
                .append('|');
        if (p.preference() == null) {
            sb.append("-");
        } else {
            var pref = p.preference();
            sb.append(pref.preferredCategoryId() == null ? "-" : pref.preferredCategoryId())
                    .append('/')
                    .append(s(pref.preferredCity()))
                    .append('/')
                    .append(pref.salaryMin() == null ? "-" : pref.salaryMin()).append('-')
                    .append(pref.salaryMax() == null ? "-" : pref.salaryMax())
                    .append('/')
                    .append(pref.employmentType() == null ? "-" : pref.employmentType().name())
                    .append('/')
                    .append(pref.remotePreference() == null ? "-" : pref.remotePreference().name())
                    .append('/')
                    .append(s(pref.notes()));
        }
        return sb.toString();
    }

    /** null/空白统一为空串,避免「null vs 空」造成哈希漂移。 */
    private static String s(String value) {
        return value == null ? "" : value.trim();
    }
}