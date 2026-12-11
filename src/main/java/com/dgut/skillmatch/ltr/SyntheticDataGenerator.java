package com.dgut.skillmatch.ltr;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 课程级合成数据生成器(设计 §10)。
 *
 * <p><b>诚实声明</b>:没有真实投递/点击数据,本生成器产出的是
 * <b>合成特征分布</b>,用于验证「Pairwise LR 能否从数据恢复已知偏好规律」;
 * 它不是真实招聘数据,结论不可外推为真实招聘效果。
 *
 * <p>口径:
 * <ul>
 *   <li>200 名学生 × 50 个岗位 = 10,000 个学生-岗位对;</li>
 *   <li>每名学生抽取潜在能力/项目/经历/偏好参数,岗位抽取需求强度/类别/城市/热度参数,
 *       再按与真实流程同构的关系派生 35 维特征(不是直接抄标签);</li>
 *   <li>已知偏好函数 y* = 0.30×必需覆盖 + 0.15×图谱亲和 + 0.15×意向匹配
 *       + 0.10×背景 + 0.10×经历 + 0.10×潜力 + 0.10×文本 + N(0, 0.05),
 *       按 0.75/0.55/0.35 分箱为 3/2/1/0;</li>
 *   <li>训练/验证/测试按<b>学生</b>划分(80%/10%/10%),同一学生不跨集合(设计 §10.4)。</li>
 * </ul>
 */
public final class SyntheticDataGenerator {

    static final int STUDENTS = 200;
    static final int JOBS = 50;
    static final long SEED = 20261211L;

    /** 单个学生-岗位样本(特征 + 0-3 相关度)。 */
    public record Example(FeatureVector features, int label) {
    }

    /** 数据集:按学生分组(每名学生的 50 个岗位样本),三个集合学生互斥。 */
    public record Dataset(List<List<Example>> train, List<List<Example>> valid,
                          List<List<Example>> test) {
        public Dataset {
            train = List.copyOf(train);
            valid = List.copyOf(valid);
            test = List.copyOf(test);
        }

        public List<Example> flatten(List<List<Example>> students) {
            List<Example> out = new ArrayList<>();
            for (List<Example> group : students) {
                out.addAll(group);
            }
            return out;
        }
    }

    private SyntheticDataGenerator() {
    }

    /** 默认规模(200 学生 × 50 岗位 = 10,000 对)。 */
    public static Dataset generate() {
        return generate(STUDENTS, JOBS, SEED);
    }

    public static Dataset generate(int students, int jobs, long seed) {
        Random random = new Random(seed);
        List<List<Example>> all = new ArrayList<>(students);
        for (int s = 0; s < students; s++) {
            all.add(studentPairs(random, jobs));
        }
        int trainEnd = (int) Math.round(students * 0.8);
        int validEnd = trainEnd + (int) Math.round(students * 0.1);
        return new Dataset(
                new ArrayList<>(all.subList(0, trainEnd)),
                new ArrayList<>(all.subList(trainEnd, Math.min(validEnd, students))),
                new ArrayList<>(all.subList(Math.min(validEnd, students), students)));
    }

    private static List<Example> studentPairs(Random random, int jobs) {
        // 学生潜在参数(同一学生跨岗位共享,保证画像一致性)
        double ability = uniform(random, 0.15, 0.95);
        double projectQuality = uniform(random, 0.0, 1.0);
        double experienceLevel = uniform(random, 0.0, 1.0);
        double breadth = uniform(random, 0.0, 1.0);
        double profileCompleteness = uniform(random, 0.2, 1.0);
        double preferenceCompleteness = uniform(random, 0.2, 1.0);
        int preferredCategory = random.nextInt(Math.max(4, jobs / 5));
        int studentEducation = random.nextInt(4);
        int graduationYear = 2026 + random.nextInt(3);
        String preferredCity = "城市" + random.nextInt(5);

        List<Example> examples = new ArrayList<>(jobs);
        for (int j = 0; j < jobs; j++) {
            int jobCategory = random.nextInt(Math.max(4, jobs / 5));
            int jobEducation = random.nextInt(4);
            int jobYearMin = 2026 + random.nextInt(2);
            int jobYearMax = jobYearMin + random.nextInt(3);
            double demand = uniform(random, 0.3, 1.0);
            double popularity = random.nextDouble();
            double freshness = random.nextDouble();

            double required = clamp(ability * (1.25 - 0.45 * demand) + gaussian(random, 0.06));
            double preferred = clamp(required * 0.85 + gaussian(random, 0.08));
            double graphAffinity = clamp(required * 0.75 + 0.15 * breadth + gaussian(random, 0.05));
            double weighted = 0.75 * required + 0.25 * preferred;
            double graphCoverage = clamp(0.75 * graphAffinity + 0.25 * preferred * 0.8);

            double category = jobCategory == preferredCategory ? 1.0 : 0.0;
            String jobCity = "城市" + random.nextInt(5);
            double city = jobCity.equals(preferredCity) ? 1.0 : 0.0;
            double salary = random.nextDouble() < 0.45 ? 1.0 : random.nextDouble() < 0.5 ? 0.5 : 0.0;
            double employment = random.nextDouble() < 0.7 ? 1.0 : random.nextDouble() < 0.5 ? 0.5 : 0.0;
            double remote = random.nextDouble() < 0.7 ? 1.0 : random.nextDouble() < 0.5 ? 0.5 : 0.0;

            double educationMeet = studentEducation >= jobEducation ? 1.0 : 0.0;
            double majorMatch = random.nextDouble() < 0.55 ? 1.0
                    : random.nextDouble() < 0.5 ? 0.5 : 0.0;
            double graduationMatch = graduationYear >= jobYearMin && graduationYear <= jobYearMax
                    ? 1.0 : random.nextDouble() < 0.5 ? 0.5 : 0.0;
            double majorCategory = majorMatch >= 0.5 ? 1.0 : 0.0;

            double relatedProjects = clamp(experienceLevel * 0.8 + gaussian(random, 0.1))
                    * 3.0;
            double relatedInternships = clamp(experienceLevel * 0.7 + gaussian(random, 0.1)) * 2.0;
            double certificateCount = clamp(experienceLevel * 0.6 + gaussian(random, 0.1));
            double experienceDiversity = clamp(experienceLevel + gaussian(random, 0.08));
            double avgSkillLevel = clamp(ability + gaussian(random, 0.05));
            double textSimilarity = clamp(0.55 * required + 0.2 * category + 0.15 * city
                    + gaussian(random, 0.06));
            double jobRequiredCount = uniform(random, 0.2, 1.0);
            double jobPreferredCount = uniform(random, 0.0, 0.8);
            double studentSkillCount = clamp(breadth * 0.8 + ability * 0.2);
            double studentExperienceCount = experienceLevel;

            double[] v = new double[FeatureSchema.SIZE];
            int i = 0;
            v[i++] = required;
            v[i++] = preferred;
            v[i++] = weighted;
            v[i++] = graphAffinity;
            v[i++] = graphCoverage;
            v[i++] = clamp((1.0 - required) * 0.8);
            v[i++] = clamp(1.0 - weighted);
            v[i++] = clamp(1.0 - required);
            v[i++] = clamp(1.0 - graphAffinity);
            v[i++] = clamp(required * 0.9);
            v[i++] = category;
            v[i++] = city;
            v[i++] = salary;
            v[i++] = employment;
            v[i++] = remote;
            v[i++] = majorMatch;
            v[i++] = educationMeet;
            v[i++] = graduationMatch;
            v[i++] = majorCategory;
            v[i++] = relatedProjects / 3.0;
            v[i++] = relatedInternships / 2.0;
            v[i++] = projectQuality;
            v[i++] = experienceDiversity;
            v[i++] = certificateCount;
            v[i++] = breadth;
            v[i++] = avgSkillLevel;
            v[i++] = profileCompleteness;
            v[i++] = preferenceCompleteness;
            v[i++] = textSimilarity;
            v[i++] = popularity;
            v[i++] = freshness;
            v[i++] = jobRequiredCount;
            v[i++] = jobPreferredCount;
            v[i++] = studentSkillCount;
            v[i] = studentExperienceCount;

            double preferenceMatch = 0.4 * category + 0.25 * city
                    + 0.15 * salary + 0.1 * employment + 0.1 * remote;
            double background = 0.5 * majorMatch + 0.3 * educationMeet + 0.2 * graduationMatch;
            double experience = 0.4 * (relatedProjects / 3.0)
                    + 0.3 * (relatedInternships / 2.0)
                    + 0.2 * projectQuality + 0.1 * experienceDiversity;
            double potential = 0.3 * breadth + 0.3 * avgSkillLevel
                    + 0.2 * profileCompleteness + 0.2 * preferenceCompleteness;
            double truth = 0.30 * required + 0.15 * graphAffinity + 0.15 * preferenceMatch
                    + 0.10 * background + 0.10 * experience + 0.10 * potential
                    + 0.10 * textSimilarity + gaussian(random, 0.05);
            int label = truth >= 0.75 ? 3 : truth >= 0.55 ? 2 : truth >= 0.35 ? 1 : 0;
            examples.add(new Example(new FeatureVector(v), label));
        }
        return examples;
    }

    // ------------------------------------------------------------ 工具

    private static double uniform(Random random, double min, double max) {
        return min + (max - min) * random.nextDouble();
    }

    private static double gaussian(Random random, double sigma) {
        return random.nextGaussian() * sigma;
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
