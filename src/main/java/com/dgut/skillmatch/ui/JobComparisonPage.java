package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobPreparationPlan;
import com.dgut.skillmatch.service.IndividualPreparation;
import com.dgut.skillmatch.service.JobPreparationPlan.Exercise;
import com.dgut.skillmatch.service.JobComparisonService.UnavailableJobsException;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.dgut.skillmatch.ui.JobComparisonTray.action;

/** 同一份本人画像横向看 2–3 个岗位；只读，不改变推荐、意向或学习路径。 */
final class JobComparisonPage extends Page {
    private final JobComparisonSelection selection;
    private int revision;
    private final VBox result = new VBox(13);

    JobComparisonPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
        selection = sessions.comparison();
    }

    @Override
    protected void build() {
        getStylesheets().add(getClass().getResource("/css/comparison.css").toExternalForm());
        Button skills = action("skills", "查看技能画像", "btn-ghost");
        skills.setOnAction(e -> nav.skills());
        Label note = text("仅本次登录保留选择，不会自动投递或修改档案。", "compare-note");
        HBox.setHgrow(note, Priority.ALWAYS);
        HBox toolbar = new HBox(10, note, skills);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(toolbar, result);
    }

    @Override
    public void refresh() {
        if (selection == null || sessions.comparison() != selection) return;
        int version = ++revision;
        Session owner = sessions.session();
        List<Long> ids = selection.ids();
        result.getChildren().setAll(text("正在核对发布状态和你的技能自评…", "compare-note"));
        UI.db(() -> ctx.jobComparisonService().compare(owner, ids), comparison -> {
            if (version != revision || !nav.isCurrent(this) || sessions.comparison() != selection) return;
            result.getChildren().setAll(targets(comparison, (missing, roleLabel) -> {
                if (nav.isCurrent(this) && sessions.comparison() == selection)
                    nav.reviewMissingSkill(missing, roleLabel);
            }, step -> {
                var resources = new PracticeResourcePanel(step, jobName(comparison, step.jobId()),
                    () -> version == revision && nav.isCurrent(this) && sessions.session() == owner
                            && sessions.comparison() == selection && ids.equals(selection.ids()),
                    () -> {
                        // Re-read the authorized comparison: a new rating, withdrawn role or
                        // qualification change must not turn an old gap into a current task.
                        var fresh = ctx.jobComparisonService().compare(owner, ids);
                        if (!IndividualPreparation.fallback(fresh).contains(step)
                                || !jobName(fresh, step.jobId()).equals(jobName(comparison, step.jobId()))) {
                            return java.util.Optional.empty();
                        }
                        return java.util.Optional.of(ctx.learningResourceDao().listBySkill(step.practice().skillId()));
                    }, this::refresh);
                var role = comparison.jobs().stream().filter(j -> j.jobId() == step.jobId()).findFirst().orElseThrow();
                var entry = new ApplicationTrackerPage.PracticeEntry(ids, step, role.title(), role.company());
                var journal = action("practice-journal-" + step.jobId(), "写我的练习复盘", "btn-ghost");
                journal.setAccessibleText(jobName(comparison, step.jobId()) + "：" + step.practice().skillName() + "，写我的练习复盘");
                journal.setOnAction(e -> {
                    if (version == revision && nav.isCurrent(this) && sessions.session() == owner
                            && sessions.comparison() == selection && ids.equals(selection.ids()))
                        nav.practiceJournal(entry);
                });
                return new VBox(4, resources, journal);
            }), matrix(comparison));
        }, error -> {
            if (version != revision || !nav.isCurrent(this) || sessions.comparison() != selection) return;
            String message = UI.text(error);
            if (error instanceof UnavailableJobsException stale) {
                String unavailable = selection.jobs().stream().filter(j -> stale.jobIds().contains(j.id()))
                        .map(Listing::title).collect(Collectors.joining("、"));
                stale.jobIds().forEach(selection::remove);
                message = "已移除不再招聘的岗位：" + unavailable + "。请返回岗位库重新选择。";
            }
            result.getChildren().setAll(new Card("暂时无法对比", text(message, "error-text")));
        });
    }

    @Override
    void onLeave() {
        ++revision;
        result.getChildren().clear();
    }

    static Card targets(Comparison comparison) {
        return targets(comparison, null, null);
    }

    private static Card targets(Comparison comparison,
            java.util.function.BiConsumer<IndividualPreparation.MissingSkill, String> openReview,
            Function<IndividualPreparation.Step, Node> openPractice) {
        JobPreparationPlan plan = comparison.preparation();
        Card card = new Card("先练哪一项？");
        card.setId("compare-targets");
        if (!plan.notices().isEmpty()) {
            card.getChildren().add(text("先核对这些岗位，暂不计入练习覆盖范围。技能练习不能替代资格条件。", "compare-heading"));
            for (var notice : plan.notices()) {
                String title = jobName(comparison, notice.jobId());
                if (!notice.conflicts().isEmpty()) {
                    card.getChildren().add(text(title + "  ·  条件不符：" + String.join("；", notice.conflicts()), "compare-below"));
                }
                if (!notice.verify().isEmpty()) {
                    card.getChildren().add(text(title + "  ·  待核实：" + String.join("；", notice.verify()), "compare-unknown"));
                }
            }
        }

        var unlisted = comparison.jobs().stream().filter(job -> job.requiredCount() == 0).toList();
        if (!unlisted.isEmpty()) {
            var evidence = new VBox(3);
            evidence.setId("compare-missing-requirements");
            evidence.getChildren().add(text("这些岗位的必需技能还没列明", "compare-heading"));
            for (var job : unlisted) {
                boolean hasPreferred = job.skills().stream().anyMatch(s -> s.importance() == RequirementType.PREFERRED);
                evidence.getChildren().add(text(jobName(comparison, job.jobId()) + "：" + (hasPreferred
                        ? "目前仅列优先技能，不能当作必需项。" : "目前没有技能记录。"), "compare-note"));
            }
            evidence.getChildren().add(text("未列明不等于没有要求。可点下方岗位名查看职责，再以招聘方说明为准；"
                    + "在核实前，无法判断这些岗位是否也需要同一项练习。", "compare-note"));
            card.getChildren().add(evidence);
        }

        if (plan.exercises().isEmpty()) {
            String reason;
            if (!comparison.profile().present()) {
                reason = "暂无你的技能画像，仅展示岗位条件，不能判断个人练习需求。";
            } else if (plan.selected() - plan.notices().size() < 2) {
                reason = "可一起规划的岗位不足两个。先看岗位详情核对条件，或换一个岗位对比。";
            } else if (!plan.missingSkills().isEmpty()) {
                reason = "已自评的必需项里没有共同差距。还可到技能画像补评："
                        + String.join("、", plan.missingSkills().stream().limit(3).toList()) + "。未评不代表不会。";
            } else if (!unlisted.isEmpty()) {
                reason = "现有岗位记录不足，暂时无法确定共同练习。";
            } else {
                reason = "暂无两个岗位都需要补的必需技能，不必为了共用一份作品额外练习。";
            }
            card.getChildren().add(text(reason, "compare-note"));
            if (comparison.profile().present()) {
                var perJob = new VBox(8);
                perJob.setId("compare-individual-next");
                perJob.getChildren().add(text("分别准备这几个岗位", "compare-heading"));
                for (var step : IndividualPreparation.fallback(comparison)) {
                    var entry = new VBox(3);
                    entry.setMinWidth(0);
                    entry.getChildren().addAll(
                            text(jobName(comparison, step.jobId()), "compare-heading"),
                            text(step.reason() + "\n" + step.basis(), "compare-note"),
                            text(step.action(), "compare-goal-note"));
                    if (!step.proof().isEmpty()) entry.getChildren().add(text("验收：" + step.proof(), "compare-note"));
                    if (openReview != null && step.missing() != null) {
                        var missing = step.missing();
                        var roleLabel = jobName(comparison, step.jobId());
                        var review = action("self-check-" + step.jobId(), "自评「" + missing.name() + "」", "btn-ghost");
                        review.setAccessibleText(roleLabel + "：自评" + missing.name());
                        review.setOnAction(e -> openReview.accept(missing, roleLabel));
                        entry.getChildren().add(review);
                    }
                    if (openPractice != null && step.practice() != null) {
                        entry.getChildren().add(openPractice.apply(step));
                    }
                    perJob.getChildren().add(entry);
                }
                card.getChildren().addAll(sourceNote(), perJob);
            }
            return card;
        }

        card.getChildren().addAll(sourceNote(), exercise(comparison, plan, plan.exercises().getFirst()));
        if (plan.exercises().size() > 1) {
            Button more = action("more-practice", "查看其他练习", "btn-ghost");
            VBox others = new VBox(10);
            others.setVisible(false);
            others.managedProperty().bind(others.visibleProperty());
            plan.exercises().stream().skip(1).forEach(ex ->
                    others.getChildren().add(exercise(comparison, plan, ex)));
            more.setOnAction(e -> {
                others.setVisible(!others.isVisible());
                more.setText(others.isVisible() ? "收起其他练习" : "查看其他练习");
            });
            card.getChildren().addAll(more, others);
        }
        card.getChildren().add(text("优先选择每提升一档能补上更多岗位必需项的练习。不计未评和优先项。"
                + "练习建议根据自评推算，不代表已达标或符合全部条件。", "compare-note"));
        return card;
    }

    // The authorized comparison snapshot carries neither per-requirement quotes nor verification dates.
    // The publication time or last review of a reference link would not verify a particular requirement.
    private static Label sourceNote() {
        Label note = text("要求来自站内岗位记录。本页没有逐项对应的招聘方原文或核验日期。"
                + "练习和作品是平台建议，不是招聘方布置的任务。", "compare-note");
        note.setId("compare-source-note");
        return note;
    }

    private static VBox exercise(Comparison comparison, JobPreparationPlan plan, Exercise exercise) {
        var goal = exercise.target();
        VBox block = new VBox(6);
        block.setId("compare-practice-" + goal.skillId());
        VBox summary = new VBox(3,
                text(goal.skillName() + "   " + SkillTaskGuide.action(goal.currentLevel())
                        + " → " + SkillTaskGuide.action(goal.targetLevel()), "compare-goal-skill"),
                text("若达到目标，可补上 " + exercise.impacts().size() + " / " + plan.selected()
                        + " 个已选岗位的这一项要求", "compare-goal-note"));
        summary.getStyleClass().add("compare-goal");
        block.getChildren().addAll(summary,
                text("练习建议  " + exercise.task().work(), "compare-heading"),
                text("如何验收  " + exercise.task().proof(), "compare-goal-note"));
        for (var impact : exercise.impacts()) {
            block.getChildren().add(text(jobName(comparison, impact.jobId()) + "  ·  其余必需技能："
                    + impact.remainingGaps() + " 项待提升，" + impact.unassessed() + " 项未评", "compare-note"));
        }
        block.getChildren().add(thresholdDetails(comparison, plan, exercise));
        return block;
    }

    private static TitledPane thresholdDetails(Comparison comparison, JobPreparationPlan plan, Exercise exercise) {
        VBox content = new VBox(5);
        content.setMinWidth(0);
        content.setPadding(new Insets(8, 12, 10, 12));
        JobThresholdDetails.from(comparison, plan, exercise).ifPresentOrElse(details -> {
            content.getChildren().addAll(
                    text("本人自评：" + level(details.selfLevel()), "compare-note"),
                    text("共同练习目标：" + level(details.targetLevel()), "compare-heading"));
            for (var row : details.thresholds()) {
                content.getChildren().add(text(letter(row.selectionIndex()) + "  " + row.title() + "（"
                        + row.company() + "） · 此项最低要求：" + level(row.minimum()), "compare-note"));
            }
            content.getChildren().add(text("岗位条件按站内量表展示，具体要求请查看岗位详情。"
                    + "达到这一项不代表符合全部条件。", "compare-note"));
        }, () -> content.getChildren().add(text("暂时无法核对各岗门槛，请查看岗位详情。", "compare-note")));

        var details = new TitledPane("查看各岗门槛", content);
        details.getStyleClass().add("compare-thresholds");
        details.setAccessibleText(exercise.target().skillName() + " · 查看各岗门槛");
        details.setAnimated(false);
        details.setExpanded(false);
        details.setMinWidth(0);
        details.setMaxWidth(Double.MAX_VALUE);
        return details;
    }

    private static String level(int value) {
        return SkillTaskGuide.action(value) + "（第 " + value + " 档）";
    }

    private static String jobName(Comparison comparison, long id) {
        var jobs = comparison.jobs();
        for (int i = 0; i < jobs.size(); i++) {
            var job = jobs.get(i);
            if (job.jobId() == id) return letter(i) + "  " + job.title() + "（" + job.company() + "）";
        }
        throw new IllegalArgumentException("岗位不在本次对比中");
    }

    private Card matrix(Comparison data) {
        GridPane grid = new GridPane();
        grid.setId("compare-matrix");
        grid.setVgap(2);
        grid.setHgap(3);
        ColumnConstraints stub = new ColumnConstraints();
        stub.setPercentWidth(17);
        grid.getColumnConstraints().add(stub);
        for (int i = 0; i < data.jobs().size(); i++) {
            ColumnConstraints job = new ColumnConstraints();
            job.setPercentWidth(83.0 / data.jobs().size());
            grid.getColumnConstraints().add(job);
        }
        grid.add(text("已发布岗位", "compare-stub"), 0, 0);
        for (int i = 0; i < data.jobs().size(); i++) {
            ComparedJob job = data.jobs().get(i);
            Button details = action("detail-" + job.jobId(), letter(i) + "   " + job.title() + "  ›", "compare-stop");
            details.setOnAction(e -> nav.jobDetail(job.jobId()));
            details.setAccessibleText("查看岗位详情 " + job.title() + " · " + job.company());
            details.setWrapText(true);
            details.setMinWidth(0);
            details.setMaxWidth(Double.MAX_VALUE);
            details.setMaxHeight(Double.MAX_VALUE);
            grid.add(details, i + 1, 0);
        }
        row(grid, data.jobs(), "单位", ComparedJob::company);
        row(grid, data.jobs(), "工作方式", job -> job.city() + " · " + job.listing().mode().label()
                + " · " + job.listing().employment().label());
        row(grid, data.jobs(), "月薪（元）", job -> salary(job.listing()));
        row(grid, data.jobs(), "学历 / 届别", job -> education(job.listing()));
        row(grid, data.jobs(), "必需项统计", job -> job.requiredCount() == 0 ? "未列必需技能"
                : "已达" + job.metCount() + " · 待提升" + job.belowCount() + " · 未评" + job.unknownCount());
        skills(grid, data.jobs(), RequirementType.REQUIRED);
        skills(grid, data.jobs(), RequirementType.PREFERRED);
        return new Card("岗位与技能明细", text(profileText(data.profile()), "compare-note"),
                text("下方动作是 SkillMatch 对技能的自查提示，非用人单位原话。未自评不代表不会。", "compare-note"), grid);
    }

    private static void row(GridPane grid, List<ComparedJob> jobs, String name,
                            Function<ComparedJob, String> value) {
        int row = grid.getRowCount();
        grid.add(text(name, "compare-stub"), 0, row);
        for (int i = 0; i < jobs.size(); i++) {
            grid.add(text(value.apply(jobs.get(i)), "compare-cell"), i + 1, row);
        }
    }

    /** 同名技能在不同岗位可能分别是必需和优先，两组分开列出，不合并成一种重要性。 */
    private static void skills(GridPane grid, List<ComparedJob> jobs, RequirementType type) {
        Map<Long, SkillCheck[]> rows = new TreeMap<>();
        for (int i = 0; i < jobs.size(); i++) {
            for (SkillCheck skill : jobs.get(i).skills()) {
                if (skill.importance() == type) {
                    rows.computeIfAbsent(skill.skillId(), id -> new SkillCheck[jobs.size()])[i] = skill;
                }
            }
        }
        String title = type == RequirementType.REQUIRED ? "必需技能" : "优先技能";
        int header = grid.getRowCount();
        if (rows.isEmpty()) {
            grid.add(text(title + "   /   暂未列出", "compare-section"), 0, header, jobs.size() + 1, 1);
            return;
        }
        // 长表滚动后顶部岗位名会离开视野，在每组开头重复列标。
        grid.add(text(title, "compare-section"), 0, header);
        for (int i = 0; i < jobs.size(); i++) {
            grid.add(text(letter(i) + "  " + jobs.get(i).title(), "compare-section"), i + 1, header);
        }
        for (SkillCheck[] checks : rows.values()) {
            int row = grid.getRowCount();
            SkillCheck first = Arrays.stream(checks).filter(Objects::nonNull).findFirst().orElseThrow();
            grid.add(text(first.skillName(), "compare-stub"), 0, row);
            for (int i = 0; i < checks.length; i++) {
                SkillCheck check = checks[i];
                Label cell;
                if (check == null) {
                    cell = text("未列此项", "compare-absent");
                } else {
                    String required = SkillTaskGuide.action(check.requiredLevel());
                    cell = switch (check.status()) {
                        case MET -> text("目标：" + required + "\n自评已达 · " + SkillTaskGuide.action(check.currentLevel()), "compare-met");
                        case BELOW -> text("目标：" + required + "\n当前：" + SkillTaskGuide.action(check.currentLevel()), "compare-below");
                        case UNKNOWN -> text("目标：" + required + "\n还未自评", "compare-unknown");
                    };
                }
                grid.add(cell, i + 1, row);
            }
        }
    }

    private static String profileText(Profile p) {
        if (!p.present()) return "暂无学生档案，仅展示岗位条件。点击岗位名称查看详情。";
        return "我的档案：学历 " + (p.education() == null ? "未填" : p.education().label())
                + " · 毕业年份 " + (p.graduationYear() == null ? "未填" : p.graduationYear())
                + " · 意向城市 " + UI.orDash(p.preferredCity()) + "。点击岗位名称查看详情。";
    }

    private static String salary(Listing job) {
        if (job.salaryMin() == null && job.salaryMax() == null) return "面议";
        if (job.salaryMin() == null) return "≤ " + job.salaryMax();
        if (job.salaryMax() == null) return job.salaryMin() + " 起";
        return job.salaryMin() + "–" + job.salaryMax();
    }

    private static String education(Listing job) {
        String degree = job.education() == null ? "学历要求待核对"
                : job.education() == EducationRequirement.ANY ? "学历不限" : job.education().label() + "起";
        Integer from = job.firstYear(), to = job.lastYear();
        if (from == null && to == null) return degree + " · 届别不限";
        if (from == null) return degree + " · ≤ " + to + " 届";
        if (to == null) return degree + " · ≥ " + from + " 届";
        return degree + " · " + (from.equals(to) ? from : from + "–" + to) + " 届";
    }

    private static String letter(int i) {
        return String.valueOf((char) ('A' + i));
    }

    private static Label text(String value, String style) {
        Label label = new Label(value);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        label.setMinWidth(0);
        label.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        label.setMinHeight(USE_PREF_SIZE);
        return label;
    }
}
