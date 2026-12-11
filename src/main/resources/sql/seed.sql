-- SkillMatch 种子数据(应用 SchemaInitializer 共用;手工初始化亦可用)
-- 由 scripts/sync-sql.sh 从 db/seed.sql 派生,请勿手改

-- ============================================================
-- SkillMatch 种子数据 v1.0(字典与岗位)
-- 依据《SkillMatch 技术方案》附录 C(C.2-C.6、C.9)
--
-- 内容:专业、技能分类、技能、岗位分类、岗位 J01-J13、岗位技能、
--       岗位专业要求、学习资源。
-- 注意:
--   1) 本文件不含用户与学生数据 —— 演示账号由 DataSeeder 生成,
--      口令在代码内以 PBKDF2 哈希后写入(种子 SQL 里不出现明文口令);
--   2) 所有用人单位名、岗位、人物均为虚构课程演示数据;
--   3) 运行前提:schema.sql 刚建好的空库。
--
-- 已知问题修复(对应交接包 HANDOFF.md「已知未修的设计问题」):
--   #6 技能数量按 70 个落实(文档原表实际只有 69 个);
--   #7 新增技能 Pandas(大数据类),满足 J04 必需技能;
--   #3 J01 的 Redis / Linux 最低等级定为 3(文档原为 2),
--      使演示学生张三(Redis 2、Linux 2)呈现可见缺口,
--      与附录 G 演示脚本「技能约 39/45、缺口 Redis、Linux」对齐。
-- ============================================================


-- ------------------------------------------------------------
-- C.2 专业(10 个)
-- ------------------------------------------------------------
INSERT INTO majors (id, name, category) VALUES
  (1,  '计算机科学与技术',      '计算机类'),
  (2,  '软件工程',              '计算机类'),
  (3,  '网络工程',              '计算机类'),
  (4,  '物联网工程',            '计算机类'),
  (5,  '数据科学与大数据技术',  '计算机类'),
  (6,  '人工智能',              '计算机类'),
  (7,  '信息安全',              '计算机类'),
  (8,  '电子信息工程',          '电子信息类'),
  (9,  '通信工程',              '电子信息类'),
  (10, '数字媒体技术',          '计算机类');

-- ------------------------------------------------------------
-- C.4 技能分类(11 个)
-- ------------------------------------------------------------
INSERT INTO skill_categories (id, name, sort_order) VALUES
  (1,  '编程语言',     1),
  (2,  '后端技术',     2),
  (3,  '前端技术',     3),
  (4,  '数据库',       4),
  (5,  '大数据',       5),
  (6,  '人工智能',     6),
  (7,  '测试',         7),
  (8,  '运维与部署',   8),
  (9,  '工具与方法',   9),
  (10, '硬件与嵌入式', 10),
  (11, '软技能',       11);

-- ------------------------------------------------------------
-- C.4 技能(70 个,等级口径 1 了解 / 2 会用 / 3 熟悉 / 4 熟练 / 5 精通)
-- ------------------------------------------------------------
INSERT INTO skills (id, name, category_id) VALUES
  -- 编程语言
  (1,  'Java',         1),
  (2,  'Python',       1),
  (3,  'C',             1),
  (4,  'C++',           1),
  (5,  'JavaScript',   1),
  (6,  'TypeScript',   1),
  (7,  'Go',            1),
  (8,  'SQL',           1),
  -- 后端技术
  (9,  'Spring Boot',   2),
  (10, 'Spring Cloud',  2),
  (11, 'MyBatis',       2),
  (12, 'RESTful API',  2),
  (13, 'Node.js',       2),
  (14, 'Django',        2),
  (15, 'Redis',         2),
  (16, 'RabbitMQ',      2),
  (17, 'Kafka',         2),
  -- 前端技术
  (18, 'HTML',          3),
  (19, 'CSS',           3),
  (20, 'React',         3),
  (21, 'Vue',           3),
  (22, '小程序开发',    3),
  (23, 'UI设计',        3),
  -- 数据库
  (24, 'MySQL',         4),
  (25, 'MongoDB',      4),
  (26, 'PostgreSQL',   4),
  (27, '数据库设计',    4),
  (28, 'SQL优化',       4),
  -- 大数据
  (29, 'Hadoop',        5),
  (30, 'Spark',         5),
  (31, 'Flink',         5),
  (32, 'Hive',          5),
  (33, '数据仓库',      5),
  (34, 'Excel',         5),
  (35, '数据可视化',    5),
  (36, 'Pandas',        5),
  -- 人工智能
  (37, '机器学习',      6),
  (38, '深度学习',      6),
  (39, 'PyTorch',       6),
  (40, 'TensorFlow',    6),
  (41, 'scikit-learn',  6),
  (42, 'NLP',           6),
  (43, '计算机视觉',    6),
  -- 测试
  (44, 'JUnit',         7),
  (45, 'Selenium',      7),
  (46, 'Postman',       7),
  (47, '自动化测试',    7),
  (48, '性能测试',       7),
  -- 运维与部署
  (49, 'Linux',         8),
  (50, 'Docker',        8),
  (51, 'Kubernetes',    8),
  (52, 'Nginx',         8),
  (53, 'CI/CD',         8),
  (54, '云计算',        8),
  -- 工具与方法
  (55, 'Git',           9),
  (56, 'Maven',         9),
  (57, 'IDEA',          9),
  (58, '数据结构',      9),
  (59, '算法',          9),
  (60, '计算机网络',    9),
  (61, '操作系统',      9),
  (62, '英语',          9),
  (63, '原型设计',      9),
  -- 硬件与嵌入式
  (64, '嵌入式开发',    10),
  -- 软技能
  (65, '沟通表达',      11),
  (66, '团队协作',      11),
  (67, '项目管理',      11),
  (68, '文档写作',      11),
  (69, '学习能力',      11),
  (70, '内容运营',      11);

-- ------------------------------------------------------------
-- C.3 岗位类别(10 个)
-- ------------------------------------------------------------
INSERT INTO job_categories (id, name, description) VALUES
  (1,  '后端开发', '服务端接口设计与开发'),
  (2,  '前端开发', 'Web 页面与交互开发'),
  (3,  '全栈开发', '前后端全流程开发'),
  (4,  '测试开发', '测试用例设计与自动化测试'),
  (5,  '算法工程', '机器学习算法研究与落地'),
  (6,  '数据分析', '业务数据提取、分析与可视化'),
  (7,  '运维开发', '基础设施运维与自动化工具开发'),
  (8,  '产品经理', '需求管理与产品方案设计'),
  (9,  '运营',     '内容策划与用户运营'),
  (10, '嵌入式开发', '智能硬件嵌入式软件');

-- ------------------------------------------------------------
-- C.6 岗位(J01-J10 已发布;J11-J13 为管理员工作流演示:
-- J11/J12 草稿可演示「发布」,J13 已归档)
-- ------------------------------------------------------------
INSERT INTO jobs (id, title, category_id, company_name, city,
                  salary_min, salary_max, education_requirement,
                  graduation_year_min, graduation_year_max,
                  description, responsibilities,
                  employment_type, work_mode, status, source, published_at) VALUES
  (1, 'Java 后端开发实习生', 1, '星图科技', '东莞', 4000, 6000, 'BACHELOR', 2026, 2028,
   '参与用人单位核心业务系统的后端开发,在导师指导下完成接口设计与编码、单元测试和缺陷修复,学习生产级 Java 服务的开发与协作流程。',
   '参与需求评审与技术方案讨论;编写 RESTful 接口与数据库访问代码;编写单元测试并跟进缺陷修复;编写技术文档。',
   'INTERNSHIP', 'ONSITE', 'PUBLISHED', 'SEED', '2026-12-01 09:00:00'),

  (2, '软件测试实习生', 4, '智测实验室', '东莞', 3500, 5000, 'BACHELOR', 2026, 2028,
   '协助测试团队完成 Web 服务的功能测试与接口测试,编写测试用例与缺陷报告,参与自动化测试脚本的维护与编写。',
   '编写并执行测试用例;使用 Postman 进行接口测试;提交并跟踪缺陷;参与自动化测试脚本编写。',
   'INTERNSHIP', 'ONSITE', 'PUBLISHED', 'SEED', '2026-12-02 10:00:00'),

  (3, '前端开发实习生', 2, '云桥软件', '广州', 5000, 7000, 'BACHELOR', 2026, 2028,
   '参与用人单位产品的前端页面开发,基于 Vue 完成组件编写与页面交互实现,配合设计师与后端工程师完成接口联调与体验优化。',
   '依据设计稿实现页面与交互;编写可复用的 Vue 组件;配合后端完成接口联调;参与代码评审。',
   'INTERNSHIP', 'HYBRID', 'PUBLISHED', 'SEED', '2026-12-01 14:00:00'),

  (4, '数据分析实习生', 6, '慧眼数据', '深圳', 5000, 7000, 'BACHELOR', 2026, 2028,
   '协助数据团队完成业务数据的提取、清洗与分析,使用 Python 与 SQL 处理数据集,输出分析报告与可视化图表,支持业务决策。',
   '编写 SQL 提取业务数据;使用 Python/Pandas 完成数据清洗与分析;制作数据可视化报表;撰写分析结论。',
   'INTERNSHIP', 'ONSITE', 'PUBLISHED', 'SEED', '2026-12-03 09:30:00'),

  (5, '算法实习生', 5, '远航智能', '深圳', 6000, 9000, 'BACHELOR', 2026, 2028,
   '参与机器学习模型的调研、训练与评估,在算法工程师指导下完成数据实验与效果对比,学习工业界模型从数据到上线的完整流程。',
   '调研论文与开源方案;清洗训练数据并完成模型训练与调参;编写评估脚本对比模型效果;整理实验报告。',
   'INTERNSHIP', 'ONSITE', 'PUBLISHED', 'SEED', '2026-12-02 15:00:00'),

  (6, '运维开发实习生', 7, '磐石运维', '广州', 4500, 6000, 'BACHELOR', 2026, 2028,
   '参与用人单位基础设施的日常运维与自动化工具开发,学习 Docker 容器化部署与 CI/CD 流水线搭建,保障线上服务稳定运行。',
   '排查服务日志与网络问题;编写 Shell/Python 自动化脚本;维护 Docker 镜像与部署脚本;参与值班与故障复盘。',
   'INTERNSHIP', 'ONSITE', 'PUBLISHED', 'SEED', '2026-12-03 11:00:00'),

  (7, '嵌入式软件开发工程师(初级)', 10, '风陵科技', '东莞', 5000, 7000, 'BACHELOR', 2026, 2028,
   '负责智能硬件产品的嵌入式软件设计与开发,完成模块编码、调试与单元测试,配合硬件工程师完成整机联调与可靠性验证。',
   '完成嵌入式模块的 C/C++ 编码;编写通信协议处理代码;配合硬件联调与问题定位;编写设计文档与测试报告。',
   'FULL_TIME', 'ONSITE', 'PUBLISHED', 'SEED', '2026-11-28 10:00:00'),

  (8, '产品经理助理', 8, '原点产品', '广州', 5000, 6500, 'BACHELOR', 2026, 2028,
   '协助产品经理完成需求收集与整理、竞品分析与原型绘制,参与产品方案讨论与文档撰写,跟进版本迭代事项。',
   '收集整理用户反馈与需求;撰写 PRD 与流程图;绘制产品原型;跟进开发进度并组织验收。',
   'INTERNSHIP', 'HYBRID', 'PUBLISHED', 'SEED', '2026-12-04 09:00:00'),

  (9, '全栈开发实习生', 3, '极致体验工作室', '深圳', 6000, 8000, 'BACHELOR', 2026, 2028,
   '参与工作室内部产品从原型到上线的全流程开发,前后端均有涉猎,在资深工程师指导下完成完整功能闭环。',
   '使用 Java/Spring Boot 完成后端接口;使用 Vue 完成前端页面;完成功能自测与联调;参与上线部署。',
   'INTERNSHIP', 'HYBRID', 'PUBLISHED', 'SEED', '2026-12-04 14:00:00'),

  (10, '运营实习生', 9, '拾光文化', '东莞', 4000, 5500, 'ANY', 2026, 2028,
   '协助运营团队完成内容策划与数据整理,基于数据反馈优化内容方向,适合对内容与数据都感兴趣的同学。',
   '协助内容策划与发布;整理运营数据并输出周报;基于数据提出内容优化建议;协助用户社群维护。',
   'INTERNSHIP', 'REMOTE', 'PUBLISHED', 'SEED', '2026-12-05 10:00:00'),

  -- 草稿:供管理员「发布」流程演示(J11 学历要求硕士,发布后可演示学历不匹配的影响)
  (11, '量化研究实习生', 5, '远航智能', '深圳', 7000, 10000, 'MASTER', 2026, 2028,
   '协助量化策略研究,完成因子挖掘与回测实验,使用 Python 处理行情数据并撰写研究报告。',
   '清洗行情数据;实现并回测交易因子;撰写研究报告。',
   'INTERNSHIP', 'ONSITE', 'DRAFT', 'SEED', NULL),

  -- 草稿:供管理员「发布 / 编辑 / 删除」流程演示
  (12, '游戏服务端开发实习生', 1, '鲲鹏游戏', '广州', 5000, 8000, 'BACHELOR', 2026, 2028,
   '参与手游服务端功能开发,完成玩法逻辑编码与性能优化,学习高并发服务的架构设计。',
   '实现玩法服务端逻辑;编写单元测试与压测脚本;参与性能优化。',
   'INTERNSHIP', 'ONSITE', 'DRAFT', 'SEED', NULL),

  -- 已归档:出现在岗位管理列表,不参与推荐
  (13, 'Java 开发工程师(企业信息系统)', 1, '恒基信息', '东莞', 4500, 6000, 'BACHELOR', 2026, 2027,
   '参与企业管理信息系统的 Java 开发与维护,完成模块编码、测试与上线支持。',
   '完成模块编码与自测;修复线上问题;编写用户操作手册。',
   'FULL_TIME', 'ONSITE', 'ARCHIVED', 'SEED', '2026-10-15 09:00:00');

-- ------------------------------------------------------------
-- C.6 岗位技能要求(importance / min_level / weight)
-- ------------------------------------------------------------
INSERT INTO job_skills (job_id, skill_id, importance, min_level, weight) VALUES
  -- J01 Java 后端开发实习生
  (1, 1,  'REQUIRED',  3, 3.0),   -- Java
  (1, 24, 'REQUIRED',  3, 2.0),   -- MySQL
  (1, 9,  'REQUIRED',  2, 2.0),   -- Spring Boot
  (1, 15, 'REQUIRED',  3, 1.5),   -- Redis(定为 3 级,见文件头说明)
  (1, 55, 'PREFERRED', 2, 1.0),   -- Git
  (1, 49, 'PREFERRED', 3, 1.0),   -- Linux(定为 3 级,见文件头说明)
  (1, 16, 'PREFERRED', 2, 1.0),   -- RabbitMQ

  -- J02 软件测试实习生
  (2, 1,  'REQUIRED',  2, 2.0),   -- Java
  (2, 24, 'REQUIRED',  2, 1.5),   -- MySQL
  (2, 44, 'REQUIRED',  2, 2.0),   -- JUnit
  (2, 46, 'REQUIRED',  2, 1.5),   -- Postman
  (2, 45, 'PREFERRED', 2, 1.0),   -- Selenium
  (2, 49, 'PREFERRED', 2, 1.0),   -- Linux
  (2, 47, 'PREFERRED', 2, 1.0),   -- 自动化测试

  -- J03 前端开发实习生
  (3, 5,  'REQUIRED',  3, 3.0),   -- JavaScript
  (3, 18, 'REQUIRED', 3, 2.0),   -- HTML
  (3, 19, 'REQUIRED',  3, 2.0),   -- CSS
  (3, 21, 'REQUIRED',  2, 2.0),   -- Vue
  (3, 6,  'PREFERRED', 2, 1.0),   -- TypeScript
  (3, 22, 'PREFERRED', 2, 1.0),   -- 小程序开发
  (3, 23, 'PREFERRED', 2, 1.0),   -- UI设计

  -- J04 数据分析实习生
  (4, 8,  'REQUIRED',  3, 3.0),   -- SQL
  (4, 2,  'REQUIRED',  3, 3.0),   -- Python
  (4, 36, 'REQUIRED',  2, 2.0),   -- Pandas(本种子新增的技能)
  (4, 34, 'REQUIRED',  2, 1.0),   -- Excel
  (4, 30, 'PREFERRED', 2, 1.0),   -- Spark
  (4, 35, 'PREFERRED', 2, 1.0),   -- 数据可视化
  (4, 33, 'PREFERRED', 2, 1.0),   -- 数据仓库

  -- J05 算法实习生
  (5, 2,  'REQUIRED',  3, 3.0),   -- Python
  (5, 37, 'REQUIRED',  3, 3.0),   -- 机器学习
  (5, 39, 'REQUIRED',  2, 2.0),   -- PyTorch
  (5, 59, 'REQUIRED',  2, 2.0),   -- 算法
  (5, 38, 'PREFERRED', 2, 1.0),   -- 深度学习
  (5, 42, 'PREFERRED', 2, 1.0),   -- NLP
  (5, 43, 'PREFERRED', 2, 1.0),   -- 计算机视觉

  -- J06 运维开发实习生
  (6, 49, 'REQUIRED',  3, 3.0),   -- Linux
  (6, 50, 'REQUIRED',  2, 2.0),   -- Docker
  (6, 24, 'REQUIRED',  2, 1.0),   -- MySQL
  (6, 60, 'REQUIRED',  2, 2.0),   -- 计算机网络
  (6, 51, 'PREFERRED', 2, 1.0),   -- Kubernetes
  (6, 52, 'PREFERRED', 2, 1.0),   -- Nginx
  (6, 53, 'PREFERRED', 2, 1.0),   -- CI/CD

  -- J07 嵌入式软件开发工程师(初级)
  (7, 3,  'REQUIRED',  3, 3.0),   -- C
  (7, 4,  'REQUIRED',  2, 2.0),   -- C++
  (7, 58, 'REQUIRED',  2, 2.0),   -- 数据结构
  (7, 60, 'REQUIRED',  2, 2.0),   -- 计算机网络
  (7, 49, 'PREFERRED', 2, 1.0),   -- Linux
  (7, 55, 'PREFERRED', 2, 1.0),   -- Git
  (7, 64, 'PREFERRED', 2, 1.0),   -- 嵌入式开发

  -- J08 产品经理助理
  (8, 65, 'REQUIRED',  3, 3.0),   -- 沟通表达
  (8, 68, 'REQUIRED',  3, 3.0),   -- 文档写作
  (8, 67, 'REQUIRED',  2, 2.0),   -- 项目管理
  (8, 8,  'PREFERRED', 2, 1.0),   -- SQL
  (8, 63, 'PREFERRED', 2, 1.0),   -- 原型设计
  (8, 62, 'PREFERRED', 2, 1.0),   -- 英语

  -- J09 全栈开发实习生
  (9, 1,  'REQUIRED',  3, 3.0),   -- Java
  (9, 5,  'REQUIRED',  3, 3.0),   -- JavaScript
  (9, 24, 'REQUIRED',  3, 2.0),   -- MySQL
  (9, 9,  'REQUIRED',  2, 2.0),   -- Spring Boot
  (9, 21, 'REQUIRED',  2, 2.0),   -- Vue
  (9, 20, 'PREFERRED', 2, 1.0),   -- React
  (9, 15, 'PREFERRED', 2, 1.0),   -- Redis
  (9, 50, 'PREFERRED', 2, 1.0),   -- Docker

  -- J10 运营实习生
  (10, 68, 'REQUIRED',  2, 1.0),  -- 文档写作
  (10, 65, 'REQUIRED',  2, 1.0),  -- 沟通表达
  (10, 8,  'REQUIRED',  2, 1.0),  -- SQL
  (10, 70, 'PREFERRED', 2, 1.0),  -- 内容运营
  (10, 62, 'PREFERRED', 2, 1.0),  -- 英语
  (10, 35, 'PREFERRED', 2, 1.0),  -- 数据可视化

  -- J11 量化研究实习生(草稿)
  (11, 2,  'REQUIRED',  3, 3.0),  -- Python
  (11, 8,  'REQUIRED',  3, 2.0),  -- SQL
  (11, 59, 'REQUIRED',  3, 2.0),  -- 算法
  (11, 30, 'PREFERRED', 2, 1.0),  -- Spark
  (11, 15, 'PREFERRED', 2, 1.0),  -- Redis

  -- J12 游戏服务端开发实习生(草稿)
  (12, 1,  'REQUIRED',  3, 3.0),  -- Java
  (12, 24, 'REQUIRED',  3, 2.0),  -- MySQL
  (12, 15, 'REQUIRED',  2, 2.0),  -- Redis
  (12, 49, 'REQUIRED',  2, 2.0),  -- Linux
  (12, 7,  'PREFERRED', 2, 1.0),  -- Go
  (12, 50, 'PREFERRED', 2, 1.0),  -- Docker
  (12, 16, 'PREFERRED', 2, 1.0),  -- RabbitMQ

  -- J13 Java 开发工程师(企业信息系统,已归档)
  (13, 1,  'REQUIRED',  2, 2.0),  -- Java
  (13, 24, 'REQUIRED',  2, 2.0),  -- MySQL
  (13, 11, 'REQUIRED',  2, 2.0),  -- MyBatis
  (13, 15, 'PREFERRED', 2, 1.0),  -- Redis
  (13, 55, 'PREFERRED', 2, 1.0);  -- Git

-- ------------------------------------------------------------
-- C.6 岗位专业要求
-- ------------------------------------------------------------
INSERT INTO job_majors (job_id, major_id, requirement_type) VALUES
  -- J01:必需 计科/软工;优先 网工/物联网
  (1, 1, 'REQUIRED'), (1, 2, 'REQUIRED'),
  (1, 3, 'PREFERRED'), (1, 4, 'PREFERRED'),
  -- J02:必需 计科/软工;优先 网工
  (2, 1, 'REQUIRED'), (2, 2, 'REQUIRED'), (2, 3, 'PREFERRED'),
  -- J03:必需 计科/软工;优先 数字媒体
  (3, 1, 'REQUIRED'), (3, 2, 'REQUIRED'), (3, 10, 'PREFERRED'),
  -- J04:必需 大数据;优先 计科/人工智能
  (4, 5, 'REQUIRED'), (4, 1, 'PREFERRED'), (4, 6, 'PREFERRED'),
  -- J05:必需 人工智能;优先 计科/软工
  (5, 6, 'REQUIRED'), (5, 1, 'PREFERRED'), (5, 2, 'PREFERRED'),
  -- J06:必需 计科/网工;优先 物联网/通信
  (6, 1, 'REQUIRED'), (6, 3, 'REQUIRED'),
  (6, 4, 'PREFERRED'), (6, 9, 'PREFERRED'),
  -- J07:必需 电子信息/通信;优先 物联网/计科
  (7, 8, 'REQUIRED'), (7, 9, 'REQUIRED'),
  (7, 4, 'PREFERRED'), (7, 1, 'PREFERRED'),
  -- J08:不限必需专业,优先 计科/软工/数字媒体
  (8, 1, 'PREFERRED'), (8, 2, 'PREFERRED'), (8, 10, 'PREFERRED'),
  -- J09:必需 计科/软工;优先 数字媒体
  (9, 1, 'REQUIRED'), (9, 2, 'REQUIRED'), (9, 10, 'PREFERRED'),
  -- J10:完全不限专业(不设置岗位专业要求)
  -- J11:必需 人工智能/大数据;优先 计科
  (11, 6, 'REQUIRED'), (11, 5, 'REQUIRED'), (11, 1, 'PREFERRED'),
  -- J12:必需 计科/软工;优先 网工
  (12, 1, 'REQUIRED'), (12, 2, 'REQUIRED'), (12, 3, 'PREFERRED'),
  -- J13:必需 计科/软工
  (13, 1, 'REQUIRED'), (13, 2, 'REQUIRED');

-- ------------------------------------------------------------
-- C.9 学习资源(12 条,标题与课程演示数据一致,均为虚构)
-- ------------------------------------------------------------
INSERT INTO learning_resources (id, skill_id, title, type, difficulty, estimated_hours) VALUES
  (1,  1,  'Java 语言基础与面向对象',       'COURSE',   'BEGINNER',     20),
  (2,  1,  'Java 集合框架与异常处理专题',   'COURSE',   'INTERMEDIATE', 12),
  (3,  24, 'MySQL 基础与 SQL 实战',          'COURSE',   'BEGINNER',     16),
  (4,  24, 'MySQL 索引与查询优化',           'DOC',      'INTERMEDIATE', 10),
  (5,  9,  'Spring Boot 入门实战',          'COURSE',   'BEGINNER',     24),
  (6,  15, 'Redis 核心概念与实践',           'VIDEO',    'BEGINNER',     8),
  (7,  5,  'JavaScript 现代教程',           'DOC',      'BEGINNER',     18),
  (8,  21, 'Vue 3 项目实战',                 'PROJECT',  'INTERMEDIATE', 20),
  (9,  2,  'Python 数据分析基础',           'COURSE',   'BEGINNER',     16),
  (10, 8,  'SQL 进阶:窗口函数与 CTE',       'DOC',      'INTERMEDIATE', 10),
  (11, 55, 'Git 与团队协作',                'VIDEO',    'BEGINNER',     4),
  (12, 49, 'Linux 基础命令与 Shell 入门',   'COURSE',   'BEGINNER',     12);-- ------------------------------------------------------------
-- G. 技能图谱种子(v3.0:别名 + 先修/相关/共现;技能 id 经字典名字解析)
-- 与 /sql/graph_tables.sql 的种子段一致;INSERT IGNORE 幂等可重复执行
-- ------------------------------------------------------------

-- ------------------------------------------------------------
-- 种子:技能别名(名字归一化入口;技能 id 经 skills 字典解析)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'SpringBoot', 'SEED' FROM skills WHERE name = 'Spring Boot';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'Vue.js', 'SEED' FROM skills WHERE name = 'Vue';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'VueJS', 'SEED' FROM skills WHERE name = 'Vue';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'NodeJS', 'SEED' FROM skills WHERE name = 'Node.js';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'sklearn', 'SEED' FROM skills WHERE name = 'scikit-learn';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'JS', 'SEED' FROM skills WHERE name = 'JavaScript';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'K8S', 'SEED' FROM skills WHERE name = 'Kubernetes';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'golang', 'SEED' FROM skills WHERE name = 'Go';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, 'Postgres', 'SEED' FROM skills WHERE name = 'PostgreSQL';
INSERT IGNORE INTO skill_aliases (skill_id, alias, source)
SELECT id, '消息队列', 'SEED' FROM skills WHERE name = 'RabbitMQ';

-- ------------------------------------------------------------
-- 种子:PREREQUISITE 先修关系(有向,33 条;语言→框架 / 数据库 / 运维 / 基础→AI / 大数据 / 测试 / 前端链)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Boot';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'MyBatis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Cloud';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'RESTful API';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'JUnit';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Pandas';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Django';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'PyTorch';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'TensorFlow';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'scikit-learn';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'React';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JavaScript' AND t.name = 'Node.js';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'TypeScript' AND t.name = 'React';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'C' AND t.name = 'C++';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = 'PostgreSQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '数据库设计' AND t.name = 'SQL优化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Docker';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Nginx';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Kubernetes';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '数据结构' AND t.name = '算法';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '算法' AND t.name = '机器学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = 'PyTorch';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = 'NLP';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = '深度学习' AND t.name = '计算机视觉';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Spark';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = 'Flink';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Hive';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Selenium' AND t.name = '自动化测试';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'PREREQUISITE', 1.00, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = '小程序开发';

-- ------------------------------------------------------------
-- 种子:RELATED 相关技能(无向,30 条;每对存一行,0.4~0.8)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'HTML' AND t.name = 'CSS';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'React' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JUnit' AND t.name = 'Postman';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Git' AND t.name = 'CI/CD';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = '计算机网络' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Redis' AND t.name = 'MongoDB';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'Spring Cloud';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MyBatis' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Node.js' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = '小程序开发';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Pandas' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Excel' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = 'NLP';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = '机器学习' AND t.name = '计算机视觉';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'PyTorch' AND t.name = 'TensorFlow';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Hive';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = '数据仓库';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = '云计算';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Kubernetes' AND t.name = '云计算';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Nginx' AND t.name = 'Docker';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MongoDB' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'UI设计' AND t.name = '原型设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Selenium' AND t.name = '性能测试';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = '沟通表达' AND t.name = '团队协作';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = '团队协作' AND t.name = '项目管理';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Linux' AND t.name = 'Git';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'SQL' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'RELATED', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'C' AND t.name = '嵌入式开发';

-- ------------------------------------------------------------
-- 种子:CO_OCCURS 共现技能(无向,32 条;岗位技能列表中常一起出现)
-- ------------------------------------------------------------
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.90, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.80, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Spring Boot';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'MyBatis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'Redis';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Java' AND t.name = 'Kafka';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Vue' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'React' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'HTML' AND t.name = 'Vue';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'CSS' AND t.name = 'JavaScript';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'Pandas';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = 'SQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Python' AND t.name = '机器学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Pandas' AND t.name = '数据可视化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'PyTorch' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'TensorFlow' AND t.name = '深度学习';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Hadoop' AND t.name = 'Spark';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spark' AND t.name = 'Flink';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Flink' AND t.name = 'Kafka';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Kubernetes';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Docker' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Nginx' AND t.name = 'Linux';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Git' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.50, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'IDEA' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'JUnit' AND t.name = 'Maven';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = '数据库设计';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.70, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'MySQL' AND t.name = 'SQL优化';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.60, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Spring Boot' AND t.name = 'MySQL';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.40, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'Redis' AND t.name = 'RabbitMQ';
INSERT IGNORE INTO skill_relations (from_skill_id, to_skill_id, relation_type, weight, source)
SELECT f.id, t.id, 'CO_OCCURS', 0.40, 'SEED' FROM skills f JOIN skills t
  ON f.name = 'NLP' AND t.name = '计算机视觉';
