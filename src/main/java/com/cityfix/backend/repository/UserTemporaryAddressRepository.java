package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.UserTemporaryAddress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserTemporaryAddressRepository extends JpaRepository<UserTemporaryAddress, UUID> {

    @Query("SELECT uta FROM UserTemporaryAddress uta WHERE uta.userId = :userId AND uta.updatedAt >= :cutoffTime")
    Optional<UserTemporaryAddress> findActiveByUserId(
            @Param("userId") UUID userId,
            @Param("cutoffTime") LocalDateTime cutoffTime
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO user_temporary_address (user_id, latitude, longitude, location, province, ward, updated_at)
            VALUES (
                :userId,
                :latitude,
                :longitude,
                ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography,
                :province,
                :ward,
                :updatedAt
            )
            ON CONFLICT (user_id) DO UPDATE SET
                latitude = EXCLUDED.latitude,
                longitude = EXCLUDED.longitude,
                location = EXCLUDED.location,
                province = EXCLUDED.province,
                ward = EXCLUDED.ward,
                updated_at = EXCLUDED.updated_at
            """, nativeQuery = true)
    void upsertTemporaryLocation(
            @Param("userId") UUID userId,
            @Param("latitude") Double latitude,
            @Param("longitude") Double longitude,
            @Param("province") String province,
            @Param("ward") String ward,
            @Param("updatedAt") LocalDateTime updatedAt
    );
}

