package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/** 一次推荐生成(快照:算法版本 + 画像哈希 + 候选岗位数)。 */
public record RecommendationRun(long id, long studentId, String algorithmVersion,
                                 String profileHash, int candidateCount, int topN,
                                 LocalDateTime createdAt) {
}