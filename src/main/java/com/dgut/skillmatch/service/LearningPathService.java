package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.LearningPath;
import com.dgut.skillmatch.model.LearningPathItem;
import com.dgut.skillmatch.model.LearningResource;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.PathStatus;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillStatus;
import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.repository.LearningPathDao;
import com.dgut.skillmatch.repository.LearningResourceDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 学习路径服务(E.14):
 * 从最近一次推荐运行的必需练习或差距摘要生成学习路径 ——
 * 差距技能不足 4 个时补巩固步骤(交接包「已知问题 #4」修复);
 * 无差距技能时全部生成巩固路径。
 * 同一学生同时只有一条 ACTIVE 路径(BIZ-005)。
 */
public class LearningPathService {
    private final AccessService access;
    private final TransactionManager tx;
    private final LearningPathDao pathDao;
    private final LearningResourceDao resourceDao;
    private final SkillDao skillDao;
    private final StudentSkillDao studentSkillDao;
    private final RecommendationRunDao runDao;
    private final MatchResultDao matchResultDao;

    public LearningPathService(AccessService access, TransactionManager tx,
                               LearningPathDao pathDao, LearningResourceDao resourceDao,
                               SkillDao skillDao, StudentSkillDao studentSkillDao,
                               RecommendationRunDao runDao, MatchResultDao matchResultDao) {
        this.access = access;
        this.tx = tx;
        this.pathDao = pathDao;
        this.resourceDao = resourceDao;
        this.skillDao = skillDao;
        this.studentSkillDao = studentSkillDao;
        this.runDao = runDao;
        this.matchResultDao = matchResultDao;
    }

    /** 路径视图(路径 + 步骤)。 */
    public record PathView(LearningPath path, List<LearningPathItem> items) {
    }

    /** 步骤草稿:技能 + 学习资源 + 预计工时。 */
    private record StepDraft(long skillId, Long resourceId, int estimatedHours) {
    }

    /** 默认单步工时(资源无时长字段时)。 */
    private static final int DEFAULT_HOURS = 8;
    /** 学习路径最少步数(附录问题 #4:4-6 步,差距不足时补巩固步骤)。 */
    private static final int MIN_STEPS = 4;

    /**
     * 针对某岗位生成学习路径:用最近一次推荐运行的差距/优势。
     * 步骤顺序:差距技能 → 巩固步骤；资料不足时不虚构技能凑满步数。
     */
    public PathView generateFromLatest(Session session, long studentId, long jobId) {
        return generateFromLatest(session, studentId, jobId, null);
    }

    /** 详情页必须仍是同一条推荐，不能把另一条推荐的差距拿来生成。独立学习路径页用最新记录。 */
    public PathView generateFromLatest(Session session, long studentId, long jobId, Long expectedRunId) {
        // E.14:生成学习路径只对学生本人开放(老师/管理员只读查看)
        access.requireRole(session, Role.STUDENT);
        access.checkStudentAccess(session, studentId, AccessLevel.GENERATE);
        if (pathDao.hasActivePath(studentId)) {
            throw new BusinessException("BIZ-005", "已有进行中的学习路径");
        }
        List<RecommendationRun> runs = runDao.listByStudent(studentId, 1);
        if (runs.isEmpty()) {
            throw new ValidationException("请先生成推荐结果,再生成学习路径");
        }
        if (expectedRunId != null && expectedRunId != runs.get(0).id()) {
            throw new ValidationException("这不是最新推荐，请打开最新推荐再生成学习路径");
        }
        MatchDetail detail = matchResultDao.findInRun(runs.get(0).id(), jobId).orElse(null);
        if (detail == null) {
            throw new ValidationException("该岗位不在最近一次推荐结果中");
        }

        var practice = RequirementAudit.read(detail).map(ActionGuidance::practiceSkills).orElse(List.of());
        if (expectedRunId != null && practice.isEmpty()) {
            throw new ValidationException("请先核对申请条件和必需技能自评");
        }
        // 技能名 → 技能(差距/优势 JSON 只带技能名)
        Map<String, Skill> skillsByName = new HashMap<>();
        for (Skill skill : skillDao.list(false)) {
            skillsByName.putIfAbsent(skill.name(), skill);
        }

        List<StepDraft> steps = new ArrayList<>();
        List<String> usedSkillNames = new ArrayList<>();

        // 1) 两个入口在可练的 Q1 上遵循同一优先级。评分摘要只有三项，可能全是加分项。
        if (!practice.isEmpty()) {
            for (var gap : practice) {
                if (steps.size() >= 3) break;
                Skill skill = skillsByName.get(gap.name());
                if (skill == null || skill.id() != gap.id() || skill.status() != SkillStatus.ACTIVE) {
                    throw new ValidationException("这次的技能记录与可选资源无法对应，请重新生成推荐");
                }
                steps.add(draftOf(skill));
                usedSkillNames.add(skill.name());
            }
        } else {
            // 独立学习页旧入口：没有可练 Q1 的记录仍支持原来的综合学习路径。
            for (Map<String, Object> gap : JsonUtils.readListOfMaps(detail.gapsJson())) {
                if (steps.size() >= 3) break;
                String skillName = String.valueOf(gap.get("skill"));
                Skill skill = skillsByName.get(skillName);
                if (skill == null || usedSkillNames.contains(skillName)) continue;
                steps.add(draftOf(skill));
                usedSkillNames.add(skillName);
            }
        }

        // 2) 优势技能做巩固步骤(补到 4 步)
        for (Map<String, Object> strength : JsonUtils.readListOfMaps(detail.strengthsJson())) {
            if (steps.size() >= MIN_STEPS) {
                break;
            }
            String skillName = String.valueOf(strength.get("skill"));
            Skill skill = skillsByName.get(skillName);
            if (skill == null || usedSkillNames.contains(skillName)) {
                continue;
            }
            steps.add(draftOf(skill));
            usedSkillNames.add(skillName);
        }

        // 3) 仍不足 4 步:学生已掌握技能(等级降序)做巩固/拓展
        if (steps.size() < MIN_STEPS) {
            List<int[]> ownLevels = new ArrayList<>(); // {skillId, level}
            for (var ss : studentSkillDao.listByStudent(studentId)) {
                ownLevels.add(new int[]{(int) ss.skillId(), ss.level()});
            }
            ownLevels.sort(Comparator.comparingInt((int[] a) -> -a[1]));
            for (int[] pair : ownLevels) {
                if (steps.size() >= MIN_STEPS) {
                    break;
                }
                Skill skill = skillById(skillsByName, pair[0]);
                if (skill == null || usedSkillNames.contains(skill.name())) {
                    continue;
                }
                steps.add(draftOf(skill));
                usedSkillNames.add(skill.name());
            }
        }

        if (steps.isEmpty()) {
            throw new ValidationException("无法生成学习路径:请先在画像中添加技能");
        }

        String title = detail.jobTitle() + " 能力补齐计划";
        LearningPath path = tx.inTransaction(conn -> {
            long pathId = pathDao.insert(conn, studentId, jobId, title);
            for (int i = 0; i < steps.size(); i++) {
                StepDraft step = steps.get(i);
                pathDao.insertItem(conn, pathId, step.skillId(), step.resourceId(),
                        i + 1, step.estimatedHours());
            }
            return pathDao.findById(conn, pathId)
                    .orElseThrow(() -> new ValidationException("学习路径生成失败"));
        });
        return new PathView(path, pathDao.listItems(path.id()));
    }

    private StepDraft draftOf(Skill skill) {
        List<LearningResource> resources = resourceDao.listBySkill(skill.id());
        LearningResource resource = resources.isEmpty() ? null : resources.get(0);
        if (resource == null) {
            return new StepDraft(skill.id(), null, DEFAULT_HOURS);
        }
        int hours = resource.estimatedHours() == null
                ? DEFAULT_HOURS : resource.estimatedHours();
        return new StepDraft(skill.id(), resource.id(), hours);
    }

    private Skill skillById(Map<String, Skill> skillsByName, long skillId) {
        for (Skill skill : skillsByName.values()) {
            if (skill.id() == skillId) {
                return skill;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ 查看

    /** 学生的学习路径列表(本人/辅导员已授权/管理员)。 */
    public List<LearningPath> listPaths(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        return pathDao.listByStudent(studentId);
    }

    /** 进行中的路径(学生首页/辅导员辅导页)。 */
    public PathView activePath(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        LearningPath path = pathDao.findActiveByStudent(studentId).orElse(null);
        if (path == null) {
            return null;
        }
        return new PathView(path, pathDao.listItems(path.id()));
    }

    public PathView viewPath(Session session, long pathId) {
        LearningPath path = pathDao.findById(pathId).orElse(null);
        if (path == null) {
            throw new ValidationException("学习路径不存在");
        }
        access.checkStudentAccess(session, path.studentId(), AccessLevel.READ);
        return new PathView(path, pathDao.listItems(pathId));
    }

    // ------------------------------------------------------------ 进度维护(E.14:仅学生本人)

    /** 勾选/取消完成某一步。 */
    public void markItemDone(Session session, long itemId, boolean done) {
        // E.14:进度勾选只对学生本人开放
        access.requireRole(session, Role.STUDENT);
        LearningPathItem item = pathDao.findItemById(itemId).orElse(null);
        if (item == null) {
            throw new ValidationException("学习路径条目不存在");
        }
        LearningPath path = pathDao.findById(item.pathId()).orElse(null);
        if (path == null) {
            throw new ValidationException("学习路径不存在");
        }
        access.checkStudentAccess(session, path.studentId(), AccessLevel.EDIT);
        tx.inTransaction(conn -> {
            pathDao.updateItemDone(conn, itemId, done);
            return null;
        });
    }

    /** 完成路径(ACTIVE → COMPLETED)。 */
    public void completePath(Session session, long pathId) {
        // E.14:完结路径只对学生本人开放
        access.requireRole(session, Role.STUDENT);
        LearningPath path = pathDao.findById(pathId).orElse(null);
        if (path == null) {
            throw new ValidationException("学习路径不存在");
        }
        access.checkStudentAccess(session, path.studentId(), AccessLevel.EDIT);
        if (path.status() != PathStatus.ACTIVE) {
            throw new BusinessException("BIZ-003", "当前学习路径状态不允许此操作");
        }
        tx.inTransaction(conn -> {
            pathDao.updateStatus(conn, pathId, PathStatus.COMPLETED);
            return null;
        });
    }

    /** 归档路径(→ ARCHIVED,腾出 ACTIVE 位置)。 */
    public void archivePath(Session session, long pathId) {
        // E.14:归档只对学生本人开放
        access.requireRole(session, Role.STUDENT);
        LearningPath path = pathDao.findById(pathId).orElse(null);
        if (path == null) {
            throw new ValidationException("学习路径不存在");
        }
        access.checkStudentAccess(session, path.studentId(), AccessLevel.EDIT);
        tx.inTransaction(conn -> {
            pathDao.updateStatus(conn, pathId, PathStatus.ARCHIVED);
            return null;
        });
    }
}