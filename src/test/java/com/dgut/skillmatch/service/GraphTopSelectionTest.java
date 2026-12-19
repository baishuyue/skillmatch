package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.recommendation.MatchComparator;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GraphTopSelectionTest {
    private MatchResult row(long job, int score, int confidence) {
        BigDecimal s = BigDecimal.valueOf(score), c = BigDecimal.valueOf(confidence, 3);
        return new MatchResult(9, 12, job, s, s, s, s, s, s, c, MatchLevel.MEDIUM,
                "strength " + job, "gap " + job, "explanation " + job, null);
    }

    @Test void sameOrderedFullRowsForEveryLimitAndInputOrder() {
        List<MatchResult> in = new ArrayList<>();
        Map<Long, LocalDateTime> dates = new HashMap<>();
        for (int i = 0; i < 120; i++) {
            long id = (1L << 32) + i;
            in.add(row(id, i % 3, i % 4));
            if (i % 5 != 0) dates.put(id, LocalDateTime.of(2026, 1, 1 + i % 2, 0, 0));
        }
        Comparator<MatchResult> order = MatchComparator.byScore(dates);
        for (int pass = 0; pass < 3; pass++) {
            Collections.shuffle(in, new Random(73 + pass));
            for (int k : List.of(0, 1, 10, 119, 120, 130)) {
                List<MatchResult> expected = in.stream().sorted(order).limit(k).toList();
                var actual = RecommendationService.selectGraphTop(in, k, order, Function.identity());
                assertEquals(expected, actual);
                for (int i = 0; i < expected.size(); i++) assertSame(expected.get(i), actual.get(i));
            }
        }
        assertTrue(RecommendationService.selectGraphTop(List.<MatchResult>of(), 10, order,
                Function.identity()).isEmpty());
    }

    @Test void totalTiesRemainStableEvenWhenWorseItemsAreEvicted() {
        var in = List.of("9a", "5a", "5b", "5c", "9b", "1a", "1b", "2a");
        Comparator<String> key = Comparator.comparingInt(s -> s.charAt(0));
        assertEquals(List.of("1a", "1b", "2a", "5a"),
                RecommendationService.selectGraphTop(in, 4, key, Function.identity()));
    }

    @Test void errorAtAnUnselectedJobIsNotMaskedEvenWithZeroLimit() {
        for (int limit : List.of(0, 1, 5, 8, -1)) {
            AtomicInteger calls = new AtomicInteger();
            var marker = new IllegalStateException("bad explanation");
            assertSame(marker, assertThrows(IllegalStateException.class, () ->
                    RecommendationService.selectGraphTop(List.of(1, 2, 3, 4, 99), limit,
                            Comparator.<Integer>naturalOrder(), x -> {
                                calls.incrementAndGet();
                                if (x == 99) throw marker;
                                return x;
                            })));
            assertEquals(5, calls.get());
        }
    }

    @Test void invalidNegativeLimitStillComputesThenFails() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> RecommendationService.selectGraphTop(
                List.of(1, 2, 3), -1, Comparator.<Integer>naturalOrder(), x -> { calls.incrementAndGet(); return x; }));
        assertEquals(3, calls.get());
    }
}
