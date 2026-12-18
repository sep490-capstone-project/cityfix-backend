package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.Workflow;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkflowRepository extends JpaRepository<Workflow, UUID> {

    Optional<Workflow> findByWorkflowIdAndIsDeletedFalse(UUID workflowId);

    Optional<Workflow> findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(String subCategorySignature);

    List<Workflow> findByIsDeletedFalseOrderByUpdatedAtDesc();

    List<Workflow> findByIsActiveTrueAndIsDeletedFalseOrderByUpdatedAtDesc();

    boolean existsByNameIgnoreCaseAndIsDeletedFalse(String name);

    boolean existsByNameIgnoreCaseAndWorkflowIdNotAndIsDeletedFalse(String name, UUID workflowId);

    boolean existsBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(String subCategorySignature);

    boolean existsBySubCategorySignatureAndIsActiveTrueAndWorkflowIdNotAndIsDeletedFalse(
            String subCategorySignature,
            UUID workflowId
    );

    @Modifying
    @Query("""
        UPDATE Workflow w
        SET w.isActive = false, w.updatedAt = :updatedAt
        WHERE w.isDeleted = false
          AND w.isActive = true
          AND EXISTS (
              SELECT 1 FROM WorkflowSubCategory wsc
              WHERE wsc.workflow = w
                AND wsc.subCategory.subCategoryId = :subCategoryId
          )
        """)
    int deactivateActiveWorkflowsBySubCategoryId(
            @Param("subCategoryId") UUID subCategoryId,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    @Modifying
    @Query("""
        UPDATE Workflow w
        SET w.isActive = false, w.updatedAt = :updatedAt
        WHERE w.isDeleted = false
          AND w.isActive = true
          AND EXISTS (
              SELECT 1 FROM WorkflowSubCategory wsc
              WHERE wsc.workflow = w
                AND wsc.subCategory.category.categoryId = :categoryId
          )
        """)
    int deactivateActiveWorkflowsByCategoryId(
            @Param("categoryId") UUID categoryId,
            @Param("updatedAt") LocalDateTime updatedAt
    );
}
