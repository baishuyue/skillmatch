package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Facts;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Frame;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Receipt;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Scope;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static com.dgut.skillmatch.model.EmploymentType.INTERNSHIP;
import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.model.WorkMode.ONSITE;

/** Synthetic joint reads only. No live profiles, sessions, database or ranking here. */
final class SyntheticPreviewSource {
    private SyntheticPreviewSource() {}

    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 0, 0);
    // Pinned approvals from the M1a fixture, never generated from the current requirements.
    private static final MatchScope.Head A = approved(101, "A",
            "79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e",
            "b7852bd46a26e53a763010d2ffcd38cce97a56b962a6261dfa6805b69d6c2678");
    private static final MatchScope.Head B = approved(102, "B",
            "127bd55e89adf821ee61bc9a90445cdb0025a3da72c54f7fea9098729f66ee77",
            "89c781e5043f07cd2d97ccd1a172d11ca277fc697a542b4b2d2e78113c3a6059");
    private static final MatchScope.Head D = approved(104, "D",
            "1e8bba0caf5d4a26ee982357af55bd2fbdca264264768d5f85fc4261076b0234",
            "5f932f58220fd904f9bd652a89873d0f1703187eb015c1bee02d107e0c8d875a");
    private static final MatchScope.Head E = approved(105, "E",
            "5e3c38b9cf841ff6d8fcac52859765b36ebf70973cfa0e30eccfcc20670ca901",
            "06bafef2d7e811e3ccdc10b53491097f47e6d79ff58fa1048144dbee9aa7678b");

    private static MatchScope.Head approved(long id, String suffix, String content, String requirements) {
        var item = new CatalogPage.Item(id, "合成岗位" + suffix, "合成单位", "东莞", INTERNSHIP, ONSITE);
        return new MatchScope.Head(
                new MatchScope.Terms(item, 41, "开发", 3000, null, "ANY", null, 2027, START),
                new MatchScope.Proof("fixture-m1a", "0102030405060708090A0B0C0D0E0F10", content,
                        "public-" + suffix, START.plusDays(2), "matching-only",
                        "match-" + suffix, START.plusDays(3), requirements));
    }

    private static MatchScope.Skill skill(long id, long skillId, String name) {
        return new MatchScope.Skill(new JobSkill(id, skillId, name, REQUIRED, 2, BigDecimal.ONE), "ACTIVE");
    }

    enum Pool { AB, ABD, ABDE, D_CHANGED }

    static Frame read(long serial, Instant utc, Scope scope, Pool pool) {
        var heads = new ArrayList<>(List.of(A, B));
        var skills = new ArrayList<MatchScope.Skill>();
        var majors = new ArrayList<JobMajor>();
        for (long id : List.of(101L, 102L)) {
            skills.add(skill(id, 11, "X"));
            skills.add(skill(id, 12, "Y"));
            majors.add(new JobMajor(id, 21, "专业甲", "理工", REQUIRED));
            majors.add(new JobMajor(id, 22, "专业乙", "理工", PREFERRED));
        }
        if (pool != Pool.AB) {
            heads.add(D);
            skills.add(skill(104, 11, pool == Pool.D_CHANGED ? "X " : "X"));
        }
        if (pool == Pool.ABDE) heads.add(E);
        try {
            var snapshot = MatchScope.freeze(LocalDateTime.ofInstant(utc, ZoneOffset.UTC),
                    heads.size() + skills.size() + majors.size(), heads, skills, majors);
            var members = new HashMap<Long, Member>();
            snapshot.members().forEach((id, m) -> {
                var p = m.head().proof();
                var receipt = new Receipt(m.head().terms().item().id(), p.source(), p.grant(),
                        p.content(), p.release(), p.released().toInstant(ZoneOffset.UTC),
                        p.matchRights(), p.review(), p.approved().toInstant(ZoneOffset.UTC), p.requirements());
                members.put(id, new Member(m.opening(), m.majors(), receipt));
            });
            return new Frame(serial, snapshot.utc().toInstant(ZoneOffset.UTC), true, new Facts(scope, members));
        } catch (SQLException badFixture) {
            throw new AssertionError(badFixture);
        }
    }
}
