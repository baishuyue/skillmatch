package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.eval.SyntheticIntentSlate.SyntheticSnapshot;
import com.dgut.skillmatch.recommendation.IntentShortlist.Band;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;

/** Offline engineering comparison only. No persisted runs, external inputs or production switch. */
final class IntentWindowShadow {
    private IntentWindowShadow() {}

    enum State {
        EVALUATED, INVALID_ARGUMENT, NO_REVIEWED_SNAPSHOT, INVALID_SNAPSHOT, NOT_CONFIGURED, NO_ELIGIBLE_JOBS
    }

    record Counts(int reviewedVisibleTotal, int head, int focus, int review, int other, int conflict,
                  int originalHeadConflict, int baselineShown, int shadowShown, int recovered,
                  boolean emptyWithRecoverableFocus, boolean noFocus) {}

    record Outcome(State state, Counts counts) {
        String report() {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("scope", "SYNTHETIC_ONLY");
            fields.put("auto_promote", false);
            fields.put("state", state.name());
            if (counts != null) fields.put("counts", counts);
            return JsonUtils.toJson(fields);
        }
    }

    static Outcome compare(SyntheticSnapshot snapshot, int k) {
        if (k <= 0) return new Outcome(State.INVALID_ARGUMENT, null);
        if (snapshot == null) return new Outcome(State.NO_REVIEWED_SNAPSHOT, null);
        if (!snapshot.complete()) return new Outcome(State.INVALID_SNAPSHOT, null);
        if (!snapshot.configured()) return new Outcome(State.NOT_CONFIGURED, null);
        if (snapshot.ordered().isEmpty()) return new Outcome(State.NO_ELIGIBLE_JOBS, null);
        var bands = snapshot.ordered().stream().map(SyntheticIntentSlate.Ranked::classify).toList();
        return new Outcome(State.EVALUATED, select(bands, k).counts());
    }

    /** One-based original ranks for internal assertions only. The report never exports them. */
    record Selection(List<Integer> baseline, List<Integer> shadow, Counts counts) {
        Selection {
            baseline = List.copyOf(baseline);
            shadow = List.copyOf(shadow);
        }
    }

    static Selection select(List<Band> bands, int k) {
        if (k <= 0) throw new IllegalArgumentException("k");
        int head = Math.min(k, bands.size());
        var baseline = new ArrayList<Integer>();
        var shadow = new ArrayList<Integer>();
        int focus = 0, review = 0, other = 0, conflict = 0, headConflict = 0;
        int rank = 0;
        for (var band : bands) {
            rank++;
            switch (band) {
                case FOCUS -> {
                    focus++;
                    if (rank <= head) baseline.add(rank);   // A: prefix, then filter
                    if (shadow.size() < k) shadow.add(rank); // B: filter, then prefix
                }
                case REVIEW -> review++;
                case OTHER -> other++;
                case CONFLICT -> {
                    conflict++;
                    if (rank <= head) headConflict++;
                }
            }
        }
        return new Selection(baseline, shadow, new Counts(bands.size(), head, focus, review, other, conflict,
                headConflict, baseline.size(), shadow.size(), shadow.size() - baseline.size(),
                baseline.isEmpty() && !shadow.isEmpty(), focus == 0));
    }
}
