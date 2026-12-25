package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.TicketStepSubStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TicketStepSubStepRepository extends JpaRepository<TicketStepSubStep, UUID> {

    @Query("""
        SELECT tsss FROM TicketStepSubStep tsss
        LEFT JOIN FETCH tsss.sourceSubStep
        LEFT JOIN FETCH tsss.completedBy cb
        LEFT JOIN FETCH cb.userProfile
        WHERE tsss.ticketStep.id = :ticketStepId
        ORDER BY tsss.orderIndex ASC, tsss.createdAt ASC, tsss.id ASC
        """)
    List<TicketStepSubStep> findByTicketStepIdOrderByOrderIndexAscCreatedAtAsc(@Param("ticketStepId") UUID ticketStepId);

    @Query("""
        SELECT tsss FROM TicketStepSubStep tsss
        JOIN FETCH tsss.ticketStep ts
        LEFT JOIN FETCH tsss.sourceSubStep
        LEFT JOIN FETCH tsss.completedBy cb
        LEFT JOIN FETCH cb.userProfile
        WHERE ts.id IN :ticketStepIds
        ORDER BY tsss.orderIndex ASC, tsss.createdAt ASC, tsss.id ASC
        """)
    List<TicketStepSubStep> findByTicketStepIdInOrderByOrderIndexAscCreatedAtAsc(
            @Param("ticketStepIds") Collection<UUID> ticketStepIds
    );

    @Query("""
        SELECT DISTINCT tsss FROM TicketStepSubStep tsss
        JOIN FETCH tsss.ticketStep ts
        LEFT JOIN FETCH ts.ticket t
        LEFT JOIN FETCH ts.assignee a
        LEFT JOIN FETCH a.userProfile
        LEFT JOIN FETCH ts.dependsOn
        LEFT JOIN FETCH tsss.sourceSubStep
        LEFT JOIN FETCH tsss.completedBy cb
        LEFT JOIN FETCH cb.userProfile
        WHERE tsss.id = :id
        """)
    Optional<TicketStepSubStep> findByIdWithTicketStepAndAssignee(@Param("id") UUID id);

    boolean existsByTicketStep_IdAndIsCompletedFalse(UUID ticketStepId);

    boolean existsByTicketStep_IdInAndIsCompletedFalse(Collection<UUID> ticketStepIds);

    @Query("""
        SELECT DISTINCT tsss.ticketStep.id FROM TicketStepSubStep tsss
        WHERE tsss.ticketStep.id IN :ticketStepIds
        """)
    List<UUID> findTicketStepIdsWithExistingSubSteps(@Param("ticketStepIds") Collection<UUID> ticketStepIds);

    List<TicketStepSubStep> findByTicketStep_IdInAndIsCompletedTrue(Collection<UUID> ticketStepIds);

    void deleteByTicketStep_Id(UUID ticketStepId);
}
