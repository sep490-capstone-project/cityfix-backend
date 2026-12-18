package com.cityfix.backend.model.entity;

import com.cityfix.backend.model.enums.ManagementLevel;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(
        name = "workflow_step",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_workflow_step_pair",
                columnNames = {"workflow_id", "step_id"}
        )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WorkflowStep {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "workflow_id", nullable = false)
    private Workflow workflow;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "step_id", nullable = false)
    private Step step;

    @Column(name = "order_index", nullable = false)
    private Integer orderIndex;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "management_level", nullable = false, length = 20)
    private ManagementLevel managementLevel = ManagementLevel.WARD;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "workflow_step_dependency",
            joinColumns = @JoinColumn(name = "workflow_step_id", referencedColumnName = "id"),
            inverseJoinColumns = @JoinColumn(name = "depends_on_workflow_step_id", referencedColumnName = "id")
    )
    @Builder.Default
    private Set<WorkflowStep> dependsOn = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
