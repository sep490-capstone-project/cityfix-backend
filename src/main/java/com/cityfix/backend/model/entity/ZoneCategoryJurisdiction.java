package com.cityfix.backend.model.entity;

import com.cityfix.backend.model.enums.ManagementLevel;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "zone_category_jurisdiction")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ZoneCategoryJurisdiction extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "zone_id", nullable = false)
    private JurisdictionZone zone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(name = "management_level", nullable = false, length = 20)
    private ManagementLevel managementLevel;

    @Column(name = "priority", nullable = false)
    private Integer priority;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;
}

