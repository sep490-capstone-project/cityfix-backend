package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.JurisdictionZone;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface JurisdictionZoneRepository extends JpaRepository<JurisdictionZone, UUID> {

    @Query(value = "SELECT pg_advisory_xact_lock(:lockKey)", nativeQuery = true)
    void acquireImportAdvisoryLock(@Param("lockKey") long lockKey);

    Optional<JurisdictionZone> findByZoneIdAndIsDeletedFalse(UUID zoneId);

    @Query("""
            SELECT z FROM JurisdictionZone z
            WHERE z.isDeleted = false
              AND LOWER(TRIM(z.code)) = LOWER(TRIM(:code))
            """)
    Optional<JurisdictionZone> findActiveByCodeIgnoreCase(@Param("code") String code);

    @Query("""
            SELECT z FROM JurisdictionZone z
            WHERE z.isDeleted = false
              AND LOWER(TRIM(z.code)) IN :normalizedCodes
            """)
    List<JurisdictionZone> findActiveByNormalizedCodes(@Param("normalizedCodes") Collection<String> normalizedCodes);

    Page<JurisdictionZone> findAllByIsDeletedFalseOrderByCreatedAtDesc(Pageable pageable);

    @Query(value = """
            SELECT z.*
            FROM jurisdiction_zone z
            INNER JOIN administrative_boundary ab ON ab.id = :boundaryId
            WHERE z.is_deleted = false
              AND ab.geom IS NOT NULL
              AND ST_DWithin(z.geom::geography, ab.geom::geography, 30.0)
            ORDER BY z.created_at DESC
            """,
            countQuery = """
            SELECT COUNT(z.zone_id)
            FROM jurisdiction_zone z
            INNER JOIN administrative_boundary ab ON ab.id = :boundaryId
            WHERE z.is_deleted = false
              AND ab.geom IS NOT NULL
              AND ST_DWithin(z.geom::geography, ab.geom::geography, 30.0)
            """,
            nativeQuery = true)
    Page<JurisdictionZone> findActiveZonesByBoundaryId(
            @Param("boundaryId") Long boundaryId,
            Pageable pageable
    );

    @Query(value = """
            SELECT z.*
            FROM jurisdiction_zone z
            WHERE z.is_deleted = false
              AND EXISTS (
                  SELECT 1
                  FROM administrative_boundary ab
                  WHERE ab.geom IS NOT NULL
                    AND (
                        :rawProvince IS NULL OR :rawProvince = ''
                        OR (
                            ab.province IS NOT NULL
                            AND (
                                LOWER(TRIM(ab.province)) = LOWER(:rawProvince)
                                OR LOWER(ab.province) LIKE LOWER(CONCAT('%', :normProvince, '%'))
                            )
                        )
                    )
                    AND (
                        :rawWard IS NULL OR :rawWard = ''
                        OR (
                            ab.ward IS NOT NULL
                            AND (
                                LOWER(TRIM(ab.ward)) = LOWER(:rawWard)
                                OR LOWER(TRIM(ab.ward)) = LOWER(:normWard)
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Phường ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Xã ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Thị trấn ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Đặc khu ', :normWard))
                            )
                        )
                    )
                    AND ST_DWithin(z.geom::geography, ab.geom::geography, 30.0)
              )
            ORDER BY z.created_at DESC
            """,
            countQuery = """
            SELECT COUNT(z.zone_id)
            FROM jurisdiction_zone z
            WHERE z.is_deleted = false
              AND EXISTS (
                  SELECT 1
                  FROM administrative_boundary ab
                  WHERE ab.geom IS NOT NULL
                    AND (
                        :rawProvince IS NULL OR :rawProvince = ''
                        OR (
                            ab.province IS NOT NULL
                            AND (
                                LOWER(TRIM(ab.province)) = LOWER(:rawProvince)
                                OR LOWER(ab.province) LIKE LOWER(CONCAT('%', :normProvince, '%'))
                            )
                        )
                    )
                    AND (
                        :rawWard IS NULL OR :rawWard = ''
                        OR (
                            ab.ward IS NOT NULL
                            AND (
                                LOWER(TRIM(ab.ward)) = LOWER(:rawWard)
                                OR LOWER(TRIM(ab.ward)) = LOWER(:normWard)
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Phường ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Xã ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Thị trấn ', :normWard))
                                OR LOWER(TRIM(ab.ward)) = LOWER(CONCAT('Đặc khu ', :normWard))
                            )
                        )
                    )
                    AND ST_DWithin(z.geom::geography, ab.geom::geography, 30.0)
              )
            """,
            nativeQuery = true)
    Page<JurisdictionZone> findActiveZonesByProvinceAndWard(
            @Param("rawProvince") String rawProvince,
            @Param("normProvince") String normProvince,
            @Param("rawWard") String rawWard,
            @Param("normWard") String normWard,
            Pageable pageable
    );
}

