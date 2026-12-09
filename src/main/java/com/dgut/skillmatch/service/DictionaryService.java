package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillCategory;
import com.dgut.skillmatch.model.SkillStatus;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.SkillCategoryDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.util.ValidationUtils;

import java.util.List;

/**
 * 字典服务(E.14/E.15):专业、技能分类、技能、岗位类别的读取与管理员维护。
 * 字典是非个人数据:列表读取无需登录(注册页要用),增改仅管理员。
 */
public class DictionaryService {
    private final AccessService access;
    private final TransactionManager tx;
    private final MajorDao majorDao;
    private final SkillCategoryDao skillCategoryDao;
    private final SkillDao skillDao;
    private final JobCategoryDao jobCategoryDao;

    public DictionaryService(AccessService access, TransactionManager tx, MajorDao majorDao,
                             SkillCategoryDao skillCategoryDao, SkillDao skillDao,
                             JobCategoryDao jobCategoryDao) {
        this.access = access;
        this.tx = tx;
        this.majorDao = majorDao;
        this.skillCategoryDao = skillCategoryDao;
        this.skillDao = skillDao;
        this.jobCategoryDao = jobCategoryDao;
    }

    // ------------------------------------------------------------ 读取(非个人数据,无需登录)

    /** 专业列表(注册页下拉 + 管理端维护页共用)。 */
    public List<Major> listMajors() {
        return majorDao.list();
    }

    /** 技能分类列表(画像维护下拉、管理端技能表单共用)。 */
    public List<SkillCategory> listSkillCategories() {
        return skillCategoryDao.list();
    }

    /** 可选技能列表(学生画像维护下拉)。 */
    public List<Skill> listActiveSkills() {
        return skillDao.list(true);
    }

    /** 岗位类别列表(岗位表单、搜索筛选共用)。 */
    public List<JobCategory> listJobCategories() {
        return jobCategoryDao.list();
    }

    /** 管理端技能列表(含分类名,含已停用)。 */
    public List<SkillDao.SkillAdminRow> listSkillsForAdmin(Session session) {
        access.requireRole(session, Role.ADMIN);
        return skillDao.listWithCategory();
    }

    // ------------------------------------------------------------ 技能维护(管理员)

    /** 新增技能 → 返回新 id。 */
    public long createSkill(Session session, String name, Long categoryId, String description) {
        access.requireRole(session, Role.ADMIN);
        ValidationUtils.requireLength(name, "技能名", 1, 50);
        ValidationUtils.requireMaxLength(description, "技能描述", 200);
        if (categoryId != null) {
            requireSkillCategory(categoryId);
        }
        if (skillDao.existsByName(name.trim(), 0)) {
            throw new ValidationException("该技能已存在");
        }
        return tx.inTransaction(conn -> skillDao.insert(conn, name.trim(), categoryId,
                trimOrNull(description)));
    }

    /** 修改技能(名称/分类/描述)。 */
    public void updateSkill(Session session, long id, String name, Long categoryId,
                            String description) {
        access.requireRole(session, Role.ADMIN);
        if (skillDao.findById(id).isEmpty()) {
            throw new ValidationException("技能不存在");
        }
        ValidationUtils.requireLength(name, "技能名", 1, 50);
        ValidationUtils.requireMaxLength(description, "技能描述", 200);
        if (categoryId != null) {
            requireSkillCategory(categoryId);
        }
        if (skillDao.existsByName(name.trim(), id)) {
            throw new ValidationException("该技能已存在");
        }
        tx.inTransaction(conn -> {
            skillDao.update(conn, id, name.trim(), categoryId, trimOrNull(description));
            return null;
        });
    }

    /** 技能启用/停用(停用后不再出现在画像可选项)。 */
    public void setSkillStatus(Session session, long id, SkillStatus status) {
        access.requireRole(session, Role.ADMIN);
        if (status == null) {
            throw new ValidationException("请选择技能状态");
        }
        if (skillDao.findById(id).isEmpty()) {
            throw new ValidationException("技能不存在");
        }
        tx.inTransaction(conn -> {
            skillDao.updateStatus(conn, id, status);
            return null;
        });
    }

    // ------------------------------------------------------------ 专业维护(管理员)

    public long createMajor(Session session, String name, String category) {
        access.requireRole(session, Role.ADMIN);
        ValidationUtils.requireLength(name, "专业名", 1, 50);
        ValidationUtils.requireLength(category, "专业门类", 1, 30);
        if (majorDao.existsByName(name.trim(), 0)) {
            throw new ValidationException("该专业已存在");
        }
        return tx.inTransaction(conn -> majorDao.insert(conn, name.trim(), category.trim()));
    }

    public void updateMajor(Session session, long id, String name, String category) {
        access.requireRole(session, Role.ADMIN);
        if (majorDao.findById(id).isEmpty()) {
            throw new ValidationException("专业不存在");
        }
        ValidationUtils.requireLength(name, "专业名", 1, 50);
        ValidationUtils.requireLength(category, "专业门类", 1, 30);
        if (majorDao.existsByName(name.trim(), id)) {
            throw new ValidationException("该专业已存在");
        }
        tx.inTransaction(conn -> {
            majorDao.update(conn, id, name.trim(), category.trim());
            return null;
        });
    }

    // ------------------------------------------------------------ 岗位类别维护(管理员)

    public long createJobCategory(Session session, String name, String description) {
        access.requireRole(session, Role.ADMIN);
        ValidationUtils.requireLength(name, "岗位类别名", 1, 50);
        ValidationUtils.requireMaxLength(description, "类别描述", 200);
        if (jobCategoryDao.existsByName(name.trim(), 0)) {
            throw new ValidationException("该岗位类别已存在");
        }
        return tx.inTransaction(conn ->
                jobCategoryDao.insert(conn, name.trim(), trimOrNull(description)));
    }

    public void updateJobCategory(Session session, long id, String name, String description) {
        access.requireRole(session, Role.ADMIN);
        if (jobCategoryDao.findById(id).isEmpty()) {
            throw new ValidationException("岗位类别不存在");
        }
        ValidationUtils.requireLength(name, "岗位类别名", 1, 50);
        ValidationUtils.requireMaxLength(description, "类别描述", 200);
        if (jobCategoryDao.existsByName(name.trim(), id)) {
            throw new ValidationException("该岗位类别已存在");
        }
        tx.inTransaction(conn -> {
            jobCategoryDao.update(conn, id, name.trim(), trimOrNull(description));
            return null;
        });
    }

    // ------------------------------------------------------------ 内部

    private void requireSkillCategory(long categoryId) {
        boolean found = skillCategoryDao.list().stream()
                .anyMatch(c -> c.id() == categoryId);
        if (!found) {
            throw new ValidationException("技能分类不存在");
        }
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }
}