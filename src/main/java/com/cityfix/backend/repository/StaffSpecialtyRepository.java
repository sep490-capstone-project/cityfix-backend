package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.StaffSpecialty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface StaffSpecialtyRepository extends JpaRepository<StaffSpecialty, UUID> {

    @Query("""
        SELECT ss.specialty FROM StaffSpecialty ss
        WHERE ss.staff.userId = :staffId
          AND ss.specialty.isDeleted = false
          AND ss.specialty.isActive = true
        ORDER BY ss.specialty.name ASC
        """)
    List<Specialty> findActiveSpecialtiesByStaffId(@Param("staffId") UUID staffId);

    @Query("""
        SELECT ss FROM StaffSpecialty ss
        JOIN FETCH ss.specialty sp
        WHERE ss.staff.userId IN :staffIds
          AND sp.isDeleted = false
          AND sp.isActive = true
        ORDER BY sp.name ASC
        """)
    List<StaffSpecialty> findActiveMappingsWithSpecialtyByStaffIdIn(@Param("staffIds") Collection<UUID> staffIds);

    @Modifying
    @Query("DELETE FROM StaffSpecialty ss WHERE ss.staff.userId = :staffId")
    void deleteByStaffUserId(@Param("staffId") UUID staffId);
}
