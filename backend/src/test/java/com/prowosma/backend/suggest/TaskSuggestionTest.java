package com.prowosma.backend.suggest;

import com.prowosma.backend.suggest.TaskSuggestion.Option;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TaskSuggestionTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
    private static final List<Option> PROJECTS = List.of(new Option("p1", "Billing"), new Option("p2", "Website"));
    private static final List<Option> MEMBERS = List.of(new Option("m1", "Kevin Wilson"), new Option("m2", "Asha Rao"));

    private Map<String, Object> run(Map<String, Object> raw, String input) { return TaskSuggestion.validate(raw, input, PROJECTS, MEMBERS, TODAY); }

    @Test void keepsValuesThatCanBeChecked() {
        Map<String, Object> r = run(Map.of("title", "Send proposal", "projectId", "p1", "assigneeIds", List.of("m1"), "priority", "high",
                "dueDate", "2026-12-04", "tags", List.of("Sales", "sales", "Client!")), "Send proposal to Kevin by Friday");
        assertThat(r).containsEntry("projectId", "p1").containsEntry("assigneeIds", List.of("m1")).containsEntry("priority", "HIGH")
                .containsEntry("dueDate", "2026-12-04").containsEntry("tags", List.of("sales", "client"));
    }

    @Test void dropsAProjectThatDoesNotExist() { assertThat(run(Map.of("projectId", "zzz"), "x")).doesNotContainKey("projectId"); }

    @Test void neverAssignsSomeoneTheUserDidNotName() {
        assertThat(run(Map.of("assigneeIds", List.of("m2")), "Send proposal to Kevin")).doesNotContainKey("assigneeIds");
        assertThat(run(Map.of("assigneeIds", List.of("m2", "nobody")), "Ask asha to review")).containsEntry("assigneeIds", List.of("m2"));
    }

    @Test void onlyOneAssigneeIsEverSuggested() {
        assertThat(run(Map.of("assigneeIds", List.of("m1", "m2")), "Kevin and Asha should do it")).containsEntry("assigneeIds", List.of("m1"));
    }

    @Test void firstNameMatchNeedsAWholeWordOfThreeLetters() {
        assertThat(TaskSuggestion.named(TaskSuggestion.norm("kevinson is away"), "Kevin Wilson")).isFalse();
        assertThat(TaskSuggestion.named(TaskSuggestion.norm("Ping Kevin."), "Kevin Wilson")).isTrue();
        assertThat(TaskSuggestion.named(TaskSuggestion.norm("Ask Al"), "Al Ray")).isFalse();
    }

    @Test void datesMustBeRealAndNotInThePast() {
        assertThat(run(Map.of("dueDate", "2026-11-20"), "x")).doesNotContainKey("dueDate");
        assertThat(run(Map.of("dueDate", "soon"), "x")).doesNotContainKey("dueDate");
        assertThat(run(Map.of("dueDate", "null"), "x")).doesNotContainKey("dueDate");
        assertThat(run(Map.of("dueDate", "2026-11-29"), "x")).containsEntry("dueDate", "2026-11-29");
    }

    @Test void unknownPriorityAndTypeAreDropped_andPlainTaskTypeIsNotSuggested() {
        Map<String, Object> r = run(Map.of("priority", "URGENT!!", "type", "TASK"), "x");
        assertThat(r).doesNotContainKeys("priority", "type");
        assertThat(run(Map.of("type", "bug", "severity", "critical"), "x")).containsEntry("type", "BUG").containsEntry("severity", "CRITICAL");
        assertThat(run(Map.of("type", "STORY", "severity", "CRITICAL"), "x")).doesNotContainKey("severity");
    }

    @Test void limitsTagsAndLongText() {
        Map<String, Object> r = run(Map.of("tags", List.of("a", "b", "c", "d", "e", "f", "x".repeat(40)), "description", "d".repeat(2000)), "x");
        assertThat((List<?>) r.get("tags")).hasSize(5);
        assertThat(((String) r.get("description")).length()).isLessThanOrEqualTo(800);
    }

    @Test void nullAnswerGivesNothing() { assertThat(TaskSuggestion.validate(null, "x", PROJECTS, MEMBERS, TODAY)).isEmpty(); }
}
