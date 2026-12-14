package com.dgut.skillmatch.recommendation;

/**
 * 编辑示例，用来理解项目既有的五档量表，不是招聘方原话、评分依据或用户能力认证。
 * 只使用完整技能名，不能由子串、邻居技能或岗位名称猜测雇主要求。
 */
public final class SkillTaskGuide {
    private SkillTaskGuide() {}

    public record Task(String work, String proof) {}

    public static String action(int level) {
        return switch (level) {
            case 1 -> "讲清用途";
            case 2 -> "跟着做";
            case 3 -> "独立完成";
            case 4 -> "排查异常";
            case 5 -> "评估取舍";
            default -> "待核对";
        };
    }

    public static Task of(String name, int level) {
        Task example = example(name);
        return switch (level) {
            case 1 -> new Task("说说为什么要" + example.work() + "。", "举一个适用的场景，说清输入和预期结果。");
            case 2 -> new Task("参考示例，" + example.work() + "。", "记录关键步骤并对照样例检查结果，标出需要帮助的地方。");
            case 3 -> new Task("独立" + example.work() + "。", example.proof() + "。");
            case 4 -> new Task("独立" + example.work() + "，再排查一次异常。", example.proof() + "，说明异常原因并复验。");
            case 5 -> new Task("用两种方法" + example.work() + "，比较各自的代价。", example.proof() + "，解释限制、取舍和适用场景。");
            default -> new Task("先对照原岗位核实目标。", "量表信息不完整，不能据此判断。");
        };
    }

    /** 首选待核对的未填项，其次是最高权重的明确差距，最后给已符合项准备作品。 */
    public static java.util.Optional<RequirementAudit.Skill> first(RequirementAudit audit) {
        return ActionGuidance.first(audit);
    }

    /** 显式资格问题不能被练习提示掩盖；先核实资格，再决定是否准备技能。 */
    public static String priority(RequirementAudit audit) {
        if (audit.tier() == RequirementAudit.Tier.CONFLICT
                || audit.education().status() == RequirementAudit.Status.VERIFY
                || audit.graduation().status() == RequirementAudit.Status.VERIFY
                || audit.major().status() == RequirementAudit.Status.VERIFY || audit.required().isEmpty()) {
            return RequirementGuidance.advice(audit);
        }
        return "";
    }

    private static Task example(String name) {
        return switch (name == null ? "" : name) {
            case "Redis" -> new Task("给岗位查询加缓存，并在岗位下架时清掉旧缓存", "用查询日志证明重复请求命中缓存、下架后查不到旧岗位");
            case "Java", "Go", "Spring Boot", "Django", "Node.js", "RESTful API" ->
                    new Task("实现一个岗位分页查询接口", "展示空结果、末页和重复请求的测试记录");
            case "MyBatis" -> new Task("把岗位查询结果映射成对象", "比对原始行和对象字段，检查空值与关联结果");
            case "Spring Cloud" -> new Task("让岗位页调用一个独立的目录服务", "展示正常响应和服务不可用时的提示");
            case "Kafka", "RabbitMQ" -> new Task("用消息同步岗位下架状态", "演示重复消息不会重复处理，并保存状态变化记录");
            case "SQL", "MySQL", "PostgreSQL", "Hive" -> new Task("关联岗位与技能表，统计每个岗位的技能数", "用手算结果核对查询，覆盖重复行和零技能岗位");
            case "数据库设计", "MongoDB" -> new Task("为岗位与技能设计存储结构", "展示样例数据、关联查询和重复记录的处理");
            case "SQL优化" -> new Task("缩短一条岗位筛选查询的耗时", "记录同一数据集上改动前后的执行计划、耗时与结果核对");
            case "JavaScript", "TypeScript", "React", "Vue", "小程序开发" ->
                    new Task("做一个输入即刷新的岗位搜索框", "演示连续输入时只显示最后一次查询的结果");
            case "HTML", "CSS" -> new Task("实现自适应宽度的岗位卡片", "保留长标题、窄屏、键盘操作下的截图");
            case "UI设计", "原型设计" -> new Task("为筛选岗位设计可操作的原型", "展示用户找到目标岗位的步骤与改版前后对照");
            case "Python", "Excel", "Pandas" -> new Task("清洗岗位样表，处理空值和重复行", "展示去重前后行数，再手工抽查两条记录");
            case "Hadoop", "Spark", "Flink", "数据仓库" -> new Task("按城市汇总每天新增的岗位", "核对明细与汇总，说明怎样避免重复计数");
            case "数据可视化" -> new Task("绘制近一周岗位数量变化图", "附上数据来源、日期范围和可复算的原始计数");
            case "深度学习", "机器学习", "PyTorch", "TensorFlow", "scikit-learn", "NLP" ->
                    new Task("在公开样本上训练一个分类模型", "固定验证集，与简单基线比较并解释一条错判");
            case "计算机视觉" -> new Task("用公开图片做分类实验", "保存验证集结果和一组容易混淆的图片示例");
            case "C", "C++", "数据结构" -> new Task("实现固定容量的循环队列", "记录空队列、满队列和循环读写的测试结果");
            case "算法" -> new Task("从一组岗位中筛出得分最高的几项", "用手算结果验证排序，说明同分和空列表的处理");
            case "JUnit", "Postman", "自动化测试", "Selenium" ->
                    new Task("给岗位搜索编写可重复执行的测试", "展示正常、空结果和错误输入的预期与实测对照");
            case "性能测试" -> new Task("在本地模拟岗位查询高峰", "记录并发数、总请求数、成功数、延迟和恢复时间");
            case "Docker", "Linux", "Kubernetes", "云计算" ->
                    new Task("在隔离环境部署一个查询服务", "写出可复现的启动步骤，展示重启后的查询结果");
            case "Nginx" -> new Task("为本地目录服务配置请求转发", "展示转发前后的请求路径及结果对照");
            case "CI/CD", "Maven", "IDEA" -> new Task("把项目的编译和测试连成一次可复用的操作", "保存干净环境下的构建日志和测试结果");
            case "Git" -> new Task("用分支提交一项小改动并合并", "展示代码差异、提交记录与合并后的测试结果");
            case "计算机网络" -> new Task("梳理一次岗位查询的请求和响应", "画出正常和超时两种时序，说明如何确认恢复");
            case "操作系统" -> new Task("分析一个本地程序的资源占用", "对照空闲与执行任务时的内存和处理器读数");
            case "ROS 2", "ROS2" -> new Task("在本地用两个节点发布和订阅模拟温度数据", "保存话题记录，对照发送和接收的序号与读数");
            case "PLC" -> new Task("在离线仿真器中按模拟传感器信号统计工件数量", "对照输入时序和计数表，确认持续为高的信号只计一次");
            case "CAD", "AutoCAD", "机械制图" -> new Task("绘制带孔支架的三视图并标注尺寸", "保存图纸，对照基准尺寸检查孔位和三视图是否一致");
            case "机械设计", "SolidWorks" -> new Task("为一个桌面收纳盒设计盒盖和配合结构", "保留装配图，记录开合过程中的干涉检查结果");
            case "质量管理", "质量控制" -> new Task("按给定公差复核一批模拟尺寸记录", "保留逐件判定表，用上下限及越界样例核对判定结果");
            case "嵌入式开发" -> new Task("在模拟器中实现按键切换指示灯", "展示连续按键的预期与实际状态记录");
            case "英语" -> new Task("用英文介绍一项自己做过的项目", "保留讲稿，讲清个人贡献与结果");
            case "沟通表达", "团队协作", "项目管理" -> new Task("把一个含糊的功能需求拆成可交付的小任务", "展示责任分工、验收条件与反馈记录");
            case "文档写作", "内容运营" -> new Task("写一份首次使用岗位筛选的图文说明", "记录试读者卡住的地方，并展示改稿前后的差异");
            case "学习能力" -> new Task("学习一项新工具并用它完成一个小任务", "展示从查阅资料、尝试到验证结果的过程");
            default -> new Task("完成一项与岗位职责对应的小任务", "请先核对岗位原文，再记录步骤与可复查的结果");
        };
    }
}
