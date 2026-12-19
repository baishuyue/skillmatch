package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.JobSkill;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 简历建议生成(高级功能设计 §2.9):3-5 条「提升空间」式建议(取分数最低的
 * 三个维度,措辞全部为正向「可补充/能提升」,无负向评价)+ 缺失关键词
 * + 本地模板改写示例(不含任何大模型调用,大模型改写为设计预留、默认关闭)。
 */
public final class ResumeSuggestionBuilder {

    // Only markers emitted by PiiRedactor. These patterns are for eligibility, not text rewriting.
    private static final String REDACTION = "\\[(?:PHONE|EMAIL|ID|NAME|STUDENT_NO)\\]";
    private static final Pattern REDACTED_MARKERS = Pattern.compile(REDACTION);
    private static final Pattern LABELED_REDACTION = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?i:姓名|联系方式|联系电话|手机(?:号码?)?|电话|电子邮件|电子邮箱|邮箱|邮件|学号|身份证(?:号码?)?"
                    + "|full\\h+name|name|e[-\\h]?mail(?:\\h+address)?|telephone|tel\\.?|"
                    + "(?:phone|mobile)(?:\\h+number)?|contact(?:\\h+(?:details|info(?:rmation)?))?|student\\h+(?:id|number)|id)"
                    + "(?:\\h*[:：]\\h*|\\h+)" + REDACTION);
    private static final Pattern LIST_ORDINAL = Pattern.compile(
            "^\\h*(?:\\p{Nd}{1,3}(?:[、)）]|[.．](?!\\p{Nd}))|[(（]\\p{Nd}{1,3}[)）]|[①-⑳])\\h*");
    private static final Pattern SENTENCE_BREAK = Pattern.compile("[。！？!?；;]+");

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
     * 有缺失关键词时追加一条,封顶 5 条。
     */
    public static Advice build(ResumeDocument doc, ResumeScorer.Score score,
                               List<JobSkill> required, List<JobSkill> preferred) {
        List<String> collected = new ArrayList<>();
        lowestDimensions(score).stream().limit(3)
                .forEach(key -> collected.add(suggestionFor(key, doc)));
        List<String> missing = missingKeywords(doc, required, preferred);
        if (!missing.isEmpty()) {
            collected.add("岗位提到、简历中未识别：" + String.join("、", missing)
                    + "。如果确实用过，可以写清在哪个项目中做了什么；没有相关经历就不必添加。");
        }
        List<String> suggestions = collected.size() > 5
                ? collected.subList(0, 5) : collected;
        String[] rewrite = rewritePair(doc);
        return new Advice(suggestions, missing, rewrite[0], rewrite[1]);
    }

    /** Compatibility for earlier callers. A job's skill name is not evidence of a student's work. */
    @Deprecated
    public static Advice build(ResumeDocument doc, ResumeScorer.Score score, List<JobSkill> required,
                               List<JobSkill> preferred, String ignoredTargetSkill) {
        return build(doc, score, required, preferred);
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
            case "keyword" -> "关键词覆盖：对照岗位要求，只说明自己做过的相关工作；没提到某个词，不等于不会。";
            case "evidence" -> "证据质量：可以补充一项能复核的交付物、验收记录或实际测量结果；没有数据时不用凑数字。";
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
     * 只摘录脱敏项目原文。提示用于询问事实，不把招聘要求、他人的项目或范例数字当成个人经历。
     */
    private static String[] rewritePair(ResumeDocument doc) {
        var sources = doc.projectParagraphs().stream()
                .filter(ResumeSuggestionBuilder::hasSourceContent).toList();
        Optional<String> candidate = sources.stream()
                .filter(p -> withoutListOrdinal(p).codePoints().noneMatch(Character::isDigit))
                .flatMap(SENTENCE_BREAK::splitAsStream)
                .map(String::strip)
                .filter(ResumeSuggestionBuilder::hasSourceContent)
                .map(ResumeSuggestionBuilder::truncateExcerpt)
                .filter(ResumeSuggestionBuilder::hasSourceContent)
                .findFirst();
        if (candidate.isEmpty()) {
            String prompt = sources.isEmpty()
                    ? "未识别到项目段落。若有相关经历，可以从一项实际交付物写起，说明自己负责的环节。"
                    : "未选出需要补写的项目原句。可以检查已有数字是否有记录支持，以及是否写清了自己的分工。";
            return new String[]{"", prompt};
        }
        return new String[]{candidate.orElseThrow(),
                "这件事里，你负责哪一步？留下了什么可复核的记录或交付物？"
                        + "有实测数据再写比较口径和结果；没有数字，也可以描述如何验收。"};
    }

    private static boolean hasSourceContent(String value) {
        String text = LABELED_REDACTION.matcher(withoutListOrdinal(value)).replaceAll("");
        return REDACTED_MARKERS.matcher(text).replaceAll("").codePoints().anyMatch(Character::isLetterOrDigit);
    }

    private static String withoutListOrdinal(String value) {
        return LIST_ORDINAL.matcher(value).replaceFirst("");
    }

    /** 仅截断显示，不用联系字段清理后的文本作为引语。 */
    private static String truncateExcerpt(String sentence) {
        return sentence.codePointCount(0, sentence.length()) > 40
                ? sentence.substring(0, sentence.offsetByCodePoints(0, 40)) + "……" : sentence;
    }
}