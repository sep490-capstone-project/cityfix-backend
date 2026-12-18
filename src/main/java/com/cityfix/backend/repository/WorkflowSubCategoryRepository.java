package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.WorkflowSubCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface WorkflowSubCategoryRepository extends JpaRepository<WorkflowSubCategory, UUID> {

    @Query("""
        SELECT wsc FROM WorkflowSubCategory wsc
        JOIN FETCH wsc.subCategory sc
        JOIN FETCH sc.category c
        WHERE wsc.workflow.workflowId = :workflowId
        ORDER BY sc.name ASC
        """)
    List<WorkflowSubCategory> findWithSubCategoryByWorkflowId(@Param("workflowId") UUID workflowId);

    @Query("""
        SELECT wsc FROM WorkflowSubCategory wsc
        JOIN FETCH wsc.workflow w
        JOIN FETCH wsc.subCategory sc
        JOIN FETCH sc.category c
        WHERE w.workflowId IN :workflowIds
        ORDER BY sc.name ASC
        """)
    List<WorkflowSubCategory> findWithSubCategoryByWorkflowIdIn(@Param("workflowIds") Collection<UUID> workflowIds);

    @Modifying
    @Query("DELETE FROM WorkflowSubCategory wsc WHERE wsc.workflow.workflowId = :workflowId")
    void deleteByWorkflowWorkflowId(@Param("workflowId") UUID workflowId);
}
