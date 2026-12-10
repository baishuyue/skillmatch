package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.Skill;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 简历解析(高级功能设计 §2.2):段落识别(教育/项目/实习/技能/证书/自我评价)
 * + 技能抽取(词典 + 中文别名 + 归一化变体,大小写与常见拼写差异可命中)。
 * 纯函数、无 I/O;输入建议先经 {@link PiiRedactor} 脱敏(脱敏不影响段落与技能识别)。
 *
 * <h3>段落识别启发式</h3>
 * <p>逐行扫描:一行去掉列表符号/【】/首尾标点后,若「等于」某段落关键词
 * (教育经历/项目经历/实习经历/专业技能/证书荣誉/自我评价等),
 * 或「包含」关键词且该行不超过 8 字(如「我的教育经历」),判为段落标题;
 * 标题行之后的行归属该段落,直到下一个标题。标题之前的行不计入任何段落
 * (仍参与技能抽取);段落内每个非空行计为一个条目(项目/实习按行计数)。
 *
 * <h3>技能抽取口径</h3>
 * <ul>
 * <li>词典 = skills 表技能名 + 内置中文别名表(如「消息队列」→ RabbitMQ)
 *     + 去空格/句点/连字符的紧凑拼写变体(SpringBoot ≡ Spring Boot、
 *     vuejs ≡ Vue,口径与 SkillNormalizer 一致);</li>
 * <li>拉丁字母键附加词边界(C 不误伤 C++,Java 不误伤 JavaScript),
 *     中文键按包含匹配;</li>
 * <li>设计上的 skill_aliases 表在当前库不存在(实现侧登记),
 *     别名以本类内置表实现,确定性可测。</li>
 * </ul>
 */
public final class ResumeParser {

    /** 段落标题关键词:同一行内先匹配更长的关键词(教育经历 先于 教育)。 */
    private static final List<String> HEADING_KEYWORDS = List.of(
            "教育经历", "教育背景", "学习经历", "项目经历", "项目经验", "实践项目",
            "实习经历", "实习经验", "工作经历", "专业技能", "技术栈", "技术特长",
            "证书荣誉", "荣誉证书", "获奖情况", "自我评价", "个人评价", "自我介绍",
            "个人简介", "教育", "项目", "实习", "工作", "技能", "证书", "荣誉");

    /** 关键词 → 段落(短关键词兜底,长关键词优先由上面顺序保证)。 */
    private static final Map<String, ResumeSection> SECTION_BY_KEYWORD = Map.ofEntries(
            Map.entry("教育经历", ResumeSection.EDUCATION),
            Map.entry("教育背景", ResumeSection.EDUCATION),
            Map.entry("学习经历", ResumeSection.EDUCATION),
            Map.entry("教育", ResumeSection.EDUCATION),
            Map.entry("项目经历", ResumeSection.PROJECT),
            Map.entry("项目经验", ResumeSection.PROJECT),
            Map.entry("实践项目", ResumeSection.PROJECT),
            Map.entry("项目", ResumeSection.PROJECT),
            Map.entry("实习经历", ResumeSection.INTERNSHIP),
            Map.entry("实习经验", ResumeSection.INTERNSHIP),
            Map.entry("工作经历", ResumeSection.INTERNSHIP),
            Map.entry("实习", ResumeSection.INTERNSHIP),
            Map.entry("工作", ResumeSection.INTERNSHIP),
            Map.entry("专业技能", ResumeSection.SKILLS),
            Map.entry("技术栈", ResumeSection.SKILLS),
            Map.entry("技术特长", ResumeSection.SKILLS),
            Map.entry("技能", ResumeSection.SKILLS),
            Map.entry("证书荣誉", ResumeSection.CERTIFICATE),
            Map.entry("荣誉证书", ResumeSection.CERTIFICATE),
            Map.entry("获奖情况", ResumeSection.CERTIFICATE),
            Map.entry("证书", ResumeSection.CERTIFICATE),
            Map.entry("荣誉", ResumeSection.CERTIFICATE),
            Map.entry("自我评价", ResumeSection.SUMMARY),
            Map.entry("个人评价", ResumeSection.SUMMARY),
            Map.entry("自我介绍", ResumeSection.SUMMARY),
            Map.entry("个人简介", ResumeSection.SUMMARY));

    /**
     * 内置中文别名表(别名 → 技能标准名,技能标准名必须在 skills 字典内)。
     * 设计稿的 skill_aliases 表当前不存在(实现侧登记为内置表),
     * 语义一致:别名命中即视为掌握对应技能。
     */
    private static final Map<String, String> CHINESE_ALIASES = Map.ofEntries(
            Map.entry("消息队列", "RabbitMQ"),
            Map.entry("消息中间件", "RabbitMQ"),
            Map.entry("缓存", "Redis"),
            Map.entry("容器化", "Docker"),
            Map.entry("容器编排", "Kubernetes"),
            Map.entry("版本控制", "Git"),
            Map.entry("接口测试工具", "Postman"));

    /** 列表符号前缀(用于分点判定与标题清洗):半角/全角数字与中文序号也计入。 */
    private static final Pattern BULLET_LINE =
            Pattern.compile("^\\s*([-*•·▸▪–—#>]|[0-9一二三四五六七八十]+[、.)．]"
                    + "|[①②③④⑤⑥⑦⑧⑨⑩])\\s*\\S");

    /** 行首单字符列表符号(反复剥离用)。 */
    private static final String SINGLE_MARKERS = "-*•·▸▪–—#>";

    /** 标题行判定的「包含」规则长度上限。 */
    private static final int CONTAINS_MAX_LEN = 8;

    private ResumeParser() {
    }

    /** 解析入口:段落 + 项目/实习条目 + 句子 + 长度/分点 + 技能抽取一次完成。 */
    public static ResumeDocument parse(String text, List<Skill> knownSkills) {
        String raw = text == null ? "" : text;

        Set<ResumeSection> sections = new LinkedHashSet<>();
        Map<ResumeSection, List<String>> sectionLines = new LinkedHashMap<>();
        List<String> sentenceList = new ArrayList<>();
        ResumeSection current = null;
        boolean hasBullets = false;

        for (String line : raw.lines().toList()) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (BULLET_LINE.matcher(trimmed).matches()) {
                hasBullets = true;
            }
            ResumeSection heading = headingOf(trimmed);
            if (heading != null) {
                current = heading;
                sections.add(heading);
                sectionLines.computeIfAbsent(heading, k -> new ArrayList<>());
                continue;
            }
            sectionLines.computeIfAbsent(current, k -> new ArrayList<>()).add(trimmed);
            sentenceList.addAll(splitSentences(trimmed));
        }

        List<String> projectParagraphs = entries(sectionLines.get(ResumeSection.PROJECT));
        List<String> internshipParagraphs = entries(sectionLines.get(ResumeSection.INTERNSHIP));
        int textLength = countNonBlank(raw);

        LinkedHashSet<Long> skillIds = new LinkedHashSet<>();
        List<String> skillNames = new ArrayList<>();
        extractSkills(raw, knownSkills, skillIds, skillNames);

        return new ResumeDocument(sections, projectParagraphs, internshipParagraphs,
                sentenceList, textLength, hasBullets, skillIds, skillNames);
    }

    /** 技能抽取(独立入口,供测试单独调用):命中返回技能 id 集合。 */
    public static Set<Long> extractSkillIds(String text, List<Skill> knownSkills) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        List<String> names = new ArrayList<>();
        extractSkills(text == null ? "" : text, knownSkills, ids, names);
        return ids;
    }

    // ------------------------------------------------------------ 内部实现

    /** 标题行判定:去掉列表符号/包裹符/首尾标点后等于关键词,或含关键词且 ≤8 字。 */
    private static ResumeSection headingOf(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        String cleaned = cleanHeading(line);
        if (cleaned.isEmpty()) {
            return null;
        }
        for (String keyword : HEADING_KEYWORDS) {
            if (cleaned.equals(keyword)) {
                return SECTION_BY_KEYWORD.get(keyword);
            }
        }
        if (cleaned.length() <= CONTAINS_MAX_LEN) {
            for (String keyword : HEADING_KEYWORDS) {
                if (cleaned.contains(keyword)) {
                    return SECTION_BY_KEYWORD.get(keyword);
                }
            }
        }
        return null;
    }

    /** 标题清洗:去掉前后列表符号、【】包裹与冒号句号等收尾标点。 */
    private static String cleanHeading(String line) {
        String s = stripPrefixMarkers(line);
        if (s.startsWith("【") && s.endsWith("】") && s.length() > 2) {
            s = s.substring(1, s.length() - 1);
            s = stripPrefixMarkers(s);
        }
        while (!s.isEmpty() && isTrailingPunct(s.charAt(s.length() - 1))) {
            s = s.substring(0, s.length() - 1);
        }
        return s.strip();
    }

    /** 收尾标点:冒号/逗号/句号/分号等(不含字母数字,避免误剥「s」等)。 */
    private static boolean isTrailingPunct(char c) {
        return ":：，,。.、;；::".indexOf(c) >= 0 || Character.isWhitespace(c);
    }

    /** 反复去掉行首列表符号与空白(「-」「1.」「(1)」「一、」等)。 */
    private static String stripPrefixMarkers(String s) {
        boolean changed = true;
        while (changed && !s.isEmpty()) {
            changed = false;
            s = s.strip();
            if (s.isEmpty()) {
                break;
            }
            if (SINGLE_MARKERS.indexOf(s.charAt(0)) >= 0) {
                s = s.substring(1);
                changed = true;
                continue;
            }
            if (s.startsWith("(")) {
                int close = s.indexOf(')');
                if (close > 0 && isOrdinalPrefix(s.substring(1, close))) {
                    s = s.substring(close + 1);
                    changed = true;
                    continue;
                }
            }
            int cut = firstOrdinalSep(s);
            if (cut > 0) {
                s = s.substring(cut + 1);
                changed = true;
            }
        }
        return s;
    }

    /** 「1」「12」「一」「(2)」这类序号前缀判定。 */
    private static boolean isOrdinalPrefix(String part) {
        return !part.isEmpty() && part.matches("[0-9一二三四五六七八十①-⑩]+");
    }

    /** 找到「序号 + 分隔符」的切分点(「1、」「一.」),无则 -1。 */
    private static int firstOrdinalSep(String s) {
        for (String sep : new String[]{"、", ")", ".", "．"}) {
            int idx = s.indexOf(sep);
            if (idx > 0 && isOrdinalPrefix(s.substring(0, idx))) {
                return idx;
            }
        }
        return -1;
    }

    /** 段落条目:每个非空行即一个条目(项目/实习按行计数),空段落返回空列表。 */
    private static List<String> entries(List<String> lines) {
        if (lines == null) {
            return List.of();
        }
        return lines.stream().filter(l -> l != null && !l.isBlank())
                .map(String::strip).toList();
    }

    /** 句子切分:按 。!?;终止,过滤空白;标题行不进句子流。 */
    private static List<String> splitSentences(String line) {
        List<String> pieces = new ArrayList<>();
        for (String part : line.split("[。!！?？;；]+")) {
            String t = part.strip();
            if (!t.isEmpty()) {
                pieces.add(t);
            }
        }
        return pieces;
    }

    /** 非空白字符数(「字」的口径:排除空格/换行/制表)。 */
    private static int countNonBlank(String raw) {
        return (int) raw.chars().filter(c -> !Character.isWhitespace(c)).count();
    }

    /** 技能抽取:拉丁键带词边界匹配,中文键包含匹配;命中去重。 */
    private static void extractSkills(String text, List<Skill> knownSkills,
                                      LinkedHashSet<Long> ids, List<String> names) {
        for (SkillEntry entry : buildLookup(knownSkills)) {
            if (contains(text, entry) && ids.add(entry.skillId())) {
                names.add(entry.canonicalName());
            }
        }
    }

    private static boolean contains(String text, SkillEntry entry) {
        if (entry.chinese()) {
            return text.contains(entry.key());
        }
        return entry.pattern().matcher(text).find();
    }

    /** 词典构建:技能名 + 紧凑拼写变体 + 中文别名。 */
    private static List<SkillEntry> buildLookup(List<Skill> knownSkills) {
        List<SkillEntry> lookup = new ArrayList<>();
        if (knownSkills == null) {
            return lookup;
        }
        Map<String, Long> nameToId = new LinkedHashMap<>();
        for (Skill skill : knownSkills) {
            if (skill != null && skill.name() != null && !skill.name().isBlank()) {
                nameToId.put(skill.name().strip(), skill.id());
            }
        }
        for (Map.Entry<String, Long> e : nameToId.entrySet()) {
            addKey(lookup, e.getKey(), e.getValue(), e.getKey());
            String squeezed = squeeze(e.getKey());
            if (!squeezed.equalsIgnoreCase(e.getKey())) {
                addKey(lookup, squeezed, e.getValue(), e.getKey());
            }
        }
        for (Map.Entry<String, String> alias : CHINESE_ALIASES.entrySet()) {
            Long id = nameToId.get(alias.getValue());
            addKey(lookup, alias.getKey(), id, alias.getValue());
        }
        return lookup;
    }

    private static void addKey(List<SkillEntry> lookup, String key, Long id, String name) {
        if (key == null || key.isBlank() || id == null) {
            return;
        }
        boolean chinese = key.matches(".*\\p{IsHan}.*");
        Pattern pattern = chinese ? null
                : Pattern.compile("(?i)(?<![A-Za-z0-9+#])" + Pattern.quote(key)
                        + "(?![A-Za-z0-9+#])");
        lookup.add(new SkillEntry(key, chinese, pattern, id, name));
    }

    /** 紧凑拼写:去空格/句点/连字符/下划线(SpringBoot、vuejs 等写法归一)。 */
    private static String squeeze(String name) {
        return name.replaceAll("[\\s._-]", "");
    }

    /** 词典条目:中文键按 contains,拉丁键按带边界正则。 */
    private record SkillEntry(String key, boolean chinese, Pattern pattern,
                              long skillId, String canonicalName) {
    }
}