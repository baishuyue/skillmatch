package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.RequirementType;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 经典权重引擎的技能说明；逐项摘录必须能由同次落库的明细按原顺序重现。 */
public final class ClassicSkillSynopsis {
    private static final String REQUIRED = "必需技能覆盖率 ";
    private static final String PREFERRED = ",优先技能覆盖率 ";

    private ClassicSkillSynopsis() {}

    static String format(double required, double preferred, List<Map<String, Object>> strengths,
                         List<Map<String, Object>> gaps) {
        return REQUIRED + MatchEngine.pct(required) + PREFERRED + MatchEngine.pct(preferred)
                + suffix(strengths, gaps, false);
    }

    /**
     * 同一快照的文本和明细必须完全一致，才保留逐项摘录。否则只展示原汇总与单独的技能明细：
     * 不按名称寻找“现 0”，不看当前画像或岗位，也不把图谱等其他引擎的文字当成经典格式。
     */
    public static String checkedText(String saved, List<Map<String, Object>> strengths,
                                     List<Map<String, Object>> gaps) {
        if (!saved.startsWith(REQUIRED)) return saved;
        int end = percentageEnd(saved, REQUIRED.length());
        if (end < 0) return "历史记录未保留可核对的技能覆盖率。";
        if (saved.startsWith(PREFERRED, end)) {
            int preferredEnd = percentageEnd(saved, end + PREFERRED.length());
            if (preferredEnd >= 0) end = preferredEnd;
        }
        if (end == saved.length()) return saved;
        String optional = saved.substring(end);
        for (boolean legacy : new boolean[]{false, true}) {
            if (Stream.concat(strengths.stream(), gaps.stream()).allMatch(row -> trustworthy(row, legacy))
                    && optional.equals(suffix(strengths, gaps, legacy))) {
                return saved;
            }
        }
        return saved.substring(0, end) + "。历史自评请查看技能明细；未填不等于 0 级。";
    }

    /** 只定位经典模板中的百分号，不做分数推断或从摘录提取技能。 */
    private static int percentageEnd(String saved, int start) {
        int end = digitsEnd(saved, start);
        if (end == start) return -1;
        if (end < saved.length() && saved.charAt(end) == '.') {
            int fraction = end + 1;
            end = digitsEnd(saved, fraction);
            if (end == fraction) return -1;
        }
        return end < saved.length() && saved.charAt(end) == '%' ? end + 1 : -1;
    }

    private static int digitsEnd(String s, int start) {
        int i = start;
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        return i;
    }

    private static boolean trustworthy(Map<String, Object> row, boolean legacy) {
        if (row == null || !(row.get("skill") instanceof String name) || name.isBlank()
                || !validLevel(row.get("requiredLevel"))) return false;
        if (legacy) return !row.containsKey("selfRated") && validLevel(row.get("level"));
        if (Boolean.TRUE.equals(row.get("selfRated"))) return validLevel(row.get("level"));
        return Boolean.FALSE.equals(row.get("selfRated")) && !validLevel(row.get("level"));
    }

    public static boolean validLevel(Object value) {
        if (!(value instanceof Number number)) return false;
        double level = number.doubleValue();
        return level >= 1 && level <= 5 && level == Math.rint(level);
    }

    private static String suffix(List<Map<String, Object>> strengths, List<Map<String, Object>> gaps,
                                 boolean legacy) {
        return (strengths.isEmpty() ? "" : "。优势:" + join(strengths, true, legacy))
                + (gaps.isEmpty() ? "" : (strengths.isEmpty() ? "" : "、") + "差距:" + join(gaps, false, legacy));
    }

    private static String join(List<Map<String, Object>> rows, boolean strength, boolean legacy) {
        return rows.stream().map(row -> {
            String rating = legacy || Boolean.TRUE.equals(row.get("selfRated"))
                    ? "现 " + row.get("level") : "自评未填";
            String target = (legacy ? "需 " : "目标 ") + row.get("requiredLevel");
            String kind = legacy ? "" : RequirementType.recordedLabel(row.get("importance")) + "，";
            return row.get("skill") + "(" + kind
                    + (strength ? rating + "/" + target : target + "," + rating) + ")";
        }).collect(Collectors.joining("、"));
    }
}
