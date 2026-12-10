package com.dgut.skillmatch.resume;

import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D §2.2 简历解析:段落识别(六段/标题变体/包含式短标题)+
 * 技能抽取(词典/紧凑变体/中文别名/拉丁词边界)。
 */
class ResumeParserTest {

    private static Skill skill(long id, String name) {
        return new Skill(id, name, null, null, SkillStatus.ACTIVE);
    }

    /** 六类段落全识别,项目/实习条目按行计数。 */
    @Test
    void parseSixSections() {
        String text = "张三 广东工业大学\n"
                + "教育经历\n"
                + "2023.09-2027.06 广东工业大学 计算机科学与技术 本科\n"
                + "项目经历\n"
                + "校园二手交易平台:独立设计并实现 12 个接口。\n"
                + "实习经历\n"
                + "星图科技 后端实习生,参与订单模块重构。\n"
                + "专业技能\n"
                + "熟悉 Java、MySQL。\n"
                + "证书荣誉\n"
                + "大学英语六级。\n"
                + "自我评价\n"
                + "学习能力强。\n";
        ResumeDocument doc = ResumeParser.parse(text, List.of());

        assertEquals(Set.of(ResumeSection.EDUCATION, ResumeSection.PROJECT,
                ResumeSection.INTERNSHIP, ResumeSection.SKILLS,
                ResumeSection.CERTIFICATE, ResumeSection.SUMMARY), doc.sections());
        assertEquals(1, doc.projectParagraphs().size(), "项目条目按行计数(1 行 1 条)");
        assertEquals(1, doc.internshipParagraphs().size());
        assertTrue(doc.projectParagraphs().get(0).contains("校园二手交易平台"));
    }

    /** 标题变体:【】包裹、序号前缀(一、/1.)、冒号结尾、含关键词短行。 */
    @Test
    void headingVariants() {
        String text = "【教育经历】\n"
                + "一、实习经历\n"
                + "1. 项目经历\n"
                + "技术栈:\n"
                + "获奖情况\n"
                + "我的证书\n";
        ResumeDocument doc = ResumeParser.parse(text, List.of());

        assertEquals(Set.of(ResumeSection.EDUCATION, ResumeSection.INTERNSHIP,
                ResumeSection.PROJECT, ResumeSection.SKILLS,
                ResumeSection.CERTIFICATE), doc.sections(), "六种标题变体全部命中");
    }

    /** 含关键词且不超过 8 字的行判为标题;超长行即使含关键词也不是标题。 */
    @Test
    void containsHeadingNeedsShortLine() {
        assertTrue(ResumeParser.parse("我的教育经历", List.of()).sections()
                .contains(ResumeSection.EDUCATION), "短行包含关键词判为标题");
        assertFalse(ResumeParser.parse("在校期间完成了多个与教育经历相关的实践项目", List.of())
                .sections().contains(ResumeSection.EDUCATION), "超长行不判为标题");
    }

    /** 项目条目按行计数,空行不计。 */
    @Test
    void projectEntriesCountPerLine() {
        String text = "项目经历\n"
                + "第一个项目:校园二手交易平台。\n"
                + "第二个项目:实验室设备管理系统。\n"
                + "\n"
                + "实习经历\n"
                + "星图科技 后端开发实习生。\n";
        ResumeDocument doc = ResumeParser.parse(text, List.of());
        assertEquals(2, doc.projectParagraphs().size(), "每个非空行一个项目条目");
        assertEquals(1, doc.internshipParagraphs().size());
    }

    /** 技能抽取:标准名 + 紧凑变体(SpringBoot) + 中文别名(消息队列/缓存)。 */
    @Test
    void extractStandardAndVariantAndAlias() {
        List<Skill> dict = List.of(skill(1, "Java"), skill(9, "Spring Boot"),
                skill(15, "Redis"), skill(16, "RabbitMQ"), skill(24, "MySQL"),
                skill(71, "Vue"));
        String text = "熟悉 Java 与 MySQL,会用 SpringBoot、Redis,"
                + "了解消息队列与缓存,前端用过 vue.js。";

        Set<Long> ids = ResumeParser.extractSkillIds(text, dict);

        assertTrue(ids.contains(1L), "标准名 Java 命中");
        assertTrue(ids.contains(24L), "标准名 MySQL 命中");
        assertTrue(ids.contains(9L), "紧凑变体 SpringBoot 命中 Spring Boot");
        assertTrue(ids.contains(15L), "标准名 Redis 命中");
        assertTrue(ids.contains(16L), "中文别名「消息队列」命中 RabbitMQ");
        assertTrue(ids.contains(71L), "「缓存」别名指向 Redis 而非 Vue;"
                + "vue.js 以带边界模式命中 Vue 本身");
        assertEquals(Set.of(1L, 9L, 15L, 16L, 24L, 71L), ids, "命中集合恰好六项");
    }

    /** 中文别名表全覆盖(别名指向的技能必须在字典内)。 */
    @Test
    void aliasDictionary() {
        List<Skill> dict = List.of(skill(16, "RabbitMQ"), skill(15, "Redis"),
                skill(40, "Docker"), skill(41, "Kubernetes"),
                skill(55, "Git"), skill(72, "Postman"));
        String text = "消息中间件、缓存、容器化、容器编排、版本控制、接口测试工具";
        Set<Long> ids = ResumeParser.extractSkillIds(text, dict);
        assertEquals(Set.of(16L, 15L, 40L, 41L, 55L, 72L), ids, "七个别名键中六个命中");
    }

    /** 拉丁词边界:JavaScript 不误伤 Java,C 不误伤 C++,C++ 自身可命中。 */
    @Test
    void latinBoundaryNoFalsePositive() {
        List<Skill> dict = List.of(skill(1, "Java"), skill(31, "JavaScript"),
                skill(32, "C"), skill(33, "C++"));

        Set<Long> jsOnly = ResumeParser.extractSkillIds("JavaScript 工程师", dict);
        assertTrue(jsOnly.contains(31L));
        assertFalse(jsOnly.contains(1L), "JavaScript 里的 Java 不算命中 Java");

        Set<Long> cFamily = ResumeParser.extractSkillIds("掌握 C++ 与 C 语言", dict);
        assertTrue(cFamily.contains(33L), "C++ 命中自身");
        assertTrue(cFamily.contains(32L), "独立的 C 命中");
        assertFalse(ResumeParser.extractSkillIds("C++ 开发经验", dict).contains(32L),
                "C++ 中的 C 不算命中 C");
    }

    /** 分点符号与文本长度口径(非空白字符计数)。 */
    @Test
    void bulletsAndTextLength() {
        ResumeDocument bulleted = ResumeParser.parse("- A\n- B\n", List.of());
        assertTrue(bulleted.hasBullets(), "列表符号行计为分点");
        assertEquals(4, bulleted.textLength(), "长度按非空白字符计(含列表符号本身)");
        assertFalse(ResumeParser.parse("普通一行文本", List.of()).hasBullets());
    }

    /** 句子切分:按 。!?; 终止符,标题行不进句子流。 */
    @Test
    void sentenceSplit() {
        ResumeDocument doc = ResumeParser.parse("实现接口开发。优化了查询;重构模块!\n", List.of());
        assertEquals(3, doc.sentences().size(), "三个终止符切出三句");
        assertEquals("实现接口开发", doc.sentences().get(0));
        assertEquals("优化了查询", doc.sentences().get(1));
        assertEquals("重构模块", doc.sentences().get(2));
    }

    /** 空/null 输入:全空文档,无段落无句子无技能。 */
    @Test
    void emptyInput() {
        ResumeDocument doc = ResumeParser.parse(null, List.of());
        assertTrue(doc.sections().isEmpty());
        assertTrue(doc.sentences().isEmpty());
        assertEquals(0, doc.textLength());
        assertTrue(doc.extractedSkillIds().isEmpty());
    }
}