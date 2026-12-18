package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Step;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface StepRepository extends JpaRepository<Step, UUID> {
    @EntityGraph(attributePaths = {"subCategory", "requiredSpecialty"})
    List<Step> findBySubCategory_SubCategoryIdAndIsDeletedFalse(UUID subCategoryId);
    @EntityGraph(attributePaths = {"subCategory", "requiredSpecialty"})
    List<Step> findBySubCategory_SubCategoryIdInAndIsDeletedFalse(Collection<UUID> subCategoryIds);
    @EntityGraph(attributePaths = {"subCategory", "requiredSpecialty"})
    List<Step> findByIsDeletedFalse();
    @EntityGraph(attributePaths = {"subCategory", "requiredSpecialty"})
    java.util.Optional<Step> findByStepIdAndIsDeletedFalse(UUID stepId);
    @EntityGraph(attributePaths = {"subCategory", "requiredSpecialty"})
    List<Step> findByStepIdInAndIsDeletedFalse(Collection<UUID> stepIds);
    java.util.Optional<Step> findBySubCategory_SubCategoryIdAndStepNameAndIsDeletedFalse(UUID subCategoryId, String stepName);
    long countByIsDeletedFalse();
}
