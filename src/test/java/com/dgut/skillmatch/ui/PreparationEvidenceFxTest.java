package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static com.dgut.skillmatch.model.EducationRequirement.*;
import static com.dgut.skillmatch.ui.JobThresholdDetailsTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic student snapshots rendered through the same targets() entry as page refresh.
 * Does not establish identity, database integration, or provenance outside this comparison. */
@EnabledIfEnvironmentVariable(named = "SKILLMATCH_FX_TEST", matches = "1")
class PreparationEvidenceFxTest {
    private static <T> T fx(Callable<T> body) throws Exception {
        var task = new FutureTask<>(body);
        try { Platform.startup(task); } catch (IllegalStateException started) { Platform.runLater(task); }
        return task.get(20, TimeUnit.SECONDS);
    }

    private static Card render(Comparison snapshot) {
        var card = JobComparisonPage.targets(snapshot);
        new Scene(new VBox(card), 340, 700);
        card.applyCss();
        card.layout();
        return card;
    }

    private static String note(Card card) {
        var source = (Label) card.lookup("#compare-source-note");
        assertNotNull(source);
        assertTrue(source.isWrapText() && source.isVisible() && source.isManaged());
        assertEquals(1, card.lookupAll("#compare-source-note").size());
        return source.getText();
    }

    private static String basis(Card card, int index) {
        var area = (VBox) card.lookup("#compare-individual-next");
        var entry = (VBox) area.getChildren().get(index + 1);
        var matches = entry.getChildren().stream().filter(Label.class::isInstance).map(Label.class::cast)
                .filter(l -> l.getText().contains("\n判断依据：")).toList();
        assertEquals(1, matches.size());
        return matches.getFirst().getText();
    }

    @Test void showsProvenanceWithoutConflatingSelfReportMissingAndNoRequirements() throws Exception {
        var snapshot = comparison(job(A, ANY, need(2, "Redis", 3)),
                job(B, ANY, new SkillCheck(5, "SQL", RequirementType.REQUIRED, 4, null, Status.UNKNOWN)),
                job(C, ANY));
        fx(() -> {
            var card = render(snapshot);
            assertTrue(note(card).contains("站内岗位记录"));
            assertTrue(note(card).contains("没有逐项对应的招聘方原文或核验日期"));
            assertTrue(note(card).contains("不是招聘方布置的任务"));
            assertTrue(basis(card, 0).contains("你填写的技能自评"));
            assertTrue(basis(card, 1).contains("自评尚未填写"));
            assertTrue(basis(card, 2).contains("不能据此推断招聘方没有要求"));
            return null;
        });
    }

    @Test void distinguishesQualificationFromProofAndLabelsSharedPracticeOnce() throws Exception {
        var noShared = comparison(job(A, MASTER, need(2,"Redis",3)), job(B, ANY,
                new SkillCheck(5,"SQL",RequirementType.REQUIRED,3,4,Status.MET)));
        var shared = comparison(job(A,ANY,need(2,"Redis",3)),job(B,ANY,need(2,"Redis",4)));
        fx(() -> {
            var card = render(noShared);
            assertTrue(basis(card, 0).contains("站内资格记录与你的档案"));
            assertTrue(basis(card, 1).contains("站内必需技能记录"));
            var sharedCard = render(shared);
            assertNull(sharedCard.lookup("#compare-individual-next"));
            assertTrue(note(sharedCard).contains("平台建议"));
            return null;
        });
    }

    private static List<String> visibleEvidence(Card card) {
        var box = (VBox) card.lookup("#compare-missing-requirements");
        assertNotNull(box);
        assertTrue(box.isVisible() && box.isManaged());
        return box.getChildren().stream().map(Label.class::cast).map(Label::getText).toList();
    }

    @Test void distinguishesNoListedSkillsFromPreferredOnlyWithoutSayingNoPracticeNeeded() throws Exception {
        var snapshot = comparison(job(B, ANY, new SkillCheck(5, "SQL", RequirementType.PREFERRED, 4, null, Status.UNKNOWN)),
                job(A, ANY));
        fx(() -> {
            var card = render(snapshot);
            var lines = visibleEvidence(card);
            assertEquals(List.of("A  同名研发岗（单位乙）：目前仅列优先技能，不能当作必需项。",
                    "B  同名研发岗（单位甲）：目前没有技能记录。"), lines.subList(1,3));
            assertTrue(lines.getLast().contains("未列明不等于没有要求"));
            var labels = card.lookupAll(".label").stream().map(Label.class::cast).map(Label::getText).toList();
            assertTrue(labels.stream().anyMatch(s -> s.contains("暂时无法确定共同练习")));
            assertFalse(labels.stream().anyMatch(s -> s.contains("不必为了共用一份作品")));
            return null;
        });
    }

    @Test void sharedPracticeRetainsBothKnownImpactsAndTheThirdUnknownRole() throws Exception {
        var snapshot = comparison(job(C, ANY, need(5,"SQL",3)), job(A, ANY), job(B, ANY, need(5,"SQL",4)));
        fx(() -> {
            var card = render(snapshot);
            var lines = visibleEvidence(card);
            assertEquals(3, lines.size());
            assertEquals("B  同名研发岗（单位甲）：目前没有技能记录。", lines.get(1));
            var exercise = (VBox) card.lookup("#compare-practice-5");
            assertNotNull(exercise);
            assertTrue(exercise.lookupAll(".label").stream().map(Label.class::cast)
                    .anyMatch(l -> l.getText().contains("2 / 3 个已选岗位")));
            return null;
        });
    }

    @Test void missingSelfRatingIsNotMissingEmployerRequirement() throws Exception {
        var snapshot = comparison(job(A, ANY, new SkillCheck(5, "SQL", RequirementType.REQUIRED, 4, null, Status.UNKNOWN)),
                job(B, ANY, need(2, "Redis", 3)));
        fx(() -> {
            var card = render(snapshot);
            assertNull(card.lookup("#compare-missing-requirements"));
            assertTrue(basis(card, 0).contains("尚未填写"));
            return null;
        });
    }

    @Test void doesNotPresentSourcesForANonexistentPreparationPlan() throws Exception {
        var absent = new Comparison(new Profile(false,null,null,null), List.of(), List.of());
        fx(() -> {
            var card = render(absent);
            assertNull(card.lookup("#compare-individual-next"));
            assertNull(card.lookup("#compare-source-note"));
            return null;
        });
    }
}
