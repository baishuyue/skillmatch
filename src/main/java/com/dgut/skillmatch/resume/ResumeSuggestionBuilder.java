package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.JobSkill;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 简历建议生成(高级功能设计 §2.9):3-5 条「提升空间」式建议(取分数最低的
 * 三个维度,措辞全部为正向「可补充/能提升」,无负向评价)+ 缺失关键词
 * + 本地模板改写示例(不含任何大模型调用,大模型改写为设计预留、默认关闭)。
 */
public final class ResumeSuggestionBuilder {

    /** 改写示例模板(数字为占位,按实际项目填写)。 */
    private static final String REWRITE_TEMPLATE =
            "独立设计并实现 X 个核心接口,使用%s将响应时间从 800ms 降至 220ms"
                    + "(X 与指标按实际项目填写)";

    /** 无可改写段落时的默认示例原句(与设计文档 §2.9 示例一致)。 */
    private static final String REWRITE_DEFAULT_ORIGINAL = "负责后端接口开发";
    private static final String REWRITE_DEFAULT_EXAMPLE =
            "独立设计并实现 X 个 RESTful 接口,将订单查询响应时间从 800ms 降至 220ms"
                    + "(X 与指标按实际项目填写)";

    /** 缺失关键词展示上限。 */
    private static final int MISSING_KEYWORD_CAP = 8;

    private ResumeSuggestionBuilder() {
    }

    /**
     * 建议结果:建议(至少 3 条,至多 5 条)+ 缺失关键词 + 改写示例(原句/改写句)。
     */
    public record Advice(List<String> suggestions, List<String> missingKeywords,
                          String rewriteOriginal, String rewriteExample) {
        public Advice {
            suggestions = List.copyOf(suggestions);
            missingKeywords = List.copyOf(missingKeywords);
        }
    }

    /**
     * 生成建议:最低三个维度各一条(稳定排序,并列按固定顺序),
     * 有缺失关键词时追加一条,封顶 5 条;topSkillName 为目标岗位权重最高的
     * 必需技能名(空时示例用通用措辞)。
     */
    public static Advice build(ResumeDocument doc, ResumeScorer.Score score,
                               List<JobSkill> required, List<JobSkill> preferred,
                               String topSkillName) {
        List<String> collected = new ArrayList<>();
        lowestDimensions(score).stream().limit(3)
                .forEach(key -> collected.add(suggestionFor(key, doc)));
        List<String> missing = missingKeywords(doc, required, preferred);
        if (!missing.isEmpty()) {
            collected.add("补齐缺失关键词:" + String.join("、", missing)
                    + "——建议在项目或技能段落中自然融入,提升机器筛选通过率");
        }
        List<String> suggestions = collected.size() > 5
                ? collected.subList(0, 5) : collected;
        String[] rewrite = rewritePair(doc, topSkillName);
        return new Advice(suggestions, missing, rewrite[0], rewrite[1]);
    }

    // ------------------------------------------------------------ 维度建议

    /** 六维键按分数升序(稳定排序:并列时保持固定顺序)。 */
    private static List<String> lowestDimensions(ResumeScorer.Score score) {
        record Dim(String key, double value) {
        }
        List<Dim> dims = List.of(
                new Dim("section", score.sectionCompleteness()),
                new Dim("keyword", score.keywordCoverage()),
                new Dim("evidence", score.evidenceQuality()),
                new Dim("expression", score.expressionQuality()),
                new Dim("format", score.formatScore()),
                new Dim("fit", score.jobFit()));
        return dims.stream()
                .sorted(Comparator.comparingDouble(Dim::value))
                .map(Dim::key)
                .collect(java.util.stream.Collectors.toList());
    }

    /** 维度 → 正向建议文案(只说「可补充/能提升」,不做负向评价)。 */
    private static String suggestionFor(String dim, ResumeDocument doc) {
        return switch (dim) {
            case "section" -> {
                Set<ResumeSection> present = doc.sections();
                List<String> missing = java.util.Arrays.stream(ResumeSection.values())
                        .filter(s -> !present.contains(s))
                        .map(ResumeSection::label)
                        .toList();
                yield missing.isEmpty()
                        ? "结构完整度:六类段落齐全,保持现状即可。"
                        : "结构完整度:「" + String.join("/", missing)
                                + "」段落还能补充,补齐后招聘方能更快定位你的经历。";
            }
            case "keyword" -> "关键词覆盖:目标岗位的核心关键词还有提升空间,"
                    + "可在项目与技能段落自然融入更多岗位相关技术词。";
            case "evidence" -> "证据质量:项目与实习描述可补充量化数字与结果"
                    + "(如「接口响应时间从 X 降至 Y」「覆盖率提升至 Z%」),让贡献可衡量。";
            case "expression" -> "表达质量:多用「实现/设计/优化」等动词开头的句式,"
                    + "句子长度靠近 25 字更易读,动作句占比还能提升。";
            case "format" -> "格式:正文控制在 300-1500 字并适当分点(列表符号或短段落),"
                    + "信息密度更高,招聘方阅读体验更好。";
            case "fit" -> "岗位契合:与目标岗位的画像匹配度还有提升空间,"
                    + "可优先在技能档案中补齐岗位必需技能的掌握等级。";
            default -> throw new IllegalArgumentException("未知维度:" + dim);
        };
    }

    // ------------------------------------------------------------ 缺失关键词

    /** 缺失关键词:必需优先于优先,各按权重降序,合计封顶 8 个。 */
    static List<String> missingKeywords(ResumeDocument doc, List<JobSkill> required,
                                        List<JobSkill> preferred) {
        Set<Long> resumeSkills = doc.extractedSkillIds();
        LinkedHashSet<String> missing = new LinkedHashSet<>();
        missing.addAll(missingOf(required, resumeSkills));
        missing.addAll(missingOf(preferred, resumeSkills));
        return missing.stream().limit(MISSING_KEYWORD_CAP).toList();
    }

    private static List<String> missingOf(List<JobSkill> skills, Set<Long> resumeSkills) {
        return skills.stream()
                .filter(js -> !resumeSkills.contains(js.skillId()))
                .sorted(Comparator.comparingDouble(
                        (JobSkill js) -> -js.weight().doubleValue()))
                .map(JobSkill::skillName)
                .toList();
    }

    // ------------------------------------------------------------ 改写示例

    /**
     * 改写示例:优先取第一条「缺数字」的项目段落作原句;
     * 没有可改写段落时给设计文档的默认示例对。
     */
    private static String[] rewritePair(ResumeDocument doc, String topSkillName) {
        Optional<String> candidate = doc.projectParagraphs().stream()
                .filter(p -> !ResumeScorer.hasNumber(p))
                .findFirst();
        if (candidate.isEmpty()) {
            return new String[]{REWRITE_DEFAULT_ORIGINAL, REWRITE_DEFAULT_EXAMPLE};
        }
        String original = firstSentence(candidate.orElseThrow());
        String skill = topSkillName == null || topSkillName.isBlank()
                ? "核心技术栈" : topSkillName.trim();
        return new String[]{original, String.format(REWRITE_TEMPLATE, skill)};
    }

    /** 取第一句(到句号为止),超过 40 字截断加省略号。 */
    private static String firstSentence(String paragraph) {
        String s = paragraph.strip();
        int idx = s.indexOf('。');
        String sentence = idx > 0 ? s.substring(0, idx) : s;
        return sentence.length() > 40 ? sentence.substring(0, 40) + "……" : sentence;
    }
}