package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.graph.SkillGraph;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 匹配履历中的技能名及图谱别名，不把出现过的词当作技能等级。
 * 在完整文本上做从左至右的最长匹配，保留 Spring Boot、CI/CD、C++ 等复合名。
 * 中文叙述可以紧贴技能，标识符内部则不拆分（JavaScript 不等于 Java + C）。
 * 每张图构建一次前缀树，字典内容不是正则表达式。
 */
final class SkillMentionIndex {
    private static final class Node {
        final Map<Character, Node> next = new HashMap<>();
        Long skillId;
    }

    private final Node root = new Node();

    SkillMentionIndex(SkillGraph graph) {
        graph.skillDictionary().forEach((term, id) -> {
            String normalized = normalize(term).strip();
            if (normalized.isBlank()) {
                return;
            }
            Node node = root;
            for (int i = 0; i < normalized.length(); i++) {
                node = node.next.computeIfAbsent(normalized.charAt(i), key -> new Node());
            }
            // 全角/半角归一后可能同形异义。冲突时宁可不给分，也不靠字典遍历顺序决定。
            node.skillId = node.skillId == null || node.skillId.equals(id) ? id : -1L;
        });
    }

    Set<Long> scan(String source) {
        if (source == null || source.isBlank()) {
            return Set.of();
        }
        String text = normalize(source);
        Set<Long> result = new LinkedHashSet<>();
        for (int i = 0; i < text.length();) {
            Node node = root;
            int end = i;
            long match = -1;
            for (int j = i; j < text.length(); j++) {
                node = node.next.get(text.charAt(j));
                if (node == null) {
                    break;
                }
                if (node.skillId != null && boundary(text, i) && boundary(text, j + 1)) {
                    end = j + 1;
                    match = node.skillId;
                }
            }
            if (match != -1) {
                result.add(match);
            }
            i = Math.max(end, i + 1);
        }
        return result;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s_-]+", " ");
    }

    private static boolean boundary(String s, int offset) {
        if (offset == 0 || offset == s.length()) {
            return true;
        }
        char before = s.charAt(offset - 1);
        char after = s.charAt(offset);
        if (identifier(before) && identifier(after)) {
            return false;
        }
        // 不把 C++ / C# 截短为 C；单个 + 也常作技能间的分隔符。
        if (identifier(before) && (after == '#' || after == '+' && offset + 1 < s.length()
                && s.charAt(offset + 1) == '+')) {
            return false;
        }
        // 不在 Node.js 的句点两侧切词。句末句点不受影响。
        return !(after == '.' && identifier(before) && offset + 1 < s.length()
                    && identifier(s.charAt(offset + 1)))
                && !(before == '.' && identifier(after) && offset > 1
                    && identifier(s.charAt(offset - 2)));
    }

    private static boolean identifier(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }
}
