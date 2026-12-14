package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.SchemaInitializer;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.llm.LlmService;
import com.dgut.skillmatch.llm.LocalFallbackLlmClient;
import com.dgut.skillmatch.llm.OpenAiCompatibleLlmClient;
import com.dgut.skillmatch.repository.ApplicationEventDao;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobAlertDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobInterestDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.LearningPathDao;
import com.dgut.skillmatch.repository.LearningResourceDao;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.ResumeAnalysisDao;
import com.dgut.skillmatch.repository.SkillCategoryDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.ApplicationTrackerService;
import com.dgut.skillmatch.service.AuditQueryService;
import com.dgut.skillmatch.service.AuthService;
import com.dgut.skillmatch.service.CompetitivenessService;
import com.dgut.skillmatch.service.DashboardService;
import com.dgut.skillmatch.service.DatabaseMonitorService;
import com.dgut.skillmatch.service.DictionaryService;
import com.dgut.skillmatch.service.ExportAuditService;
import com.dgut.skillmatch.service.JobAlertService;
import com.dgut.skillmatch.service.JobComparisonService;
import com.dgut.skillmatch.service.JobCompetitionService;
import com.dgut.skillmatch.service.JobInterestService;
import com.dgut.skillmatch.service.JobService;
import com.dgut.skillmatch.service.LearningPathService;
import com.dgut.skillmatch.service.RecommendationService;
import com.dgut.skillmatch.service.ResumeAnalysisService;
import com.dgut.skillmatch.service.ResumeExportService;
import com.dgut.skillmatch.service.StudentService;
import com.dgut.skillmatch.service.UserService;

/**
 * 装配根(进程唯一):配置 → 连接池 → 事务管理器 → 22 个 DAO → 服务层。
 * 层层手工构造(不引入 Spring,12.3 装配顺序与依赖一目了然)。
 * Navigator 的生命周期晚于 AppContext(在 start() 里创建),经 setNavigator 注入。
 */
public final class AppContext {
    // ------------------------------------------------------------ 配置
    private final AppConfig config;
    private final DbConfig dbConfig;
    private final LlmConfig llmConfig;

    // ------------------------------------------------------------ 基础设施
    private final ConnectionManager connectionManager;
    private final TransactionManager tx;
    private final SchemaInitializer schemaInitializer;

    // ------------------------------------------------------------ DAO
    private final UserDao userDao;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final SkillCategoryDao skillCategoryDao;
    private final SkillDao skillDao;
    private final StudentSkillDao studentSkillDao;
    private final ProjectDao projectDao;
    private final ExperienceDao experienceDao;
    private final CertificateDao certificateDao;
    private final CareerPreferenceDao careerPreferenceDao;
    private final JobDao jobDao;
    private final JobSkillDao jobSkillDao;
    private final JobMajorDao jobMajorDao;
    private final JobCategoryDao jobCategoryDao;
    private final JobAlertDao jobAlertDao;
    private final RecommendationRunDao runDao;
    private final MatchResultDao matchResultDao;
    private final JobInterestDao interestDao;
    private final LearningPathDao learningPathDao;
    private final LearningResourceDao learningResourceDao;
    private final AuditLogDao auditLogDao;
    private final LlmLogDao llmLogDao;
    private final ResumeAnalysisDao resumeAnalysisDao;

    // ------------------------------------------------------------ 服务
    private final AccessService accessService;
    private final AuthService authService;
    private final StudentService studentService;
    private final JobService jobService;
    private final JobComparisonService jobComparisonService;
    private final RecommendationService recommendationService;
    private final JobInterestService interestService;
    private final ApplicationTrackerService applicationTracker;
    private final LearningPathService learningPathService;
    private final DictionaryService dictionaryService;
    private final UserService userService;
    private final DashboardService dashboardService;
    private final DatabaseMonitorService databaseMonitorService;
    private final LlmService llmService;
    private final ResumeAnalysisService resumeAnalysisService;
    private final CompetitivenessService competitivenessService;
    private final JobCompetitionService jobCompetitionService;
    private final JobAlertService jobAlertService;
    private final ResumeExportService resumeExportService;
    private final ExportAuditService exportAuditService;
    private final AuditQueryService auditQueryService;

    private Navigator navigator;

    private AppContext() {
        this.config = AppConfig.load();
        this.dbConfig = config.dbConfig();
        this.llmConfig = config.llmConfig();

        this.connectionManager = new ConnectionManager(dbConfig);
        this.tx = new TransactionManager(connectionManager);
        this.schemaInitializer = new SchemaInitializer(connectionManager);

        // ---- DAO(全部只依赖 ConnectionManager)
        this.userDao = new UserDao(connectionManager);
        this.studentDao = new StudentDao(connectionManager);
        this.majorDao = new MajorDao(connectionManager);
        this.skillCategoryDao = new SkillCategoryDao(connectionManager);
        this.skillDao = new SkillDao(connectionManager);
        this.studentSkillDao = new StudentSkillDao(connectionManager);
        this.projectDao = new ProjectDao(connectionManager);
        this.experienceDao = new ExperienceDao(connectionManager);
        this.certificateDao = new CertificateDao(connectionManager);
        this.careerPreferenceDao = new CareerPreferenceDao(connectionManager);
        this.jobDao = new JobDao(connectionManager);
        this.jobSkillDao = new JobSkillDao(connectionManager);
        this.jobMajorDao = new JobMajorDao(connectionManager);
        this.jobCategoryDao = new JobCategoryDao(connectionManager);
        this.jobAlertDao = new JobAlertDao(connectionManager);
        this.runDao = new RecommendationRunDao(connectionManager);
        this.matchResultDao = new MatchResultDao(connectionManager);
        this.interestDao = new JobInterestDao(connectionManager);
        this.learningPathDao = new LearningPathDao(connectionManager);
        this.learningResourceDao = new LearningResourceDao(connectionManager);
        this.auditLogDao = new AuditLogDao(connectionManager);
        this.llmLogDao = new LlmLogDao(connectionManager);
        this.resumeAnalysisDao = new ResumeAnalysisDao(connectionManager);

        // ---- 服务(依赖 DAO + 事务管理器)
        this.accessService = new AccessService(userDao, studentDao);
        this.databaseMonitorService = new DatabaseMonitorService(connectionManager);
        this.authService = new AuthService(userDao, studentDao, tx);
        this.studentService = new StudentService(accessService, tx, studentDao,
                majorDao, studentSkillDao, skillDao, projectDao, experienceDao,
                certificateDao, careerPreferenceDao, jobCategoryDao, auditLogDao);
        this.jobService = new JobService(accessService, tx, jobDao, jobSkillDao,
                jobMajorDao, jobCategoryDao, skillDao, auditLogDao);
        this.jobComparisonService = new JobComparisonService(accessService, connectionManager);
        this.recommendationService = new RecommendationService(accessService, tx,
                config, studentDao, majorDao, studentSkillDao, projectDao,
                experienceDao, certificateDao, careerPreferenceDao, jobDao,
                jobSkillDao, jobMajorDao, jobCategoryDao, runDao, matchResultDao,
                auditLogDao);
        this.interestService = new JobInterestService(accessService, tx, jobDao,
                interestDao, studentDao);
        this.applicationTracker = new ApplicationTrackerService(accessService, tx,
                studentDao, new ApplicationEventDao(connectionManager));
        this.learningPathService = new LearningPathService(accessService, tx,
                learningPathDao, learningResourceDao, skillDao, studentSkillDao,
                runDao, matchResultDao);
        this.dictionaryService = new DictionaryService(accessService, tx, majorDao,
                skillCategoryDao, skillDao, jobCategoryDao);
        this.userService = new UserService(accessService, tx, userDao, auditLogDao);
        this.dashboardService = new DashboardService(accessService, userDao,
                studentDao, majorDao, skillDao, studentSkillDao, projectDao,
                experienceDao, certificateDao, careerPreferenceDao, jobDao,
                runDao, matchResultDao, auditLogDao, llmLogDao);
        this.llmService = new LlmService(accessService, tx, llmConfig,
                new OpenAiCompatibleLlmClient(llmConfig), new LocalFallbackLlmClient(),
                studentDao, userDao, majorDao, skillDao, studentSkillDao, projectDao,
                experienceDao, certificateDao, jobDao, jobCategoryDao, jobSkillDao,
                runDao, matchResultDao, llmLogDao, auditLogDao);
        this.resumeAnalysisService = new ResumeAnalysisService(accessService, tx,
                studentDao, majorDao, studentSkillDao, projectDao,
                experienceDao, certificateDao, careerPreferenceDao, jobDao,
                jobSkillDao, jobMajorDao, jobCategoryDao, skillDao,
                resumeAnalysisDao, auditLogDao);
        this.competitivenessService = new CompetitivenessService(accessService, tx,
                studentDao, majorDao, studentSkillDao, projectDao,
                experienceDao, certificateDao, careerPreferenceDao, jobDao,
                jobSkillDao, jobMajorDao, jobCategoryDao, auditLogDao);
        this.jobCompetitionService = new JobCompetitionService(accessService, jobDao,
                jobSkillDao, studentDao, majorDao, studentSkillDao, jobCategoryDao);
        this.jobAlertService = new JobAlertService(accessService, tx, jobAlertDao,
                jobCategoryDao, auditLogDao);
        // F-03:简历导出(画像 → Markdown/HTML;保存与审计在页面层两步走)。
        this.resumeExportService = new ResumeExportService(accessService, studentDao,
                majorDao, studentSkillDao, projectDao, experienceDao, certificateDao,
                careerPreferenceDao, jobDao, jobCategoryDao, jobSkillDao);
        // F-06/F-01:导出审计统一入口 + 管理员审计/AI 用量查询。
        this.exportAuditService = new ExportAuditService(accessService, tx, auditLogDao);
        this.auditQueryService = new AuditQueryService(accessService, tx, auditLogDao,
                llmLogDao, exportAuditService);
    }

    public static AppContext create() {
        return new AppContext();
    }

    /** 关闭连接池(应用退出时调用)。 */
    public void shutdown() {
        connectionManager.close();
    }

    public synchronized void setNavigator(Navigator navigator) {
        this.navigator = navigator;
    }

    public Navigator navigator() {
        return navigator;
    }

    // ------------------------------------------------------------ getter

    public AppConfig config() {
        return config;
    }

    public DbConfig dbConfig() {
        return dbConfig;
    }

    public LlmConfig llmConfig() {
        return llmConfig;
    }

    public ConnectionManager connectionManager() {
        return connectionManager;
    }

    public TransactionManager tx() {
        return tx;
    }

    public SchemaInitializer schemaInitializer() {
        return schemaInitializer;
    }

    public UserDao userDao() {
        return userDao;
    }

    public StudentDao studentDao() {
        return studentDao;
    }

    public MajorDao majorDao() {
        return majorDao;
    }

    public SkillCategoryDao skillCategoryDao() {
        return skillCategoryDao;
    }

    public SkillDao skillDao() {
        return skillDao;
    }

    public StudentSkillDao studentSkillDao() {
        return studentSkillDao;
    }

    public ProjectDao projectDao() {
        return projectDao;
    }

    public ExperienceDao experienceDao() {
        return experienceDao;
    }

    public CertificateDao certificateDao() {
        return certificateDao;
    }

    public CareerPreferenceDao careerPreferenceDao() {
        return careerPreferenceDao;
    }

    public JobDao jobDao() {
        return jobDao;
    }

    public JobSkillDao jobSkillDao() {
        return jobSkillDao;
    }

    public JobMajorDao jobMajorDao() {
        return jobMajorDao;
    }

    public JobCategoryDao jobCategoryDao() {
        return jobCategoryDao;
    }

    public RecommendationRunDao runDao() {
        return runDao;
    }

    public MatchResultDao matchResultDao() {
        return matchResultDao;
    }

    public JobInterestDao interestDao() {
        return interestDao;
    }

    public LearningPathDao learningPathDao() {
        return learningPathDao;
    }

    public LearningResourceDao learningResourceDao() {
        return learningResourceDao;
    }

    public AuditLogDao auditLogDao() {
        return auditLogDao;
    }

    public LlmLogDao llmLogDao() {
        return llmLogDao;
    }

    public ResumeAnalysisDao resumeAnalysisDao() {
        return resumeAnalysisDao;
    }

    public AccessService accessService() {
        return accessService;
    }

    public AuthService authService() {
        return authService;
    }

    public StudentService studentService() {
        return studentService;
    }

    public JobService jobService() {
        return jobService;
    }

    public JobComparisonService jobComparisonService() {
        return jobComparisonService;
    }

    public RecommendationService recommendationService() {
        return recommendationService;
    }

    public JobInterestService interestService() {
        return interestService;
    }

    public ApplicationTrackerService applicationTracker() {
        return applicationTracker;
    }

    public LearningPathService learningPathService() {
        return learningPathService;
    }

    public DictionaryService dictionaryService() {
        return dictionaryService;
    }

    public UserService userService() {
        return userService;
    }

    public DatabaseMonitorService databaseMonitorService() {
        return databaseMonitorService;
    }

    public DashboardService dashboardService() {
        return dashboardService;
    }

    public LlmService llmService() {
        return llmService;
    }

    public ResumeAnalysisService resumeAnalysisService() {
        return resumeAnalysisService;
    }

    public CompetitivenessService competitivenessService() {
        return competitivenessService;
    }

    public JobCompetitionService jobCompetitionService() {
        return jobCompetitionService;
    }

    public JobAlertService jobAlertService() {
        return jobAlertService;
    }

    public ResumeExportService resumeExportService() {
        return resumeExportService;
    }

    public ExportAuditService exportAuditService() {
        return exportAuditService;
    }

    public AuditQueryService auditQueryService() {
        return auditQueryService;
    }
}