package com.cityfix.backend.model.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "staff_deadline_violation",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_staff_deadline_violation_step_staff_deadline",
                columnNames = {"ticket_step_id", "staff_id", "deadline"}
        )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StaffDeadlineViolation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "staff_id", nullable = false)
    private User staff;

    @Column(name = "ticket_step_id", nullable = false)
    private UUID ticketStepId;

    @Column(name = "ticket_id", nullable = false)
    private UUID ticketId;

    @Column(name = "step_name", length = 255)
    private String stepName;

    @Column(name = "deadline", nullable = false)
    private LocalDateTime deadline;

    @Column(name = "missed_at", nullable = false)
    private LocalDateTime missedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (missedAt == null) {
            missedAt = now;
        }
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
