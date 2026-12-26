package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.TicketStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TicketStepRepository extends JpaRepository<TicketStep, UUID> {

    @Override
    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    java.util.Optional<TicketStep> findById(UUID id);

    @EntityGraph(attributePaths = {"ticket", "ticket.ticketLocation", "ticket.ticketAssessment", "step"})
    List<TicketStep> findAllByIdIn(Collection<UUID> ids);

    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicketTicketId(UUID ticketId);

    @EntityGraph(attributePaths = {"ticket", "step", "assignee", "assignee.userProfile", "assignee.userDepartments", "assignee.userDepartments.department", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicketTicketIdIn(java.util.Collection<UUID> ticketIds);

    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicket_TicketId(UUID ticketId);

    java.util.Optional<TicketStep> findByTicketTicketIdAndStepStepId(UUID ticketId, UUID stepId);

    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicket_TicketIdOrderByCreatedAtAscIdAsc(UUID ticketId);

    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicketTicketIdOrderByCreatedAtAscIdAsc(UUID ticketId);

    List<TicketStep> findByTicketTicketIdAndStatusInOrderByCreatedAtAscIdAsc(UUID ticketId, List<AssignmentStatus> statuses);

    @EntityGraph(attributePaths = {"dependsOn", "step", "assignee", "assignee.userProfile", "createdByManager", "createdByManager.userProfile"})
    List<TicketStep> findByTicketTicketIdOrderByCreatedAtAsc(UUID ticketId);

    List<TicketStep> findByTicketTicketIdAndStatusIn(UUID ticketId, List<AssignmentStatus> statuses);

    List<TicketStep> findByTicketTicketIdAndStatusInOrderByCreatedAtAsc(UUID ticketId, List<AssignmentStatus> statuses);

    Page<TicketStep> findByAssigneeUserIdAndStatusIn(UUID assigneeId, List<AssignmentStatus> statuses, Pageable pageable);

    @Query("""
        SELECT ts FROM TicketStep ts
        WHERE ts.status IN :statuses
          AND EXISTS (
              SELECT 1 FROM UserDepartment ud
              WHERE ud.user = ts.assignee
                AND ud.department.departmentId = :departmentId
                AND ud.department.isDeleted = false
          )
        """)
    Page<TicketStep> findByAssigneeDepartmentDepartmentIdAndStatusIn(@Param("departmentId") UUID departmentId, @Param("statuses") List<AssignmentStatus> statuses, Pageable pageable);

    @Query(value = """
        SELECT t FROM Ticket t
        LEFT JOIN FETCH t.user u
        LEFT JOIN FETCH u.userProfile
        LEFT JOIN FETCH t.ticketLocation
        LEFT JOIN FETCH t.ticketAssessment
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.status IN :statuses
              AND EXISTS (
                  SELECT 1 FROM UserDepartment ud
                  WHERE ud.user = ts.assignee
                    AND ud.department.departmentId = :departmentId
                    AND ud.department.isDeleted = false
              )
        )
        """,
        countQuery = """
        SELECT COUNT(t) FROM Ticket t
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.status IN :statuses
              AND EXISTS (
                  SELECT 1 FROM UserDepartment ud
                  WHERE ud.user = ts.assignee
                    AND ud.department.departmentId = :departmentId
                    AND ud.department.isDeleted = false
              )
        )
        """)
    Page<Ticket> findDistinctTicketsByDepartmentAndStatusIn(@Param("departmentId") UUID departmentId, @Param("statuses") List<AssignmentStatus> statuses, Pageable pageable);

    @Query(value = """
        SELECT t FROM Ticket t
        LEFT JOIN FETCH t.user u
        LEFT JOIN FETCH u.userProfile
        LEFT JOIN FETCH t.ticketLocation
        LEFT JOIN FETCH t.ticketAssessment
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.assignee.userId = :staffId
              AND ts.status IN :statuses
        )
        """,
        countQuery = """
        SELECT COUNT(t) FROM Ticket t
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.assignee.userId = :staffId
              AND ts.status IN :statuses
        )
        """)
    Page<Ticket> findDistinctTicketsByAssigneeUserIdAndStatusIn(@Param("staffId") UUID staffId, @Param("statuses") List<AssignmentStatus> statuses, Pageable pageable);

    @Query(value = """
        SELECT t FROM Ticket t
        LEFT JOIN FETCH t.user u
        LEFT JOIN FETCH u.userProfile
        LEFT JOIN FETCH t.ticketLocation
        LEFT JOIN FETCH t.ticketAssessment
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.assignee.userId = :staffId
              AND ts.isDeleted = false
        )
        """,
        countQuery = """
        SELECT COUNT(t) FROM Ticket t
        WHERE EXISTS (
            SELECT 1 FROM TicketStep ts
            WHERE ts.ticket = t
              AND ts.assignee.userId = :staffId
              AND ts.isDeleted = false
        )
        """)
    Page<Ticket> findDistinctTicketsByAssigneeUserId(@Param("staffId") UUID staffId, Pageable pageable);

    @Query("SELECT ts FROM TicketStep ts " +
           "LEFT JOIN FETCH ts.assignee a " +
           "LEFT JOIN FETCH a.userProfile up " +
           "LEFT JOIN FETCH a.userDepartments ud " +
           "LEFT JOIN FETCH ud.department d " +
           "WHERE ts.id = :stepId")
    java.util.Optional<TicketStep> findByIdWithAssigneeAndDepartment(@Param("stepId") UUID stepId);

    @EntityGraph(attributePaths = {"ticket", "step", "assignee", "assignee.userProfile", "assignee.userProfile.role", "dependsOn"})
    @Query("""
        SELECT ts FROM TicketStep ts
        WHERE ts.isDeleted = false
          AND ts.assignee IS NOT NULL
          AND ts.deadline IS NOT NULL
          AND ts.deadline < :now
          AND ts.status IN :activeStatuses
          AND ts.ticket.status NOT IN :excludedTicketStatuses
          AND NOT (ts.status = com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED AND ts.queuedAt IS NOT NULL)
        """)
    List<TicketStep> findOverdueActiveSteps(
            @Param("now") LocalDateTime now,
            @Param("activeStatuses") Collection<AssignmentStatus> activeStatuses,
            @Param("excludedTicketStatuses") Collection<TicketStatus> excludedTicketStatuses
    );

    boolean existsByAssignee_UserIdAndStatusInAndIsDeletedFalse(UUID assigneeId, Collection<AssignmentStatus> statuses);

    long countByAssignee_UserIdAndStatusInAndIsDeletedFalse(UUID assigneeId, Collection<AssignmentStatus> statuses);

    @Query("""
        SELECT COUNT(ts) FROM TicketStep ts
        WHERE ts.assignee.userId = :assigneeId
          AND ts.isDeleted = false
          AND ts.status IN :statuses
          AND ts.ticket.status NOT IN :excludedTicketStatuses
        """)
    long countActiveStepsByAssignee(
            @Param("assigneeId") UUID assigneeId,
            @Param("statuses") Collection<AssignmentStatus> statuses,
            @Param("excludedTicketStatuses") Collection<TicketStatus> excludedTicketStatuses
    );

    @Query("""
        SELECT COUNT(ts) FROM TicketStep ts
        WHERE ts.assignee.userId = :assigneeId
          AND ts.isDeleted = false
          AND ts.status IN :statuses
          AND COALESCE(ts.completedAt, ts.updatedAt) >= :monthStart
          AND COALESCE(ts.completedAt, ts.updatedAt) < :nextMonthStart
        """)
    long countCompletedStepsInRange(
            @Param("assigneeId") UUID assigneeId,
            @Param("statuses") Collection<AssignmentStatus> statuses,
            @Param("monthStart") LocalDateTime monthStart,
            @Param("nextMonthStart") LocalDateTime nextMonthStart
    );

    @Query("""
        SELECT CASE WHEN COUNT(ts) > 0 THEN true ELSE false END
        FROM TicketStep ts
        WHERE ts.assignee.userId = :assigneeId
          AND ts.isDeleted = false
          AND ts.status = com.cityfix.backend.model.enums.AssignmentStatus.IN_PROGRESS
          AND ts.ticket.status NOT IN :excludedTicketStatuses
        """)
    boolean existsInProgressStepByAssignee(
            @Param("assigneeId") UUID assigneeId,
            @Param("excludedTicketStatuses") Collection<TicketStatus> excludedTicketStatuses
    );

    @EntityGraph(attributePaths = {"ticket", "ticket.ticketLocation", "ticket.ticketAssessment", "step", "assignee"})
    @Query("""
        SELECT ts FROM TicketStep ts
        WHERE ts.assignee.userId IN :assigneeIds
          AND ts.isDeleted = false
          AND ts.status IN :activeStatuses
          AND ts.ticket.status NOT IN :excludedTicketStatuses
        """)
    List<TicketStep> findActiveStepsByAssigneeIds(
            @Param("assigneeIds") Collection<UUID> assigneeIds,
            @Param("activeStatuses") Collection<AssignmentStatus> activeStatuses,
            @Param("excludedTicketStatuses") Collection<TicketStatus> excludedTicketStatuses
    );

    @EntityGraph(attributePaths = {
            "ticket", "ticket.user", "ticket.user.userProfile",
            "ticket.ticketLocation", "ticket.ticketAssessment",
            "step", "assignee", "dependsOn"
    })
    @Query("""
        SELECT ts FROM TicketStep ts
        WHERE ts.assignee.userId = :assigneeId
          AND ts.isDeleted = false
          AND ts.status = com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED
          AND ts.ticket.status NOT IN :excludedTicketStatuses
        ORDER BY COALESCE(ts.queuedAt, ts.createdAt) ASC, ts.createdAt ASC, ts.id ASC
        """)
    List<TicketStep> findAssignedStepsForQueueByAssignee(
            @Param("assigneeId") UUID assigneeId,
            @Param("excludedTicketStatuses") Collection<TicketStatus> excludedTicketStatuses
    );

    @Query("""
        SELECT MAX(ts.queuedAt) FROM TicketStep ts
        WHERE ts.assignee.userId = :assigneeId
          AND ts.isDeleted = false
          AND ts.status = com.cityfix.backend.model.enums.AssignmentStatus.ASSIGNED
          AND ts.queuedAt IS NOT NULL
        """)
    LocalDateTime findMaxQueuedAtByAssignee(@Param("assigneeId") UUID assigneeId);
}
