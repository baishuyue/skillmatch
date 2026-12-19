package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.User;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyLongWrapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** FX-thread state for one authenticated admin login, shared by successive account pages. */
final class AccountStatusEdits {
    private static final long PENDING = 0;
    private final Map<Long, Claim> claims = new HashMap<>();
    private final ReadOnlyLongWrapper revision = new ReadOnlyLongWrapper();

    static final class Claim {
        private final long userId;
        private long completedAt = PENDING;

        private Claim(long userId) {
            this.userId = userId;
        }
    }

    ReadOnlyLongProperty revision() {
        return revision.getReadOnlyProperty();
    }

    boolean blocked(long userId) {
        return claims.containsKey(userId);
    }

    boolean pending(long userId) {
        Claim claim = claims.get(userId);
        return claim != null && claim.completedAt == PENDING;
    }

    Claim begin(long userId) {
        if (blocked(userId)) return null;
        Claim claim = new Claim(userId);
        claims.put(userId, claim);
        revision.set(revision.get() + 1);
        return claim;
    }

    void cancel(Claim claim) {
        if (claims.remove(claim.userId, claim)) revision.set(revision.get() + 1);
    }

    void complete(Claim claim) {
        if (claims.get(claim.userId) != claim) return;
        claim.completedAt = revision.get() + 1;
        revision.set(claim.completedAt);
    }

    long readWatermark() {
        return revision.get();
    }

    void reconcile(long watermark, List<User> rows) {
        boolean changed = false;
        // Only a successful read started after completion and containing this ID can unblock it.
        for (User row : rows) {
            Claim claim = claims.get(row.id());
            if (claim != null && claim.completedAt != PENDING && claim.completedAt <= watermark) {
                claims.remove(row.id());
                changed = true;
            }
        }
        if (changed) revision.set(revision.get() + 1);
    }
}
