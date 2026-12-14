package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.TrainingTarget;
import com.dgut.skillmatch.service.JobComparisonService.UnavailableJobsException;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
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
import java.util.stream.IntStream;

import static com.dgut.skillmatch.ui.JobComparisonTray.action;

/** 同一份本人画像横向看 2–3 个岗位；只读，不改变推荐、意向或学习路径。 */
final class JobComparisonPage extends Page {
    private final JobComparisonSelection selection;
    private final VBox result = new VBox(13);

    JobComparisonPage(AppContext ctx, SessionManager sessions) {
        super(ctx, sessions);
        selection = sessions.comparison();
    }

    @Override
    protected void build() {
        getStylesheets().add(getClass().getResource("/css/comparison.css").toExternalForm());
        Button back = action("return", "返回岗位库", "btn-ghost");
        back.setOnAction(e -> nav.jobs());
        Button skills = action("skills", "查看技能画像", "btn-ghost");
        skills.setOnAction(e -> nav.skills());
        Label note = text("仅本次登录保留选择，不会自动投递或修改档案。", "compare-note");
        HBox.setHgrow(note, Priority.ALWAYS);
        HBox toolbar = new HBox(10, back, note, skills);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(toolbar, result);
    }

    @Override
    public void refresh() {
        if (selection == null || sessions.comparison() != selection) return;
        Session owner = sessions.session();
        List<Long> ids = selection.ids();
        result.getChildren().setAll(text("正在核对发布状态和你的技能自评…", "compare-note"));
        UI.db(() -> ctx.jobComparisonService().compare(owner, ids), comparison -> {
            if (!nav.isCurrent(this) || sessions.comparison() != selection) return;
            result.getChildren().setAll(targets(comparison), matrix(comparison));
        }, error -> {
            if (!nav.isCurrent(this) || sessions.comparison() != selection) return;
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

    private Card targets(Comparison comparison) {
        Card card = new Card("共性补缺");
        card.setId("compare-targets");
        if (comparison.targets().isEmpty()) {
            boolean unknown = comparison.jobs().stream().anyMatch(j -> j.unknownCount() > 0);
            card.getChildren().add(text(unknown
                    ? "已自评的技能中，暂无两个岗位同时需要提升的必需技能。请先补充未评项目。"
                    : "没有两个岗位同时需要提升的必需技能。可继续查看各岗位的单独要求。", "compare-note"));
        } else {
            for (TrainingTarget goal : comparison.targets()) {
                String jobs = IntStream.range(0, comparison.jobs().size())
                        .filter(i -> goal.jobIds().contains(comparison.jobs().get(i).jobId()))
                        .mapToObj(JobComparisonPage::letter).collect(Collectors.joining("、"));
                Label skill = text(goal.skillName() + "   " + SkillTaskGuide.action(goal.currentLevel())
                        + " → " + SkillTaskGuide.action(goal.targetLevel()),
                        "compare-goal-skill");
                HBox.setHgrow(skill, Priority.ALWAYS);
                Label coverage = text("目标对应 " + goal.jobIds().size() + " 个岗位：" + jobs, "compare-goal-note");
                HBox line = new HBox(10, skill, coverage);
                line.getStyleClass().add("compare-goal");
                line.setAlignment(Pos.CENTER_LEFT);
                var task = SkillTaskGuide.of(goal.skillName(), goal.targetLevel());
                card.getChildren().addAll(line, text("建议练习：" + task.work() + "  " + task.proof(), "compare-note"));
            }
            card.getChildren().add(text("按每提升一档可新增达标的岗位数排序，不计未评和优先项。练习为站内示例，单项达标不代表符合全部条件。", "compare-note"));
        }
        return card;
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
        String degree = job.education() == EducationRequirement.ANY ? "学历不限" : job.education().label() + "起";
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
