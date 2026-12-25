package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.AcceptanceReport;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AcceptanceReportRepository extends JpaRepository<AcceptanceReport, UUID> {

    @EntityGraph(attributePaths = {"ticket", "createdBy", "createdBy.userProfile"})
    Optional<AcceptanceReport> findByReportIdAndIsDeletedFalse(UUID reportId);

    @EntityGraph(attributePaths = {"createdBy", "createdBy.userProfile"})
    List<AcceptanceReport> findByTicket_TicketIdAndIsDeletedFalseOrderByVersionDesc(UUID ticketId);

    List<AcceptanceReport> findByTicket_TicketIdAndIsDeletedFalseAndIsLockedFalse(UUID ticketId);

    @Query(value = "SELECT COALESCE(MAX(version), 0) FROM acceptance_reports WHERE ticket_id = :ticketId", nativeQuery = true)
    int findMaxVersionIncludingDeleted(@Param("ticketId") UUID ticketId);
}

