package com.cityfix.backend.service;

import com.cityfix.backend.mapper.TicketHistoryMapper;
import com.cityfix.backend.model.dto.WorkflowDispatchPlan;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.entity.*;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.Priority;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.*;
import com.cityfix.backend.service.impl.TicketWorkflowEngineImpl;
import com.cityfix.backend.util.WorkflowSignatureUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TicketWorkflowProvisioningTest {

    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private TicketStepRepository ticketStepRepository;
    @Mock
    private TicketHistoryRepository ticketHistoryRepository;
    @Mock
    private ResolutionEvidenceRepository resolutionEvidenceRepository;
    @Mock
    private TicketHistoryMapper ticketHistoryMapper;
    @Mock
    private NotificationService notificationService;
    @Mock
    private StaffDeadlineViolationService staffDeadlineViolationService;
    @Mock
    private StaffAvailabilitySyncService staffAvailabilitySyncService;
    @Mock
    private WorkflowRepository workflowRepository;
    @Mock
    private WorkflowSubCategoryRepository workflowSubCategoryRepository;
    @Mock
    private WorkflowStepRepository workflowStepRepository;
    @Mock
    private SubStepRepository subStepRepository;
    @Mock
    private TicketStepSubStepRepository ticketStepSubStepRepository;
    @Mock
    private RoutingRuleRepository routingRuleRepository;
    @Mock
    private LocationService locationService;
    @Mock
    private JurisdictionResolutionService jurisdictionResolutionService;
    @Mock
    private SmartDispatchService smartDispatchService;
    @Mock
    private StaffTicketQueueService staffTicketQueueService;

    @InjectMocks
    private TicketWorkflowEngineImpl workflowEngine;

    private GeometryFactory geometryFactory;
    private Point ticketPoint;
    private Category catTree;
    private Category catPower;
    private SubCategory subCatTree;
    private SubCategory subCatPower;
    private Step stepCutPower;
    private Step stepCutTree;
    private Step stepCleanRoad;
    private Department deptWard;
    private Department deptCity;
    private Department deptPowerThirdParty;
    private User staffWard1;
    private User staffWard2;
    private User staffCity;
    private User staffPower;

    @BeforeEach
    void setUp() {
        geometryFactory = new GeometryFactory(new PrecisionModel(), 4326);
        ticketPoint = geometryFactory.createPoint(new Coordinate(106.70098, 10.77653));

        catTree = Category.builder().categoryId(UUID.randomUUID()).name("Cây xanh").isActive(true).build();
        catPower = Category.builder().categoryId(UUID.randomUUID()).name("Điện lực").isActive(true).build();

        subCatTree = SubCategory.builder()
                .subCategoryId(UUID.fromString("11111111-1111-1111-1111-111111111111"))
                .category(catTree)
                .name("Cây ngã")
                .priority(Priority.LOW)
                .defaultLevel(ManagementLevel.WARD)
                .isActive(true)
                .build();

        subCatPower = SubCategory.builder()
                .subCategoryId(UUID.fromString("22222222-2222-2222-2222-222222222222"))
                .category(catPower)
                .name("Đứt dây điện")
                .priority(Priority.LOW)
                .defaultLevel(ManagementLevel.THIRD_PARTY)
                .isActive(true)
                .build();

        stepCutPower = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCatPower)
                .stepName("Ngắt điện an toàn")
                .duration(2)
                .build();

        stepCutTree = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCatTree)
                .stepName("Cưa dọn cây ngã")
                .duration(4)
                .build();

        stepCleanRoad = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCatTree)
                .stepName("Vệ sinh mặt đường")
                .duration(1)
                .build();

        deptWard = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("UBND Phường Bến Nghé")
                .managementLevel(ManagementLevel.WARD)
                .build();

        deptCity = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Công ty Cây xanh TP")
                .managementLevel(ManagementLevel.CITY)
                .build();

        deptPowerThirdParty = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Tổng Công ty Điện lực")
                .managementLevel(ManagementLevel.THIRD_PARTY)
                .build();

        staffWard1 = User.builder().userId(UUID.randomUUID()).fullName("Đội Phường 1").build();
        staffWard2 = User.builder().userId(UUID.randomUUID()).fullName("Đội Phường 2").build();
        staffCity = User.builder().userId(UUID.randomUUID()).fullName("Đội Cây xanh TP 1").build();
        staffPower = User.builder().userId(UUID.randomUUID()).fullName("Đầu mối Điện lực").build();
    }

    @Test
    @DisplayName("prepareAndInstantiate_multiSubCategoryWorkflow_combinesThirdPartyAndGisCityEscalationAndClonesChecklist")
    void prepareAndInstantiate_multiSubCategoryWorkflow_combinesThirdPartyAndGisCityEscalationAndClonesChecklist() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId(), subCatPower.getSubCategoryId()));
        Workflow workflow = Workflow.builder()
                .workflowId(wfId)
                .name("Xử lý cây ngã đè dây điện")
                .subCategorySignature(sig)
                .isActive(true)
                .build();

        stepCutPower.setIsPDF(true);
        stepCutPower.setIsImage(false);
        stepCutTree.setIsPDF(false);
        stepCutTree.setIsImage(true);

        WorkflowStep wsPower = WorkflowStep.builder()
                .id(UUID.randomUUID())
                .workflow(workflow)
                .step(stepCutPower)
                .orderIndex(1)
                .managementLevel(ManagementLevel.THIRD_PARTY)
                .dependsOn(new HashSet<>())
                .build();

        WorkflowStep wsTree = WorkflowStep.builder()
                .id(UUID.randomUUID())
                .workflow(workflow)
                .step(stepCutTree)
                .orderIndex(2)
                .managementLevel(ManagementLevel.WARD)
                .dependsOn(new HashSet<>(List.of(wsPower)))
                .build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId)).thenReturn(List.of(
                WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build(),
                WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatPower).build()
        ));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(wsTree, wsPower));

        when(locationService.getBoundaryFromCoordinates(10.77653, 106.70098)).thenReturn(
                LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build()
        );

        // Cây xanh rơi vào đường trục chính cấp CITY theo PostGIS V48
        when(jurisdictionResolutionService.resolveJurisdiction(10.77653, 106.70098, catTree.getCategoryId()))
                .thenReturn(JurisdictionResolutionResponse.builder()
                        .matched(true)
                        .categoryId(catTree.getCategoryId())
                        .resolvedManagementLevel(ManagementLevel.CITY)
                        .build());

        RoutingRule powerRule = RoutingRule.builder()
                .category(catPower)
                .department(deptPowerThirdParty)
                .province("Thành phố Hồ Chí Minh")
                .ward(null)
                .build();
        RoutingRule treeWardRule = RoutingRule.builder()
                .category(catTree)
                .department(deptWard)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .build();
        RoutingRule treeCityRule = RoutingRule.builder()
                .category(catTree)
                .department(deptCity)
                .province("Thành phố Hồ Chí Minh")
                .ward(null)
                .build();

        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catPower.getCategoryId()))
                .thenReturn(List.of(powerRule));
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(treeWardRule, treeCityRule));

        when(smartDispatchService.selectBestStaff(eq(deptPowerThirdParty), eq(stepCutPower), eq(ticketPoint), anyCollection()))
                .thenReturn(Optional.of(staffPower));
        when(smartDispatchService.selectBestStaff(eq(deptCity), eq(stepCutTree), eq(ticketPoint), anyCollection()))
                .thenReturn(Optional.of(staffCity));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(
                List.of(subCatTree, subCatPower),
                ticketPoint,
                "12 Lê Lợi, Phường Bến Nghé, Quận 1, TP. Hồ Chí Minh"
        );

        assertThat(plan.isMatched()).isTrue();
        assertThat(plan.getPlannedSteps()).hasSize(2);
        // Topo order: wsPower (1) -> wsTree (2)
        assertThat(plan.getPlannedSteps().get(0).getMasterStepId()).isEqualTo(stepCutPower.getStepId());
        assertThat(plan.getPlannedSteps().get(0).getEffectiveManagementLevel()).isEqualTo(ManagementLevel.THIRD_PARTY);
        assertThat(plan.getPlannedSteps().get(0).getDepartment()).isEqualTo(deptPowerThirdParty);
        assertThat(plan.getPlannedSteps().get(0).getAssignee()).isEqualTo(staffPower);

        assertThat(plan.getPlannedSteps().get(1).getMasterStepId()).isEqualTo(stepCutTree.getStepId());
        assertThat(plan.getPlannedSteps().get(1).getEffectiveManagementLevel()).isEqualTo(ManagementLevel.CITY);
        assertThat(plan.getPlannedSteps().get(1).getDepartment()).isEqualTo(deptCity);
        assertThat(plan.getPlannedSteps().get(1).getAssignee()).isEqualTo(staffCity);

        // THIRD_PARTY không bị gọi GIS override
        verify(jurisdictionResolutionService, never()).resolveJurisdiction(anyDouble(), anyDouble(), eq(catPower.getCategoryId()));

        // Instantiate TicketSteps + DAG dependsOn + SubStep cloning
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 22, 10, 0);
        Ticket ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .createdAt(createdAt)
                .status(TicketStatus.ASSIGNED)
                .steps(new ArrayList<>())
                .build();

        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> {
            List<TicketStep> list = inv.getArgument(0);
            for (TicketStep ts : list) {
                if (ts.getId() == null) {
                    ts.setId(UUID.randomUUID());
                }
            }
            return list;
        });

        SubStep subStepPower1 = SubStep.builder().subStepId(UUID.randomUUID()).step(stepCutPower).title("Kiểm tra nguồn điện").orderIndex(1).build();
        SubStep subStepTree1 = SubStep.builder().subStepId(UUID.randomUUID()).step(stepCutTree).title("Đặt rào chắn").orderIndex(1).build();
        SubStep subStepTree2 = SubStep.builder().subStepId(UUID.randomUUID()).step(stepCutTree).title("Cưa thân cây").orderIndex(2).build();

        when(ticketStepSubStepRepository.findTicketStepIdsWithExistingSubSteps(anyCollection())).thenReturn(Collections.emptyList());
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of(subStepPower1, subStepTree1, subStepTree2));
        when(ticketStepSubStepRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        List<TicketStep> createdSteps = workflowEngine.instantiateWorkflowSteps(ticket, plan);

        assertThat(createdSteps).hasSize(2);
        TicketStep tsPower = createdSteps.get(0);
        TicketStep tsTree = createdSteps.get(1);

        assertThat(tsPower.getStepNumber()).isEqualTo(1);
        assertThat(tsPower.getIsPDF()).isTrue();
        assertThat(tsPower.getIsImage()).isFalse();
        assertThat(tsPower.getStatus()).isEqualTo(AssignmentStatus.IN_PROGRESS);
        assertThat(tsPower.getStartedAt()).isNotNull();
        assertThat(tsPower.getQueuedAt()).isNull();
        assertThat(tsPower.getDeadline()).isEqualTo(createdAt.plusHours(2));
        assertThat(tsPower.getDependsOn()).isEmpty();
        assertThat(tsPower.getSubSteps()).hasSize(1);
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);

        assertThat(tsTree.getStepNumber()).isEqualTo(2);
        assertThat(tsTree.getIsPDF()).isFalse();
        assertThat(tsTree.getIsImage()).isTrue();
        assertThat(tsTree.getStartedAt()).isNull();
        assertThat(tsTree.getDeadline()).isEqualTo(createdAt.plusHours(6));
        assertThat(tsTree.getDependsOn()).containsExactly(tsPower);
        assertThat(tsTree.getSubSteps()).hasSize(2);
        assertThat(tsTree.getSubSteps()).extracting(TicketStepSubStep::getTitle)
                .containsExactly("Đặt rào chắn", "Cưa thân cây");

        verify(staffAvailabilitySyncService).markBusy(staffPower.getUserId());
        verify(staffAvailabilitySyncService).markBusy(staffCity.getUserId());
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_gisNotMatched_retainsWorkflowStepManagementLevel")
    void prepareWorkflowDispatchPlan_gisNotMatched_retainsWorkflowStepManagementLevel() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã cấp TP").subCategorySignature(sig).isActive(true).build();
        WorkflowStep wsTreeCity = WorkflowStep.builder()
                .id(UUID.randomUUID())
                .workflow(workflow)
                .step(stepCutTree)
                .orderIndex(1)
                .managementLevel(ManagementLevel.CITY)
                .dependsOn(new HashSet<>())
                .build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(wsTreeCity));
        when(locationService.getBoundaryFromCoordinates(10.77653, 106.70098))
                .thenReturn(LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build());
        when(jurisdictionResolutionService.resolveJurisdiction(10.77653, 106.70098, catTree.getCategoryId()))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(RoutingRule.builder().category(catTree).department(deptCity).province("TP. Hồ Chí Minh").build()));
        when(smartDispatchService.selectBestStaff(eq(deptCity), eq(stepCutTree), eq(ticketPoint), anyCollection()))
                .thenReturn(Optional.of(staffCity));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(List.of(subCatTree), ticketPoint, "TP. Hồ Chí Minh");

        assertThat(plan.isMatched()).isTrue();
        assertThat(plan.getPlannedSteps().get(0).getEffectiveManagementLevel()).isEqualTo(ManagementLevel.CITY);
        assertThat(plan.getPlannedSteps().get(0).getDepartment()).isEqualTo(deptCity);
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_parallelStepsSameDepartment_excludesAssignedStaffAndFallsBackWhenOnlyOneStaff")
    void prepareWorkflowDispatchPlan_parallelStepsSameDepartment_excludesAssignedStaffAndFallsBackWhenOnlyOneStaff() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã song song").subCategorySignature(sig).isActive(true).build();

        // 2 bước song song cùng phòng ban WARD (không phụ thuộc nhau)
        WorkflowStep ws1 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();
        WorkflowStep ws2 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCleanRoad).orderIndex(2).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(ws1, ws2));
        when(locationService.getBoundaryFromCoordinates(anyDouble(), anyDouble()))
                .thenReturn(LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build());
        when(jurisdictionResolutionService.resolveJurisdiction(anyDouble(), anyDouble(), eq(catTree.getCategoryId())))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(RoutingRule.builder().category(catTree).department(deptWard).province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build()));

        // Bước 1 lấy staffWard1; bước 2 loại trừ staffWard1 -> hết đội khác -> không cho tái dùng vì song song
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCutTree), eq(ticketPoint), eq(Collections.emptySet())))
                .thenReturn(Optional.of(staffWard1));
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCleanRoad), eq(ticketPoint), argThat(set -> set.contains(staffWard1.getUserId()))))
                .thenReturn(Optional.empty());

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(List.of(subCatTree), ticketPoint, "Phường Bến Nghé, TP. Hồ Chí Minh");

        assertThat(plan.isMatched()).isFalse();
        assertThat(plan.getFallbackReason()).contains("không tìm được đội thi công");
        // Verify không gọi Attempt 2 với tập loại trừ rỗng
        verify(smartDispatchService, times(1)).selectBestStaff(eq(deptWard), eq(stepCleanRoad), eq(ticketPoint), anyCollection());
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_sequentialStepsSameDepartment_reusesStaffWhenNoSecondStaffAvailable")
    void prepareWorkflowDispatchPlan_sequentialStepsSameDepartment_reusesStaffWhenNoSecondStaffAvailable() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã tuần tự").subCategorySignature(sig).isActive(true).build();

        // ws2 phụ thuộc tuần tự vào ws1
        WorkflowStep ws1 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();
        WorkflowStep ws2 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCleanRoad).orderIndex(2).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>(List.of(ws1))).build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(ws1, ws2));
        when(locationService.getBoundaryFromCoordinates(anyDouble(), anyDouble()))
                .thenReturn(LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build());
        when(jurisdictionResolutionService.resolveJurisdiction(anyDouble(), anyDouble(), eq(catTree.getCategoryId())))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(RoutingRule.builder().category(catTree).department(deptWard).province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build()));

        // Bước 1: chọn staffWard1
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCutTree), eq(ticketPoint), argThat(Collection::isEmpty)))
                .thenReturn(Optional.of(staffWard1));
        // Bước 2 Attempt 1 (loại staffWard1): rỗng -> Attempt 2 (không có xung đột song song -> excluded rỗng): tái dùng staffWard1
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCleanRoad), eq(ticketPoint), argThat(set -> set.contains(staffWard1.getUserId()))))
                .thenReturn(Optional.empty());
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCleanRoad), eq(ticketPoint), argThat(Collection::isEmpty)))
                .thenReturn(Optional.of(staffWard1));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(List.of(subCatTree), ticketPoint, "Phường Bến Nghé, TP. Hồ Chí Minh");

        assertThat(plan.isMatched()).isTrue();
        assertThat(plan.getPlannedSteps()).hasSize(2);
        assertThat(plan.getPlannedSteps().get(0).getAssignee()).isEqualTo(staffWard1);
        assertThat(plan.getPlannedSteps().get(1).getAssignee()).isEqualTo(staffWard1);
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_parallelStepsWithTwoStaff_assignsDistinctStaff")
    void prepareWorkflowDispatchPlan_parallelStepsWithTwoStaff_assignsDistinctStaff() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã song song 2 đội").subCategorySignature(sig).isActive(true).build();

        WorkflowStep ws1 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();
        WorkflowStep ws2 = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCleanRoad).orderIndex(2).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(ws1, ws2));
        when(locationService.getBoundaryFromCoordinates(anyDouble(), anyDouble()))
                .thenReturn(LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build());
        when(jurisdictionResolutionService.resolveJurisdiction(anyDouble(), anyDouble(), eq(catTree.getCategoryId())))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(RoutingRule.builder().category(catTree).department(deptWard).province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build()));

        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCutTree), eq(ticketPoint), argThat(Collection::isEmpty)))
                .thenReturn(Optional.of(staffWard1));
        when(smartDispatchService.selectBestStaff(eq(deptWard), eq(stepCleanRoad), eq(ticketPoint), argThat(set -> set.contains(staffWard1.getUserId()))))
                .thenReturn(Optional.of(staffWard2));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(List.of(subCatTree), ticketPoint, "Phường Bến Nghé, TP. Hồ Chí Minh");

        assertThat(plan.isMatched()).isTrue();
        assertThat(plan.getPlannedSteps().get(0).getAssignee()).isEqualTo(staffWard1);
        assertThat(plan.getPlannedSteps().get(1).getAssignee()).isEqualTo(staffWard2);
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_noActiveWorkflow_returnsManualReview")
    void prepareWorkflowDispatchPlan_noActiveWorkflow_returnsManualReview() {
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.empty());

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(List.of(subCatTree), ticketPoint, "TP. Hồ Chí Minh");

        assertThat(plan.isMatched()).isFalse();
        assertThat(plan.getFallbackReason()).contains("chưa có quy trình mẫu");
        verifyNoInteractions(smartDispatchService);
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_gpsResolvedWard10WithoutRule_doesNotMisrouteToWard1BySubstring")
    void prepareWorkflowDispatchPlan_gpsResolvedWard10WithoutRule_doesNotMisrouteToWard1BySubstring() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã phường").subCategorySignature(sig).isActive(true).build();
        WorkflowStep ws = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();

        Department deptWard1 = Department.builder().departmentId(UUID.randomUUID()).name("UBND Phường 1").managementLevel(ManagementLevel.WARD).build();
        RoutingRule ward1Rule = RoutingRule.builder().category(catTree).department(deptWard1).province("Thành phố Hồ Chí Minh").ward("Phường 1").build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(ws));
        when(locationService.getBoundaryFromCoordinates(10.77653, 106.70098))
                .thenReturn(LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường 10").build());
        when(jurisdictionResolutionService.resolveJurisdiction(10.77653, 106.70098, catTree.getCategoryId()))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(ward1Rule));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(
                List.of(subCatTree),
                ticketPoint,
                "12 Lê Lợi, Phường 10, Quận 1, TP. Hồ Chí Minh"
        );

        assertThat(plan.isMatched()).isFalse();
        assertThat(plan.getFallbackReason()).contains("chưa có quy tắc định tuyến");
        verifyNoInteractions(smartDispatchService);
    }

    @Test
    @DisplayName("prepareWorkflowDispatchPlan_noGpsAddressWithWard10_doesNotMisrouteToWard1BySubstring")
    void prepareWorkflowDispatchPlan_noGpsAddressWithWard10_doesNotMisrouteToWard1BySubstring() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTree.getSubCategoryId()));
        Workflow workflow = Workflow.builder().workflowId(wfId).name("Cây ngã phường").subCategorySignature(sig).isActive(true).build();
        WorkflowStep ws = WorkflowStep.builder().id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).managementLevel(ManagementLevel.WARD).dependsOn(new HashSet<>()).build();

        Department deptWard1 = Department.builder().departmentId(UUID.randomUUID()).name("UBND Phường 1").managementLevel(ManagementLevel.WARD).build();
        RoutingRule ward1Rule = RoutingRule.builder().category(catTree).department(deptWard1).province("Thành phố Hồ Chí Minh").ward("Phường 1").build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig)).thenReturn(Optional.of(workflow));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(workflow).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of(ws));
        when(locationService.getBoundaryFromCoordinates(10.77653, 106.70098)).thenReturn(null);
        when(jurisdictionResolutionService.resolveJurisdiction(10.77653, 106.70098, catTree.getCategoryId()))
                .thenReturn(JurisdictionResolutionResponse.builder().matched(false).resolvedManagementLevel(ManagementLevel.WARD).build());
        when(routingRuleRepository.findByCategoryCategoryIdAndIsDeletedFalse(catTree.getCategoryId()))
                .thenReturn(List.of(ward1Rule));

        WorkflowDispatchPlan plan = workflowEngine.prepareWorkflowDispatchPlan(
                List.of(subCatTree),
                ticketPoint,
                "12 Lê Lợi, Phường 10, Quận 1, TP. Hồ Chí Minh"
        );

        assertThat(plan.isMatched()).isFalse();
        verifyNoInteractions(smartDispatchService);
    }

    @Test
    @DisplayName("handleStepReopen_resetsSubStepCompletionForReopenedAndDependentSteps")
    void handleStepReopen_resetsSubStepCompletionForReopenedAndDependentSteps() {
        UUID ticketId = UUID.randomUUID();
        Ticket ticket = Ticket.builder().ticketId(ticketId).status(TicketStatus.IN_PROGRESS).build();
        TicketStep ts1 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).step(stepCutPower).status(AssignmentStatus.IN_PROGRESS).dependsOn(new HashSet<>()).build();
        TicketStep ts2 = TicketStep.builder().id(UUID.randomUUID()).ticket(ticket).step(stepCutTree).status(AssignmentStatus.RESOLVED).dependsOn(new HashSet<>(List.of(ts1))).build();

        TicketStepSubStep completedSubStep1 = TicketStepSubStep.builder()
                .id(UUID.randomUUID())
                .ticketStep(ts1)
                .title("Kiểm tra nguồn điện")
                .orderIndex(1)
                .isCompleted(true)
                .completedAt(LocalDateTime.now().minusMinutes(10))
                .completedBy(staffPower)
                .build();
        TicketStepSubStep completedSubStep2 = TicketStepSubStep.builder()
                .id(UUID.randomUUID())
                .ticketStep(ts2)
                .title("Cưa thân cây")
                .orderIndex(1)
                .isCompleted(true)
                .completedAt(LocalDateTime.now().minusMinutes(5))
                .completedBy(staffCity)
                .build();

        when(ticketStepRepository.findById(ts1.getId())).thenReturn(Optional.of(ts1));
        when(ticketRepository.lockTicketRowById(ticketId)).thenReturn(Optional.of(ticketId));
        when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
        when(ticketStepRepository.findByTicket_TicketIdOrderByCreatedAtAscIdAsc(ticketId)).thenReturn(List.of(ts1, ts2));
        when(resolutionEvidenceRepository.findByTicketStep_IdIn(anyCollection())).thenReturn(Collections.emptyList());
        when(ticketStepSubStepRepository.findByTicketStep_IdInAndIsCompletedTrue(anyCollection()))
                .thenReturn(List.of(completedSubStep1, completedSubStep2));

        workflowEngine.handleStepReopen(ts1.getId(), staffPower, "Cần kiểm tra lại");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> idsCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(ticketStepSubStepRepository).findByTicketStep_IdInAndIsCompletedTrue(idsCaptor.capture());
        assertThat(idsCaptor.getValue()).containsExactlyInAnyOrder(ts1.getId(), ts2.getId());

        assertThat(completedSubStep1.isCompleted()).isFalse();
        assertThat(completedSubStep1.getCompletedAt()).isNull();
        assertThat(completedSubStep1.getCompletedBy()).isNull();
        assertThat(completedSubStep2.isCompleted()).isFalse();
        assertThat(completedSubStep2.getCompletedAt()).isNull();
        assertThat(completedSubStep2.getCompletedBy()).isNull();
        verify(ticketStepSubStepRepository).saveAll(List.of(completedSubStep1, completedSubStep2));
    }

    @Test
    @DisplayName("handleStepCompletion_withIncompleteSubSteps_throwsSubStepsIncompleteAndDoesNotUnlockDownstream")
    void handleStepCompletion_withIncompleteSubSteps_throwsSubStepsIncompleteAndDoesNotUnlockDownstream() {
        Ticket ticket = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).build();
        TicketStep ts1 = TicketStep.builder()
                .id(UUID.randomUUID())
                .ticket(ticket)
                .step(stepCutPower)
                .status(AssignmentStatus.IN_PROGRESS)
                .dependsOn(new HashSet<>())
                .build();

        when(ticketStepRepository.findById(ts1.getId())).thenReturn(Optional.of(ts1));
        when(ticketStepSubStepRepository.existsByTicketStep_IdAndIsCompletedFalse(ts1.getId())).thenReturn(true);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> workflowEngine.handleStepCompletion(ts1.getId()))
                .isInstanceOf(com.cityfix.backend.exception.AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.SUB_STEPS_INCOMPLETE);

        verify(ticketRepository, never()).lockTicketRowById(any());
        verify(ticketStepRepository, never()).save(any());
    }

    @Test
    @DisplayName("instantiateWorkflowSteps_whenAnchorStaffAlreadyHasInProgress_queuesAnchorAsAssigned")
    void instantiateWorkflowSteps_whenAnchorStaffAlreadyHasInProgress_queuesAnchorAsAssigned() {
        Workflow workflow = Workflow.builder().workflowId(UUID.randomUUID()).name("Cây ngã").isActive(true).build();
        WorkflowStep wsTree = WorkflowStep.builder()
                .id(UUID.randomUUID()).workflow(workflow).step(stepCutTree).orderIndex(1).dependsOn(new HashSet<>()).build();
        WorkflowDispatchPlan plan = WorkflowDispatchPlan.matched(workflow, List.of(
                WorkflowDispatchPlan.PlannedWorkflowStep.builder()
                        .workflowStep(wsTree)
                        .effectiveManagementLevel(ManagementLevel.WARD)
                        .department(deptWard)
                        .assignee(staffWard1)
                        .dependsOnMasterStepIds(Collections.emptySet())
                        .build()
        ));

        LocalDateTime now = LocalDateTime.now();
        Ticket ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .createdAt(now)
                .status(TicketStatus.ASSIGNED)
                .steps(new ArrayList<>())
                .build();

        when(ticketStepRepository.saveAll(any())).thenAnswer(inv -> {
            List<TicketStep> list = inv.getArgument(0);
            for (TicketStep ts : list) {
                if (ts.getId() == null) {
                    ts.setId(UUID.randomUUID());
                }
            }
            return list;
        });
        when(staffTicketQueueService.hasInProgressStep(staffWard1.getUserId())).thenReturn(true);
        when(staffTicketQueueService.nextQueueTimestamp(eq(staffWard1.getUserId()), any())).thenReturn(now);
        when(ticketStepSubStepRepository.findTicketStepIdsWithExistingSubSteps(anyCollection())).thenReturn(Collections.emptyList());
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection())).thenReturn(Collections.emptyList());

        List<TicketStep> created = workflowEngine.instantiateWorkflowSteps(ticket, plan);

        assertThat(created).hasSize(1);
        assertThat(created.get(0).getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(created.get(0).getStartedAt()).isNull();
        assertThat(created.get(0).getQueuedAt()).isNotNull();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ASSIGNED);
        verify(notificationService, never()).notifyStepStarted(any(), any());
    }
}
