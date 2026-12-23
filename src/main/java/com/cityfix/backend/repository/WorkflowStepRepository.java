package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.WorkflowStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface WorkflowStepRepository extends JpaRepository<WorkflowStep, UUID> {

    @Query("""
        SELECT DISTINCT ws FROM WorkflowStep ws
        JOIN FETCH ws.step s
        JOIN FETCH s.subCategory sc
        JOIN FETCH sc.category c
        LEFT JOIN FETCH s.requiredSpecialty sp
        LEFT JOIN FETCH ws.dependsOn dep
        LEFT JOIN FETCH dep.step depStep
        WHERE ws.workflow.workflowId = :workflowId
        ORDER BY ws.orderIndex ASC, ws.createdAt ASC
        """)
    List<WorkflowStep> findWithStepDetailsByWorkflowId(@Param("workflowId") UUID workflowId);

    @Query("""
        SELECT DISTINCT ws FROM WorkflowStep ws
        JOIN FETCH ws.workflow w
        JOIN FETCH ws.step s
        JOIN FETCH s.subCategory sc
        JOIN FETCH sc.category c
        LEFT JOIN FETCH s.requiredSpecialty sp
        LEFT JOIN FETCH ws.dependsOn dep
        LEFT JOIN FETCH dep.step depStep
        WHERE w.workflowId IN :workflowIds
        ORDER BY ws.orderIndex ASC, ws.createdAt ASC
        """)
    List<WorkflowStep> findWithStepDetailsByWorkflowIdIn(@Param("workflowIds") Collection<UUID> workflowIds);

    @Modifying
    @Query(
            value = """
                DELETE FROM workflow_step_dependency
                WHERE workflow_step_id IN (SELECT id FROM workflow_step WHERE workflow_id = :workflowId)
                   OR depends_on_workflow_step_id IN (SELECT id FROM workflow_step WHERE workflow_id = :workflowId)
                """,
            nativeQuery = true
    )
    void deleteDependenciesByWorkflowId(@Param("workflowId") UUID workflowId);

    @Modifying
    @Query("DELETE FROM WorkflowStep ws WHERE ws.workflow.workflowId = :workflowId")
    void deleteByWorkflowWorkflowId(@Param("workflowId") UUID workflowId);

    boolean existsByStep_StepIdAndWorkflow_IsDeletedFalse(UUID stepId);

    @Query("""
        SELECT CASE WHEN COUNT(ws) > 0 THEN true ELSE false END
        FROM WorkflowStep ws
        WHERE ws.step.stepId = :stepId
          AND ws.workflow.isDeleted = false
          AND NOT EXISTS (
              SELECT 1 FROM WorkflowSubCategory wsc
              WHERE wsc.workflow = ws.workflow
                AND wsc.subCategory.subCategoryId = :newSubCategoryId
          )
        """)
    boolean existsNonDeletedWorkflowUsingStepWithoutSubCategory(
            @Param("stepId") UUID stepId,
            @Param("newSubCategoryId") UUID newSubCategoryId
    );
}
