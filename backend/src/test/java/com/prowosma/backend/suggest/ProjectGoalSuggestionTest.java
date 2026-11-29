package com.prowosma.backend.suggest;

import com.prowosma.backend.suggest.TaskSuggestion.Option;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectGoalSuggestionTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
    private static final List<Option> CATS = List.of(new Option("c1", "Marketing"));
    private static final List<Option> PARENTS = List.of(new Option("p1", "Website"));
    private static final List<Option> GOALS = List.of(new Option("g1", "Grow revenue"));
    private static final List<Option> PEOPLE = List.of(new Option("kevin@x.com", "Kevin Wilson"), new Option("asha@x.com", "Asha Rao"));

    private Map<String, Object> project(Map<String, Object> raw, String said) { return ProjectSuggestion.validate(raw, said, CATS, PARENTS, GOALS, PEOPLE, TODAY); }

    @Test void projectKeepsExistingReferencesOnly() {
        Map<String, Object> r = project(Map.of("categoryId", "c1", "parentProjectId", "zzz", "linkedGoalId", "g1", "projectType", "scrum", "dueDate", "2026-12-31"), "x");
        assertThat(r).containsEntry("categoryId", "c1").containsEntry("linkedGoalId", "g1").containsEntry("projectType", "SCRUM").containsEntry("dueDate", "2026-12-31")
                .doesNotContainKey("parentProjectId");
    }

    @Test void projectTeamNeedsTheNameInTheText() {
        assertThat(project(Map.of("team", List.of("kevin@x.com", "asha@x.com")), "Redesign launch with Kevin")).containsEntry("team", List.of("kevin@x.com"));
        assertThat(project(Map.of("team", List.of("stranger@x.com")), "with stranger")).doesNotContainKey("team");
    }

    @Test void projectDropsPastDatesAndDefaultType() {
        assertThat(project(Map.of("dueDate", "2026-01-01", "projectType", "DEFAULT"), "x")).doesNotContainKeys("dueDate", "projectType");
    }

    @Test void goalChecksLevelQuarterOwnerParentAndDate() {
        Map<String, Object> r = GoalSuggestion.validate(Map.of("level", "team", "quarter", "q1 2026", "owner", "Asha Rao", "parentGoalId", "g1", "targetDate", "2027-03-31"),
                "Asha owns this for Q1", GOALS, PEOPLE, TODAY);
        assertThat(r).containsEntry("level", "TEAM").containsEntry("quarter", "Q1 2026").containsEntry("owner", "Asha Rao").containsEntry("parentGoalId", "g1").containsEntry("targetDate", "2027-03-31");
    }

    @Test void goalDropsWhatCannotBeChecked() {
        Map<String, Object> r = GoalSuggestion.validate(Map.of("level", "GALAXY", "quarter", "Q9 2030", "owner", "Kevin Wilson", "parentGoalId", "nope", "targetDate", "yesterday"),
                "grow revenue", GOALS, PEOPLE, TODAY);
        assertThat(r).isEmpty();
    }
}
