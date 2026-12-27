package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.RoutingRuleMapper;
import com.cityfix.backend.model.dto.request.CreateRoutingRuleRequest;
import com.cityfix.backend.model.dto.request.UpdateRoutingRuleRequest;
import com.cityfix.backend.model.dto.response.RoutingRuleResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.RoutingRule;
import com.cityfix.backend.repository.CategoryRepository;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.RoutingRuleRepository;
import com.cityfix.backend.service.impl.RoutingRuleServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RoutingRuleServiceTest {

    @Mock
    private RoutingRuleRepository routingRuleRepository;

    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private com.cityfix.backend.repository.JurisdictionZoneRepository jurisdictionZoneRepository;

    @Mock
    private com.cityfix.backend.repository.ZoneCategoryJurisdictionRepository zoneCategoryJurisdictionRepository;

    @Mock
    private RoutingRuleMapper routingRuleMapper;

    @InjectMocks
    private RoutingRuleServiceImpl routingRuleService;

    private UUID ruleId;
    private UUID departmentId;
    private UUID categoryId;
    private Department mockDepartment;
    private Category mockCategory;
    private RoutingRule mockRule;
    private RoutingRuleResponse mockResponse;
    private CreateRoutingRuleRequest createRequest;
    private UpdateRoutingRuleRequest updateRequest;

    @BeforeEach
    void setUp() {
        ruleId = UUID.randomUUID();
        departmentId = UUID.randomUUID();
        categoryId = UUID.randomUUID();

        mockDepartment = Department.builder()
                .departmentId(departmentId)
                .name("Phòng xử lý sự cố hạ tầng phường Long Trường")
                .build();

        mockCategory = Category.builder()
                .categoryId(categoryId)
                .name("Hạ tầng giao thông")
                .build();

        mockRule = RoutingRule.builder()
                .ruleId(ruleId)
                .department(mockDepartment)
                .category(mockCategory)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Long Trường")
                .build();

        mockResponse = new RoutingRuleResponse(
                ruleId,
                departmentId,
                "Phòng xử lý sự cố hạ tầng phường Long Trường",
                categoryId,
                "Hạ tầng giao thông",
                "Thành phố Hồ Chí Minh",
                "Phường Long Trường",
                LocalDateTime.now(),
                LocalDateTime.now()
        );

        createRequest = new CreateRoutingRuleRequest(
                departmentId,
                categoryId,
                "Thành phố Hồ Chí Minh",
                "Phường Long Trường"
        );

        updateRequest = new UpdateRoutingRuleRequest(
                departmentId,
                categoryId,
                "Thành phố Hồ Chí Minh",
                "Phường Trường Thạnh"
        );
    }

    @Test
    @DisplayName("createRoutingRule_validData_returnsRoutingRuleResponse")
    void createRoutingRule_validData_returnsRoutingRuleResponse() {
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of());
        when(routingRuleMapper.toEntity(createRequest)).thenReturn(mockRule);
        when(routingRuleRepository.save(any(RoutingRule.class))).thenReturn(mockRule);
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        RoutingRuleResponse result = routingRuleService.createRoutingRule(createRequest);

        assertThat(result).isNotNull();
        assertThat(result.departmentId()).isEqualTo(departmentId);
        assertThat(result.categoryId()).isEqualTo(categoryId);

        verify(routingRuleRepository, times(1)).save(any(RoutingRule.class));
    }

    @Test
    @DisplayName("createRoutingRule_duplicateRule_throwsRoutingRuleConflictException")
    void createRoutingRule_duplicateRule_throwsRoutingRuleConflictException() {
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of(mockRule));

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(createRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_CONFLICT);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_departmentNotFound_throwsDepartmentNotFoundException")
    void createRoutingRule_departmentNotFound_throwsDepartmentNotFoundException() {
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(createRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.DEPARTMENT_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("getRoutingRuleById_validId_returnsRoutingRuleResponse")
    void getRoutingRuleById_validId_returnsRoutingRuleResponse() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        RoutingRuleResponse result = routingRuleService.getRoutingRuleById(ruleId);

        assertThat(result).isNotNull();
        assertThat(result.ruleId()).isEqualTo(ruleId);
    }

    @Test
    @DisplayName("getRoutingRuleById_nonExistentOrSoftDeleted_throwsRoutingRuleNotFoundException")
    void getRoutingRuleById_nonExistentOrSoftDeleted_throwsRoutingRuleNotFoundException() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.getRoutingRuleById(ruleId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_NOT_FOUND);

        verify(routingRuleMapper, never()).toResponse(any());
    }

    @Test
    @DisplayName("updateRoutingRule_validData_returnsUpdatedRoutingRuleResponse")
    void updateRoutingRule_validData_returnsUpdatedRoutingRuleResponse() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of(mockRule));
        when(routingRuleRepository.save(mockRule)).thenReturn(mockRule);
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        RoutingRuleResponse result = routingRuleService.updateRoutingRule(ruleId, updateRequest);

        assertThat(result).isNotNull();
        verify(routingRuleMapper).updateEntityFromRequest(updateRequest, mockRule);
        verify(routingRuleRepository).save(mockRule);
    }

    @Test
    @DisplayName("updateRoutingRule_ruleNotFound_throwsRoutingRuleNotFoundException")
    void updateRoutingRule_ruleNotFound_throwsRoutingRuleNotFoundException() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.updateRoutingRule(ruleId, updateRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateRoutingRule_conflictingScope_throwsRoutingRuleConflictException")
    void updateRoutingRule_conflictingScope_throwsRoutingRuleConflictException() {
        RoutingRule otherSameScopeRule = RoutingRule.builder()
                .ruleId(UUID.randomUUID())
                .department(mockDepartment)
                .category(mockCategory)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Trường Thạnh")
                .build();
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of(mockRule, otherSameScopeRule));

        assertThatThrownBy(() -> routingRuleService.updateRoutingRule(ruleId, updateRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_CONFLICT);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_withZoneMatchingLevel_succeedsAndDoesNotConflictWithGeneralRule")
    void createRoutingRule_withZoneMatchingLevel_succeedsAndDoesNotConflictWithGeneralRule() {
        UUID zoneId = UUID.randomUUID();
        Department cityDept = Department.builder()
                .departmentId(departmentId)
                .name("Sở Xây dựng TP")
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.CITY)
                .build();
        com.cityfix.backend.model.entity.JurisdictionZone zone = com.cityfix.backend.model.entity.JurisdictionZone.builder()
                .zoneId(zoneId).name("Xa lộ Hà Nội").isActive(true).build();
        com.cityfix.backend.model.entity.ZoneCategoryJurisdiction zcj = com.cityfix.backend.model.entity.ZoneCategoryJurisdiction.builder()
                .zone(zone).category(mockCategory)
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.CITY)
                .priority(20).isActive(true).build();

        CreateRoutingRuleRequest zoneReq = new CreateRoutingRuleRequest(
                departmentId, categoryId, "Thành phố Hồ Chí Minh", "Phường Long Trường", zoneId
        );
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(cityDept));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));
        when(jurisdictionZoneRepository.findByZoneIdAndIsDeletedFalse(zoneId)).thenReturn(Optional.of(zone));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalseAndIsActiveTrue(zoneId, categoryId))
                .thenReturn(Optional.of(zcj));
        when(routingRuleRepository.existsByCategoryCategoryIdAndZoneZoneIdAndIsDeletedFalse(categoryId, zoneId)).thenReturn(false);
        // Rule chung (zone == null) cùng phường vẫn tồn tại -> không được xung đột với rule gắn zoneId cụ thể
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of(mockRule));
        when(routingRuleMapper.toEntity(zoneReq)).thenReturn(RoutingRule.builder().build());
        when(routingRuleRepository.save(any(RoutingRule.class))).thenAnswer(inv -> inv.getArgument(0));
        when(routingRuleMapper.toResponse(any(RoutingRule.class))).thenReturn(
                new RoutingRuleResponse(ruleId, departmentId, "Sở Xây dựng TP", categoryId, "Hạ tầng giao thông",
                        "Thành phố Hồ Chí Minh", "Phường Long Trường", zoneId, "Xa lộ Hà Nội",
                        LocalDateTime.now(), LocalDateTime.now())
        );

        RoutingRuleResponse res = routingRuleService.createRoutingRule(zoneReq);

        assertThat(res.zoneId()).isEqualTo(zoneId);
        assertThat(res.zoneName()).isEqualTo("Xa lộ Hà Nội");
        verify(routingRuleRepository).save(argThat(r -> r.getZone() != null && zoneId.equals(r.getZone().getZoneId())));
    }

    @Test
    @DisplayName("createRoutingRule_withZoneMismatchedDepartmentLevel_throwsForbiddenLevelMismatch")
    void createRoutingRule_withZoneMismatchedDepartmentLevel_throwsForbiddenLevelMismatch() {
        UUID zoneId = UUID.randomUUID();
        Department wardDept = Department.builder()
                .departmentId(departmentId).name("Phòng Hạ tầng Phường")
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.WARD).build();
        com.cityfix.backend.model.entity.JurisdictionZone zone = com.cityfix.backend.model.entity.JurisdictionZone.builder()
                .zoneId(zoneId).name("Khu Công nghệ cao").isActive(true).build();
        com.cityfix.backend.model.entity.ZoneCategoryJurisdiction zcj = com.cityfix.backend.model.entity.ZoneCategoryJurisdiction.builder()
                .zone(zone).category(mockCategory)
                .managementLevel(com.cityfix.backend.model.enums.ManagementLevel.THIRD_PARTY)
                .priority(30).isActive(true).build();

        CreateRoutingRuleRequest req = new CreateRoutingRuleRequest(
                departmentId, categoryId, "Thành phố Hồ Chí Minh", "Phường Tăng Nhơn Phú", zoneId
        );
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(wardDept));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));
        when(jurisdictionZoneRepository.findByZoneIdAndIsDeletedFalse(zoneId)).thenReturn(Optional.of(zone));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalseAndIsActiveTrue(zoneId, categoryId))
                .thenReturn(Optional.of(zcj));

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(req))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_LEVEL_MISMATCH);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_withZoneNotConfiguredForCategory_throwsZoneCategoryJurisdictionNotFound")
    void createRoutingRule_withZoneNotConfiguredForCategory_throwsZoneCategoryJurisdictionNotFound() {
        UUID zoneId = UUID.randomUUID();
        com.cityfix.backend.model.entity.JurisdictionZone zone = com.cityfix.backend.model.entity.JurisdictionZone.builder()
                .zoneId(zoneId).name("Khu vực A").isActive(true).build();

        CreateRoutingRuleRequest req = new CreateRoutingRuleRequest(
                departmentId, categoryId, "Thành phố Hồ Chí Minh", "Phường Tăng Nhơn Phú", zoneId
        );
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));
        when(jurisdictionZoneRepository.findByZoneIdAndIsDeletedFalse(zoneId)).thenReturn(Optional.of(zone));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalseAndIsActiveTrue(zoneId, categoryId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(req))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ZONE_CATEGORY_JURISDICTION_NOT_FOUND);
    }

    @Test
    @DisplayName("updateRoutingRule_clearingZoneIdToNull_succeedsAndClearsZone")
    void updateRoutingRule_clearingZoneIdToNull_succeedsAndClearsZone() {
        com.cityfix.backend.model.entity.JurisdictionZone oldZone = com.cityfix.backend.model.entity.JurisdictionZone.builder()
                .zoneId(UUID.randomUUID()).name("Old Zone").isActive(true).build();
        mockRule.setZone(oldZone);

        UpdateRoutingRuleRequest clearZoneReq = new UpdateRoutingRuleRequest(
                departmentId, categoryId, "Thành phố Hồ Chí Minh", "Phường Trường Thạnh", null
        );
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId)).thenReturn(List.of(mockRule));
        when(routingRuleRepository.save(mockRule)).thenReturn(mockRule);
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        routingRuleService.updateRoutingRule(ruleId, clearZoneReq);

        assertThat(mockRule.getZone()).isNull();
        verify(routingRuleRepository).save(mockRule);
    }

    @Test
    @DisplayName("updateRoutingRule_departmentNotFound_throwsDepartmentNotFoundException")
    void updateRoutingRule_departmentNotFound_throwsDepartmentNotFoundException() {
        UUID newDeptId = UUID.randomUUID();
        UpdateRoutingRuleRequest reqWithUnknownDept = new UpdateRoutingRuleRequest(
                newDeptId, categoryId, "Thành phố Hồ Chí Minh", "Phường Trường Thạnh"
        );

        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));
        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(newDeptId)).thenReturn(Optional.empty());
        when(departmentRepository.findById(newDeptId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.updateRoutingRule(ruleId, reqWithUnknownDept))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.DEPARTMENT_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("searchRoutingRules_withSpecificFilters_returnsMatchingPage")
    @SuppressWarnings("unchecked")
    void searchRoutingRules_withSpecificFilters_returnsMatchingPage() {
        Pageable pageable = PageRequest.of(0, 10);
        Page<RoutingRule> rulePage = new PageImpl<>(List.of(mockRule), pageable, 1);

        when(routingRuleRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(rulePage);
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        Page<RoutingRuleResponse> result = routingRuleService.searchRoutingRules(
                categoryId, "Thành phố Hồ Chí Minh", "Phường Long Trường", departmentId, pageable
        );

        assertThat(result).isNotNull();
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).ruleId()).isEqualTo(ruleId);
        verify(routingRuleRepository).findAll(any(Specification.class), eq(pageable));
    }

    @Test
    @DisplayName("searchRoutingRules_withAllOptionalFiltersNull_returnsAllActiveRulesPage")
    @SuppressWarnings("unchecked")
    void searchRoutingRules_withAllOptionalFiltersNull_returnsAllActiveRulesPage() {
        Pageable pageable = PageRequest.of(0, 10);
        Page<RoutingRule> rulePage = new PageImpl<>(List.of(mockRule), pageable, 1);

        when(routingRuleRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(rulePage);
        when(routingRuleMapper.toResponse(mockRule)).thenReturn(mockResponse);

        Page<RoutingRuleResponse> result = routingRuleService.searchRoutingRules(null, null, null, null, pageable);

        assertThat(result).isNotNull();
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent()).hasSize(1);
        verify(routingRuleRepository).findAll(any(Specification.class), eq(pageable));
    }

    @Test
    @DisplayName("searchRoutingRules_whenNoRulesMatchFilters_returnsEmptyPage")
    @SuppressWarnings("unchecked")
    void searchRoutingRules_whenNoRulesMatchFilters_returnsEmptyPage() {
        Pageable pageable = PageRequest.of(0, 10);
        Page<RoutingRule> emptyPage = new PageImpl<>(List.of(), pageable, 0);

        when(routingRuleRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(emptyPage);

        Page<RoutingRuleResponse> result = routingRuleService.searchRoutingRules(
                categoryId, "Tỉnh Cà Mau", "Phường 1", departmentId, pageable
        );

        assertThat(result).isNotNull();
        assertThat(result.getTotalElements()).isZero();
        assertThat(result.getContent()).isEmpty();
        verify(routingRuleMapper, never()).toResponse(any());
    }

    @Test
    @DisplayName("getRoutingRulesByDepartment_validDepartmentId_returnsList")
    void getRoutingRulesByDepartment_validDepartmentId_returnsList() {
        when(departmentRepository.existsByDepartmentIdAndIsDeletedFalse(departmentId)).thenReturn(true);
        when(routingRuleRepository.findByDepartmentDepartmentIdAndIsDeletedFalse(departmentId)).thenReturn(List.of(mockRule));
        when(routingRuleMapper.toResponseList(List.of(mockRule))).thenReturn(List.of(mockResponse));

        List<RoutingRuleResponse> result = routingRuleService.getRoutingRulesByDepartment(departmentId);

        assertThat(result).hasSize(1);
        verify(departmentRepository, times(1)).existsByDepartmentIdAndIsDeletedFalse(departmentId);
        verify(routingRuleRepository, times(1)).findByDepartmentDepartmentIdAndIsDeletedFalse(departmentId);
    }

    @Test
    @DisplayName("getRoutingRulesByDepartment_zeroRulesConfigured_returnsEmptyList")
    void getRoutingRulesByDepartment_zeroRulesConfigured_returnsEmptyList() {
        when(departmentRepository.existsByDepartmentIdAndIsDeletedFalse(departmentId)).thenReturn(true);
        when(routingRuleRepository.findByDepartmentDepartmentIdAndIsDeletedFalse(departmentId)).thenReturn(List.of());
        when(routingRuleMapper.toResponseList(List.of())).thenReturn(List.of());

        List<RoutingRuleResponse> result = routingRuleService.getRoutingRulesByDepartment(departmentId);

        assertThat(result).isNotNull().isEmpty();
        verify(routingRuleRepository).findByDepartmentDepartmentIdAndIsDeletedFalse(departmentId);
    }

    @Test
    @DisplayName("getRoutingRulesByDepartment_softDeletedOrNonExistentDepartment_throwsDepartmentNotFoundException")
    void getRoutingRulesByDepartment_softDeletedOrNonExistentDepartment_throwsDepartmentNotFoundException() {
        when(departmentRepository.existsByDepartmentIdAndIsDeletedFalse(departmentId)).thenReturn(false);

        assertThatThrownBy(() -> routingRuleService.getRoutingRulesByDepartment(departmentId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.DEPARTMENT_NOT_FOUND);

        verify(routingRuleRepository, never()).findByDepartmentDepartmentIdAndIsDeletedFalse(any());
    }

    @Test
    @DisplayName("deleteRoutingRule_validId_softDeletesEntity")
    void deleteRoutingRule_validId_softDeletesEntity() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.of(mockRule));

        routingRuleService.deleteRoutingRule(ruleId);

        verify(routingRuleRepository, times(1)).save(mockRule);
        assertThat(mockRule.isDeleted()).isTrue();
        assertThat(mockRule.getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("deleteRoutingRule_nonExistentOrAlreadyDeleted_throwsRoutingRuleNotFoundException")
    void deleteRoutingRule_nonExistentOrAlreadyDeleted_throwsRoutingRuleNotFoundException() {
        when(routingRuleRepository.findByRuleIdAndIsDeletedFalse(ruleId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> routingRuleService.deleteRoutingRule(ruleId))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_overlappingNormalizedLocation_throwsRoutingRuleConflictException")
    void createRoutingRule_overlappingNormalizedLocation_throwsRoutingRuleConflictException() {
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));

        CreateRoutingRuleRequest variantRequest = new CreateRoutingRuleRequest(
                departmentId,
                categoryId,
                "TP. Hồ Chí Minh",
                "P. Long Trường"
        );

        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(categoryId))
                .thenReturn(List.of(mockRule));

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(variantRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ROUTING_RULE_CONFLICT);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_softDeletedDepartment_throwsDepartmentNotFoundException")
    void createRoutingRule_softDeletedDepartment_throwsDepartmentNotFoundException() {
        mockDepartment.setDeleted(true);
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(createRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.DEPARTMENT_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }

    @Test
    @DisplayName("createRoutingRule_softDeletedOrInactiveCategory_throwsCategoryNotFoundException")
    void createRoutingRule_softDeletedOrInactiveCategory_throwsCategoryNotFoundException() {
        mockCategory.setActive(false);
        when(departmentRepository.findById(departmentId)).thenReturn(Optional.of(mockDepartment));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(mockCategory));

        assertThatThrownBy(() -> routingRuleService.createRoutingRule(createRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.CATEGORY_NOT_FOUND);

        verify(routingRuleRepository, never()).save(any());
    }
}
