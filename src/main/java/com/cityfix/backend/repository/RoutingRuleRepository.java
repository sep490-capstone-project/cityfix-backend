package com.cityfix.backend.repository;

import com.cityfix.backend.model.entity.RoutingRule;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RoutingRuleRepository extends JpaRepository<RoutingRule, UUID>, JpaSpecificationExecutor<RoutingRule> {

    @Override
    @EntityGraph(attributePaths = {"department", "category"})
    Page<RoutingRule> findAll(Specification<RoutingRule> spec, Pageable pageable);

    boolean existsByCategoryCategoryIdAndProvinceAndWardAndIsDeletedFalse(UUID categoryId, String province, String ward);

    boolean existsByCategoryCategoryIdAndProvinceAndWardAndRuleIdNotAndIsDeletedFalse(UUID categoryId, String province, String ward, UUID ruleId);

    @EntityGraph(attributePaths = {"department", "category"})
    Optional<RoutingRule> findByRuleIdAndIsDeletedFalse(UUID ruleId);

    Optional<RoutingRule> findByCategoryCategoryIdAndProvinceAndWardAndIsDeletedFalse(UUID categoryId, String province, String ward);

    @EntityGraph(attributePaths = {"department", "category"})
    List<RoutingRule> findByDepartmentDepartmentIdAndIsDeletedFalse(UUID departmentId);

    @EntityGraph(attributePaths = {"department", "category"})
    Page<RoutingRule> findByDepartmentDepartmentIdAndIsDeletedFalse(UUID departmentId, Pageable pageable);
    
    @EntityGraph(attributePaths = {"department", "category"})
    List<RoutingRule> findByCategoryCategoryIdAndIsDeletedFalse(UUID categoryId);

    @EntityGraph(attributePaths = {"department", "category"})
    List<RoutingRule> findByCategoryCategoryIdInAndIsDeletedFalse(java.util.Collection<UUID> categoryIds);

    @EntityGraph(attributePaths = {"department", "category"})
    List<RoutingRule> findByIsDeletedFalse();

    long countByIsDeletedFalse();
}
