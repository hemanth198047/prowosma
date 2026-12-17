package com.prowosma.backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskSingleAssigneeTest {
    @Test void noneOrOneIsFine() {
        assertThatCode(() -> TaskService.requireSingleAssignee(null, null)).doesNotThrowAnyException();
        assertThatCode(() -> TaskService.requireSingleAssignee(List.of(), null)).doesNotThrowAnyException();
        assertThatCode(() -> TaskService.requireSingleAssignee(List.of("m1"), null)).doesNotThrowAnyException();
        assertThatCode(() -> TaskService.requireSingleAssignee(List.of("m1", "m1", ""), null)).doesNotThrowAnyException();
    }

    @Test void twoPeopleAreRefusedWithAClearMessage() {
        assertThatThrownBy(() -> TaskService.requireSingleAssignee(List.of("m1", "m2"), List.of("m1")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("one person");
        assertThatThrownBy(() -> TaskService.requireSingleAssignee(List.of("m1", "m2"), null)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void anOlderTaskWithSeveralPeopleCanBeSavedUnchanged() {
        assertThat(List.of("m1", "m2")).hasSize(2);
        assertThatCode(() -> TaskService.requireSingleAssignee(List.of("m2", "m1"), List.of("m1", "m2"))).doesNotThrowAnyException();
    }
}
