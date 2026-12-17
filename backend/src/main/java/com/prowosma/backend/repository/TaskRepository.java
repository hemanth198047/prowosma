package com.prowosma.backend.repository;

import com.prowosma.backend.model.Task;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import java.util.List;

public interface TaskRepository extends MongoRepository<Task, String> {
    List<Task> findByProjectId(String projectId);
    long countByProjectId(String projectId);
    List<Task> findByStatus(String status);
    List<Task> findByPriority(String priority);
    List<Task> findByTitleContainingIgnoreCase(String title);

    /** The task tracking an external item (an imported issue, an alert), within one workspace. */
    @Query("{ 'organizationId': ?0, 'customFieldValues.externalRef': ?1 }")
    List<Task> findByOrganizationIdAndExternalRef(String organizationId, String externalRef);
    List<Task> findByOrganizationId(String organizationId);
    /** Tasks past their due date that are not in one of the given finished statuses (a task with no due date never matches). */
    Page<Task> findByOrganizationIdAndStatusNotInAndDueDateBefore(String organizationId, java.util.Collection<String> statuses, java.time.LocalDateTime before, Pageable pageable);
    /** Tasks that name any of these tasks as something they are blocked by. */
    List<Task> findByOrganizationIdAndBlockedByTaskIdsIn(String organizationId, java.util.Collection<String> blockerIds);
    long countByProjectIdAndStatusIn(String projectId, java.util.Collection<String> statuses);
    Page<Task> findByOrganizationId(String organizationId, Pageable pageable);
    Page<Task> findByProjectId(String projectId, Pageable pageable);
    Page<Task> findByOrganizationIdAndStatus(String organizationId, String status, Pageable pageable);
    long countByOrganizationId(String organizationId);
    java.util.List<com.prowosma.backend.model.Task> findByParentTaskId(String parentTaskId);
}
