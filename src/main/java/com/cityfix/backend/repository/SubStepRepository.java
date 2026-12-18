package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.SubStep;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SubStepRepository extends JpaRepository<SubStep, UUID> {

    @EntityGraph(attributePaths = {"step"})
    Optional<SubStep> findBySubStepIdAndIsDeletedFalse(UUID subStepId);

    List<SubStep> findByStep_StepIdAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(UUID stepId);

    List<SubStep> findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(Collection<UUID> stepIds);

    @Query("SELECT COALESCE(MAX(ss.orderIndex), 0) FROM SubStep ss WHERE ss.step.stepId = :stepId AND ss.isDeleted = false")
    int findMaxOrderIndexByStepId(@Param("stepId") UUID stepId);

    @Modifying
    @Query("UPDATE SubStep ss SET ss.isDeleted = true, ss.deletedAt = :deletedAt WHERE ss.step.stepId = :stepId AND ss.isDeleted = false")
    int softDeleteByStepId(@Param("stepId") UUID stepId, @Param("deletedAt") LocalDateTime deletedAt);
}
