package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.StaffDeadlineViolation;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StaffDeadlineViolationRepository extends JpaRepository<StaffDeadlineViolation, UUID> {

    Optional<StaffDeadlineViolation> findByTicketStepIdAndStaff_UserIdAndDeadline(
            UUID ticketStepId,
            UUID staffId,
            LocalDateTime deadline
    );

    @EntityGraph(attributePaths = {"staff", "staff.userProfile"})
    List<StaffDeadlineViolation> findByStaff_UserIdAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
            UUID staffId,
            LocalDateTime startOfMonth,
            LocalDateTime startOfNextMonth
    );

    @EntityGraph(attributePaths = {"staff", "staff.userProfile"})
    List<StaffDeadlineViolation> findByStaff_UserIdInAndDeadlineGreaterThanEqualAndDeadlineLessThanOrderByDeadlineDesc(
            Collection<UUID> staffIds,
            LocalDateTime startOfMonth,
            LocalDateTime startOfNextMonth
    );
}
