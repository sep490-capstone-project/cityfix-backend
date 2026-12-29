package com.cityfix.backend.model.entity;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "step")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Step extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "step_id")
    private UUID stepId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sub_category_id", nullable = false)
    private SubCategory subCategory;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "required_specialty_id")
    private Specialty requiredSpecialty;

    @Column(name = "step_name", nullable = false)
    private String stepName;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "duration")
    private Integer duration;

    @Builder.Default
    @Column(name = "is_pdf", nullable = false)
    private Boolean isPDF = false;

    @Builder.Default
    @Column(name = "is_image", nullable = false)
    private Boolean isImage = false;

    @PrePersist
    @PreUpdate
    protected void ensureRequirementFlagsNotNull() {
        if (isPDF == null) {
            isPDF = false;
        }
        if (isImage == null) {
            isImage = false;
        }
    }
}
