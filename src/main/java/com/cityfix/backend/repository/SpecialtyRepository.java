package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Specialty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpecialtyRepository extends JpaRepository<Specialty, UUID> {

    Optional<Specialty> findBySpecialtyIdAndIsDeletedFalse(UUID specialtyId);

    List<Specialty> findByIsDeletedFalseOrderByNameAsc();

    List<Specialty> findByIsActiveTrueAndIsDeletedFalseOrderByNameAsc();

    List<Specialty> findBySpecialtyIdInAndIsDeletedFalse(Collection<UUID> specialtyIds);

    boolean existsByNameIgnoreCaseAndIsDeletedFalse(String name);

    boolean existsByNameIgnoreCaseAndSpecialtyIdNotAndIsDeletedFalse(String name, UUID specialtyId);
}
