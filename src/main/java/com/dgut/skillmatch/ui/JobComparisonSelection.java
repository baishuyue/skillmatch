package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.repository.JobComparisonDao.Listing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 登录期间保留选中顺序；不缓存自评、计算结果或推荐快照。 */
final class JobComparisonSelection {
    static final int LIMIT = 3;
    private final Map<Long, Listing> selected = new LinkedHashMap<>();

    List<Listing> jobs() {
        return List.copyOf(selected.values());
    }

    List<Long> ids() {
        return List.copyOf(selected.keySet());
    }

    boolean contains(long id) {
        return selected.containsKey(id);
    }

    void add(Listing job) {
        if (selected.size() < LIMIT) {
            selected.putIfAbsent(job.id(), job);
        }
    }

    void remove(long id) {
        selected.remove(id);
    }

    void clear() {
        selected.clear();
    }
}
