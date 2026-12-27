package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.ZoneCategoryJurisdiction;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ZoneCategoryJurisdictionRepository extends JpaRepository<ZoneCategoryJurisdiction, UUID> {

    @EntityGraph(attributePaths = {"category"})
    List<ZoneCategoryJurisdiction> findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(Collection<UUID> zoneIds);

    List<ZoneCategoryJurisdiction> findByZone_ZoneIdAndIsDeletedFalse(UUID zoneId);

    Optional<ZoneCategoryJurisdiction> findByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalse(UUID zoneId, UUID categoryId);

    Optional<ZoneCategoryJurisdiction> findByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalseAndIsActiveTrue(UUID zoneId, UUID categoryId);

    boolean existsByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalse(UUID zoneId, UUID categoryId);

    @Query(value = """
            SELECT z.zone_id AS zoneId,
                   z.code AS zoneCode,
                   z.name AS zoneName,
                   z.zone_type AS zoneType
            FROM zone_category_jurisdiction zcj
            INNER JOIN jurisdiction_zone z ON z.zone_id = zcj.zone_id
            WHERE z.is_deleted = false
              AND z.is_active = true
              AND zcj.is_deleted = false
              AND zcj.is_active = true
              AND zcj.category_id = :categoryId
              AND (:excludeZoneId IS NULL OR z.zone_id <> :excludeZoneId)
              AND ST_Intersects(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326))
              AND (
                  ST_Equals(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326))
                  OR (
                      zcj.priority = :priority
                      AND (
                          (z.zone_type = 'AREA' AND :zoneType = 'AREA'
                              AND ST_Relate(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326), '2********'))
                          OR (z.zone_type = 'ROAD' AND :zoneType = 'ROAD'
                              AND ST_Relate(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326), '1********'))
                          OR (z.zone_type <> :zoneType
                              AND (
                                  ST_Relate(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326), '1********')
                                  OR ST_Relate(z.geom, ST_SetSRID(ST_GeomFromText(:wkt), 4326), '2********')
                              ))
                      )
                  )
              )
            LIMIT 1
            """, nativeQuery = true)
    Optional<OverlappingZoneProjection> findOverlappingActiveZone(
            @Param("categoryId") UUID categoryId,
            @Param("priority") Integer priority,
            @Param("zoneType") String zoneType,
            @Param("wkt") String wkt,
            @Param("excludeZoneId") UUID excludeZoneId
    );

    @Query(value = """
            SELECT z.zone_id AS zoneId,
                   z.code AS zoneCode,
                   z.name AS zoneName,
                   z.zone_type AS zoneType,
                   z.buffer_meters AS bufferMeters,
                   c.category_id AS categoryId,
                   c.name AS categoryName,
                   zcj.management_level AS managementLevel,
                   zcj.priority AS priority,
                   ST_Distance(
                       z.geom::geography,
                       ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography
                   ) AS distanceMeters
            FROM zone_category_jurisdiction zcj
            INNER JOIN jurisdiction_zone z ON z.zone_id = zcj.zone_id
            INNER JOIN category c ON c.category_id = zcj.category_id
            WHERE z.is_deleted = false
              AND z.is_active = true
              AND zcj.is_deleted = false
              AND zcj.is_active = true
              AND c.is_deleted = false
              AND c.is_active = true
              AND zcj.category_id = :categoryId
              AND (
                  (z.zone_type = 'AREA'
                      AND ST_Covers(z.geom, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)))
                  OR (z.zone_type = 'ROAD'
                      AND ST_DWithin(
                          z.geom::geography,
                          ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography,
                          z.buffer_meters
                      ))
              )
            ORDER BY zcj.priority DESC,
                     ST_Distance(
                         z.geom::geography,
                         ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography
                     ) ASC,
                     z.zone_id ASC
            LIMIT 1
            """, nativeQuery = true)
    Optional<JurisdictionResolutionProjection> resolveJurisdictionByPoint(
            @Param("latitude") double latitude,
            @Param("longitude") double longitude,
            @Param("categoryId") UUID categoryId
    );

    @Query(value = """
            SELECT z.zone_id AS zoneId,
                   z.code AS zoneCode,
                   z.name AS zoneName,
                   z.zone_type AS zoneType,
                   z.buffer_meters AS bufferMeters,
                   c.category_id AS categoryId,
                   c.name AS categoryName,
                   zcj.management_level AS managementLevel,
                   zcj.priority AS priority,
                   ST_Distance(
                       z.geom::geography,
                       ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography
                   ) AS distanceMeters
            FROM zone_category_jurisdiction zcj
            INNER JOIN jurisdiction_zone z ON z.zone_id = zcj.zone_id
            INNER JOIN category c ON c.category_id = zcj.category_id
            WHERE z.is_deleted = false
              AND z.is_active = true
              AND zcj.is_deleted = false
              AND zcj.is_active = true
              AND c.is_deleted = false
              AND c.is_active = true
              AND (
                  (z.zone_type = 'AREA'
                      AND ST_Covers(z.geom, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)))
                  OR (z.zone_type = 'ROAD'
                      AND ST_DWithin(
                          z.geom::geography,
                          ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography,
                          z.buffer_meters
                      ))
              )
            ORDER BY zcj.priority DESC,
                     ST_Distance(
                         z.geom::geography,
                         ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography
                     ) ASC,
                     z.zone_id ASC
            """, nativeQuery = true)
    List<JurisdictionResolutionProjection> resolveAllJurisdictionsByPoint(
            @Param("latitude") double latitude,
            @Param("longitude") double longitude
    );

    interface OverlappingZoneProjection {
        UUID getZoneId();
        String getZoneCode();
        String getZoneName();
        String getZoneType();
    }

    interface JurisdictionResolutionProjection {
        UUID getZoneId();
        String getZoneCode();
        String getZoneName();
        String getZoneType();
        Integer getBufferMeters();
        UUID getCategoryId();
        String getCategoryName();
        String getManagementLevel();
        Integer getPriority();
        Double getDistanceMeters();
    }
}

