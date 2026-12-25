package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.AcceptanceConfirmation;
import com.cityfix.backend.model.enums.AcceptanceConfirmationStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AcceptanceConfirmationRepository extends JpaRepository<AcceptanceConfirmation, UUID> {

    @EntityGraph(attributePaths = {"staff", "staff.userProfile"})
    List<AcceptanceConfirmation> findByReport_ReportIdInOrderByCreatedAtAsc(Collection<UUID> reportIds);

    @EntityGraph(attributePaths = {"staff", "staff.userProfile"})
    List<AcceptanceConfirmation> findByReport_ReportIdOrderByCreatedAtAsc(UUID reportId);

    @EntityGraph(attributePaths = {"staff", "staff.userProfile", "report", "report.ticket", "report.createdBy"})
    Optional<AcceptanceConfirmation> findByReport_ReportIdAndStaff_UserId(UUID reportId, UUID staffId);

    long countByReport_ReportIdAndStatusNot(UUID reportId, AcceptanceConfirmationStatus status);
}

