package com.cityfix.backend.model.entity;

import com.cityfix.backend.model.enums.ZoneType;
import jakarta.persistence.*;
import lombok.*;
import org.locationtech.jts.geom.Geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "jurisdiction_zone")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JurisdictionZone extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "zone_id")
    private UUID zoneId;

    @Column(name = "code", nullable = false, length = 100)
    private String code;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "zone_type", nullable = false, length = 20)
    private ZoneType zoneType;

    @Column(name = "geom", columnDefinition = "geometry(Geometry,4326)", nullable = false)
    private Geometry geom;

    @Builder.Default
    @Column(name = "buffer_meters", nullable = false)
    private Integer bufferMeters = 0;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Builder.Default
    @OneToMany(mappedBy = "zone", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<ZoneCategoryJurisdiction> categoryJurisdictions = new ArrayList<>();
}

