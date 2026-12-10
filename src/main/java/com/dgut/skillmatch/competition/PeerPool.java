package com.dgut.skillmatch.competition;

import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.Major;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 模拟同伴池(高级功能设计 §3.2):真实演示学生(4 名,由服务层从库内读取)
 * + 合成同伴(按专业/方向/年级随机生成,固定随机种子,确定性可测)。
 *
 * <p>合成规模 120 名,在设计的 100-200 区间内;所有合成同伴只做聚合统计,
 * 页面不展示个人姓名。规模与种子是课程演示口径,登记在 implementation-notes。
 */
public final class PeerPool {

    /** 固定随机种子:同一库表结构下每次生成完全一致(确定性验证)。 */
    public static final long SEED = 20261211L;

    /** 合成同伴数量(设计区间 100-200,取 120)。 */
    public static final int SYNTHETIC_COUNT = 120;

    /** 合成年级取值域(真实演示学生均为 2024级,含于其中)。 */
    public static final List<String> GRADES =
            List.of("2022级", "2023级", "2024级", "2025级", "2026级");

    private PeerPool() {
    }

    /**
     * 模拟同伴画像:目标岗位六维原始量(未加权),
     * majorId/directionId/grade 供专业/方向/年级筛选。
     */
    public record Peer(String name, Long majorId, Long directionId, String grade,
                       double targetJobCoverage, double skillLevel,
                       int completeProjects, boolean internship,
                       int certificates, double preferenceMatch) {
    }

    /**
     * 生成合成同伴(固定种子确定性):专业取 majors 字典、方向取岗位类别字典,
     * 年级取 GRADES;六维原始量在合理区间内随机
     * (技能等级 0.2-1.0、0-3 个完整项目、约六成有实习、0-3 张证书)。
     */
    public static List<Peer> syntheticPeers(List<Major> majors, List<JobCategory> categories) {
        Random random = new Random(SEED);
        List<Peer> peers = new ArrayList<>(SYNTHETIC_COUNT);
        for (int i = 1; i <= SYNTHETIC_COUNT; i++) {
            Major major = majors.get(random.nextInt(majors.size()));
            JobCategory category = categories.get(random.nextInt(categories.size()));
            String grade = GRADES.get(random.nextInt(GRADES.size()));
            peers.add(new Peer("模拟同伴" + i, major.id(), category.id(), grade,
                    round2(random.nextDouble()),
                    round2(0.2 + 0.8 * random.nextDouble()),
                    random.nextInt(4),
                    random.nextDouble() < 0.6,
                    random.nextInt(4),
                    round2(random.nextDouble())));
        }
        return List.copyOf(peers);
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}