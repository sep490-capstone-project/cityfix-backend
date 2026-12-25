package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.StepAcceptanceSubmission;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StepAcceptanceSubmissionRepository extends JpaRepository<StepAcceptanceSubmission, UUID> {

    @EntityGraph(attributePaths = {"ticketStep", "ticketStep.ticket", "ticketStep.step", "ticketStep.assignee", "submittedBy", "submittedBy.userProfile", "reviewedBy", "reviewedBy.userProfile"})
    Optional<StepAcceptanceSubmission> findBySubmissionIdAndIsDeletedFalse(UUID submissionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM StepAcceptanceSubmission s WHERE s.submissionId = :submissionId AND s.isDeleted = false")
    Optional<StepAcceptanceSubmission> findBySubmissionIdForUpdate(@Param("submissionId") UUID submissionId);

    @EntityGraph(attributePaths = {"submittedBy", "submittedBy.userProfile", "reviewedBy", "reviewedBy.userProfile"})
    List<StepAcceptanceSubmission> findByTicketStep_IdAndIsDeletedFalseOrderByCreatedAtDesc(UUID ticketStepId);

    boolean existsByTicketStep_IdAndStatusAndIsDeletedFalse(
            UUID ticketStepId,
            com.cityfix.backend.model.enums.StepAcceptanceStatus status
    );

    boolean existsByTicketStep_IdAndStatusInAndIsDeletedFalse(
            UUID ticketStepId,
            java.util.Collection<com.cityfix.backend.model.enums.StepAcceptanceStatus> statuses
    );

    List<StepAcceptanceSubmission> findByTicketStep_IdInAndStatusAndIsDeletedFalse(
            java.util.Collection<UUID> ticketStepIds,
            com.cityfix.backend.model.enums.StepAcceptanceStatus status
    );
}

