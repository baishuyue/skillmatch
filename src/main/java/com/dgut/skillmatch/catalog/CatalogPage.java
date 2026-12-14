package com.dgut.skillmatch.catalog;

import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;

import java.util.List;
import java.util.Objects;

/** 只读目录契约。与桌面 DAO 解耦，不能直接序列化完整岗位、用户或业务实体。 */
public record CatalogPage(List<Item> items, Long nextAfter) {
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 50;

    public record Item(long id, String title, String companyName, String city,
                       EmploymentType employmentType, WorkMode workMode) {
        public Item {
            if (id <= 0) throw new IllegalArgumentException("invalid id");
            Objects.requireNonNull(title);
            Objects.requireNonNull(companyName);
            Objects.requireNonNull(city);
            Objects.requireNonNull(employmentType);
            Objects.requireNonNull(workMode);
        }
    }

    public CatalogPage {
        items = List.copyOf(items);
        if (items.size() > MAX_LIMIT) throw new IllegalArgumentException("page too large");
        long previous = 0;
        for (var item : items) {
            if (item.id() <= previous) throw new IllegalArgumentException("unordered page");
            previous = item.id();
        }
        if (nextAfter != null && (items.isEmpty() || nextAfter != previous)) {
            throw new IllegalArgumentException("invalid cursor");
        }
    }

    public record Window(long after, int limit) {
        public Window {
            if (after < 0 || limit < 1 || limit > MAX_LIMIT) {
                throw new IllegalArgumentException("invalid page");
            }
        }
    }
}
