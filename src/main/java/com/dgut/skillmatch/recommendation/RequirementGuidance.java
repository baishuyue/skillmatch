package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;
import com.dgut.skillmatch.recommendation.RequirementAudit.Tier;

/** 仅依据明确条件和已有 v3 试算给提示。练习是本地编辑建议，不是招聘方要求或考核认证。 */
public final class RequirementGuidance {
    private RequirementGuidance() {
    }

    /** 只引用历史中同一项、同一起始等级且算术一致的模拟；不推测未填能力。 */
    public static String scenario(MatchDetail detail, RequirementAudit audit) {
        if (detail.jobId() != audit.jobId() || detail.totalScore() == null
                || audit.tier() != Tier.REVIEW || audit.unknownCount() != 0
                || audit.education().status() == Status.VERIFY || audit.graduation().status() == Status.VERIFY
                || audit.major().status() == Status.VERIFY) {
            return "";
        }
        var gap = SkillTaskGuide.first(audit).filter(s -> !s.met());
        if (gap.isEmpty()) return "";
        var skill = gap.get();
        // Trials identify skills by name, not id. Refuse ambiguous rows.
        if (audit.required().stream().filter(s -> skill.name().equals(s.name())).count() != 1) return "";
        for (var trial : detail.insights().counterfactuals()) {
            if (skill.name().equals(trial.skill()) && skill.level() == trial.fromLevel()
                    && trial.toLevel() > trial.fromLevel() && trial.toLevel() <= skill.target()
                    && trial.delta() > 0 && trial.predictedScore() <= 100
                    && Math.abs(detail.totalScore().doubleValue() + trial.delta() - trial.predictedScore()) < 1e-6) {
                return "  单项试算：仅把该项设为 " + trial.toLevel() + " 级，原模型总分从 "
                        + MatchLevel.formatScore(detail.totalScore().doubleValue()) + " 变为 "
                        + MatchLevel.formatScore(trial.predictedScore()) + "。这不是实际学习效果。";
            }
        }
        return "";
    }

    public static String advice(RequirementAudit audit) {
        if (audit.tier() == Tier.CONFLICT) {
            return "先核实下方不符项是否接受例外，再决定是否为这个岗位投入准备时间。高匹配分不能抵消明确条件。";
        }
        if (audit.education().status() == Status.VERIFY || audit.graduation().status() == Status.VERIFY) {
            return "先对照岗位原文核实学历和毕业年份，再补齐个人档案；缺信息时不能判断是否符合。";
        }
        if (audit.major().status() == Status.VERIFY) {
            return "先核对档案专业与下方名单。若名称不同，确认是否接受相近专业，不要直接放弃。";
        }
        if (audit.required().isEmpty()) {
            return "该岗位没有列出可核对的必需技能。先按原文确认日常任务与最低要求，再决定练什么。";
        }
        for (Skill skill : audit.required()) {
            if (skill.level() == null) {
                return "先核对「" + skill.name() + "」：岗位要求 " + skill.target()
                        + " 级。回看你独立完成过的任务，再按实际水平自评；不确定可留空。";
            }
        }
        for (Skill skill : audit.required()) {
            if (!skill.met()) {
                return "先练权重最高的已知缺口「" + skill.name() + "」（自评 " + skill.level()
                        + " 级，岗位需 " + skill.target() + " 级）。练习建议：" + exercise(skill.name());
            }
        }
        return "先为「" + audit.required().getFirst().name() + "」准备一份作品证据：说明你独立做了什么、"
                + "如何验证和实际结果。再对照原文确认工作地点、薪资和时间安排。";
    }

    /** 仅精确命中字典名才给具体示例，避免 JavaScript 与 Java 等子串误认。 */
    static String exercise(String name) {
        return switch (name) {
            case "Redis" -> "给岗位查询加缓存，用同一批请求记录命中与未命中耗时，验证岗位下架后不再返回旧数据。";
            case "MySQL", "SQL" -> "用岗位和技能两张表统计每个岗位的技能数，对照手算结果，核查重复行和零技能岗位。";
            case "Java", "Spring Boot" -> "做一个岗位分页查询，写测试验证空结果、最后一页和重复请求，附上实际运行记录。";
            case "JavaScript", "Vue" -> "做一个岗位搜索框，模拟连续输入和乱序返回，验证页面只展示最新查询。";
            case "HTML", "CSS" -> "实现一张岗位卡片，对比窄屏、长标题和键盘操作下的展示，保留前后截图。";
            case "Python", "Pandas", "Excel" -> "清洗一份公开样表，统计去重前后行数，记录空值处理方法并手工抽查结果。";
            case "PyTorch", "机器学习", "算法" -> "选一份公开数据，先固定训练和验证集，与简单基线比较，并分析一条错判。";
            case "JUnit", "Postman" -> "为岗位检索列出有结果、空结果和参数错误三类用例，保存预期与实际响应的对照。";
            case "Linux", "Docker" -> "把一个小服务在干净环境里跑起来，记录依赖、启动步骤和重启后验证结果。";
            case "C", "C++", "数据结构" -> "实现一个固定容量的队列，提供空队列、满队列和循环读写的测试记录。";
            case "计算机网络" -> "用时序图解释一次岗位查询的请求与响应，并在本地模拟超时，记录程序如何提示和恢复。";
            case "沟通表达", "文档写作", "项目管理", "内容运营" -> "为岗位筛选功能写一页使用说明，请同学独立试用，记录卡点与改稿前后的差异。";
            default -> "选一条对应岗位职责，做出能复现的案例，记录你的步骤和验证结果。";
        };
    }
}
