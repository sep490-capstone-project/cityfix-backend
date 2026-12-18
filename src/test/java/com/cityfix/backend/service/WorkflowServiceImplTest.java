package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.request.UpdateWorkflowStatusRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest.WorkflowStepItemRequest;
import com.cityfix.backend.model.dto.response.WorkflowResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.SubStep;
import com.cityfix.backend.model.entity.Workflow;
import com.cityfix.backend.model.entity.WorkflowStep;
import com.cityfix.backend.model.entity.WorkflowSubCategory;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.Priority;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.repository.WorkflowRepository;
import com.cityfix.backend.repository.WorkflowStepRepository;
import com.cityfix.backend.repository.WorkflowSubCategoryRepository;
import com.cityfix.backend.service.impl.WorkflowServiceImpl;
import com.cityfix.backend.util.WorkflowSignatureUtils;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkflowServiceImplTest {

    @Mock
    private WorkflowRepository workflowRepository;

    @Mock
    private WorkflowSubCategoryRepository workflowSubCategoryRepository;

    @Mock
    private WorkflowStepRepository workflowStepRepository;

    @Mock
    private SubCategoryRepository subCategoryRepository;

    @Mock
    private StepRepository stepRepository;

    @Mock
    private SubStepRepository subStepRepository;

    @InjectMocks
    private WorkflowServiceImpl workflowService;

    private UUID subCatTreeId;
    private UUID subCatPowerId;
    private UUID stepCutPowerId;
    private UUID stepCutTreeId;
    private UUID stepTrafficId;
    private UUID stepCleanRoadId;

    private Category catTree;
    private Category catPower;
    private SubCategory subCatTree;
    private SubCategory subCatPower;
    private Step stepCutPower;
    private Step stepCutTree;
    private Step stepTraffic;
    private Step stepCleanRoad;

    @BeforeEach
    void setUp() {
        subCatTreeId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        subCatPowerId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        stepCutPowerId = UUID.randomUUID();
        stepCutTreeId = UUID.randomUUID();
        stepTrafficId = UUID.randomUUID();
        stepCleanRoadId = UUID.randomUUID();

        catTree = Category.builder().categoryId(UUID.randomUUID()).name("Cây xanh").isActive(true).build();
        catPower = Category.builder().categoryId(UUID.randomUUID()).name("Điện lực").isActive(true).build();

        subCatTree = SubCategory.builder()
                .subCategoryId(subCatTreeId)
                .category(catTree)
                .name("Cây ngã")
                .priority(Priority.HIGH)
                .defaultLevel(ManagementLevel.CITY)
                .isActive(true)
                .build();

        subCatPower = SubCategory.builder()
                .subCategoryId(subCatPowerId)
                .category(catPower)
                .name("Đứt dây điện")
                .priority(Priority.HIGH)
                .defaultLevel(ManagementLevel.THIRD_PARTY)
                .isActive(true)
                .build();

        Specialty spTree = Specialty.builder().specialtyId(UUID.randomUUID()).name("Cưa cắt cây xanh").isActive(true).build();

        stepCutPower = Step.builder()
                .stepId(stepCutPowerId)
                .subCategory(subCatPower)
                .stepName("Ngắt điện khẩn cấp")
                .duration(1)
                .build();

        stepCutTree = Step.builder()
                .stepId(stepCutTreeId)
                .subCategory(subCatTree)
                .requiredSpecialty(spTree)
                .stepName("Cưa cắt thân cây")
                .duration(3)
                .build();

        stepTraffic = Step.builder()
                .stepId(stepTrafficId)
                .subCategory(subCatTree)
                .stepName("Phân luồng giao thông")
                .duration(2)
                .build();

        stepCleanRoad = Step.builder()
                .stepId(stepCleanRoadId)
                .subCategory(subCatTree)
                .stepName("Thu gom & vệ sinh mặt đường")
                .duration(2)
                .build();
    }

    @Test
    @DisplayName("createWorkflow_multiSubCategoryFreeFormDag_savesIndependentBranchDependenciesAndSignature")
    void createWorkflow_multiSubCategoryFreeFormDag_savesIndependentBranchDependenciesAndSignature() {
        // 1 (CutPower) -> 2a (CutTree) & 2b (Traffic) in parallel; 3 (CleanRoad) depends ONLY on 2a (CutTree)
        WorkflowRequest req = WorkflowRequest.builder()
                .name("  Quy trình Cây ngã + Đứt dây điện  ")
                .description("Xử lý liên ngành an toàn")
                .isActive(true)
                .subCategoryIds(List.of(subCatPowerId, subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCutPowerId)
                                .orderIndex(1)
                                .dependsOnStepIds(List.of())
                                .build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCutTreeId)
                                .orderIndex(2)
                                .dependsOnStepIds(List.of(stepCutPowerId))
                                .build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepTrafficId)
                                .orderIndex(3)
                                .managementLevel(ManagementLevel.WARD)
                                .dependsOnStepIds(List.of(stepCutPowerId))
                                .build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCleanRoadId)
                                .orderIndex(4)
                                .dependsOnStepIds(List.of(stepCutTreeId))
                                .build()
                ))
                .build();

        String expectedSignature = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId, subCatPowerId));

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình Cây ngã + Đứt dây điện")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree, subCatPower));
        when(workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(expectedSignature))
                .thenReturn(false);
        when(stepRepository.findByStepIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(stepCutPower, stepCutTree, stepTraffic, stepCleanRoad));
        when(workflowRepository.save(any(Workflow.class))).thenAnswer(inv -> {
            Workflow w = inv.getArgument(0);
            w.setWorkflowId(UUID.randomUUID());
            return w;
        });
        when(workflowSubCategoryRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(workflowStepRepository.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<WorkflowStep> list = inv.getArgument(0);
            for (WorkflowStep ws : list) {
                if (ws.getId() == null) {
                    ws.setId(UUID.randomUUID());
                }
            }
            return new ArrayList<>(list);
        });
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of(SubStep.builder()
                        .subStepId(UUID.randomUUID())
                        .step(stepCutTree)
                        .title("Đặt rào chắn")
                        .orderIndex(1)
                        .build()));

        WorkflowResponse res = workflowService.createWorkflow(req);

        assertThat(res.getName()).isEqualTo("Quy trình Cây ngã + Đứt dây điện");
        assertThat(res.getSubCategorySignature()).isEqualTo(expectedSignature);
        assertThat(res.getSteps()).hasSize(4);

        // Step 1 defaults to subCatPower.defaultLevel = THIRD_PARTY, anchor step
        assertThat(res.getSteps().get(0).getManagementLevel()).isEqualTo(ManagementLevel.THIRD_PARTY);
        assertThat(res.getSteps().get(0).getDependsOnStepIds()).isEmpty();

        // Step 2a defaults to subCatTree.defaultLevel = CITY, has checklist sub-step
        assertThat(res.getSteps().get(1).getManagementLevel()).isEqualTo(ManagementLevel.CITY);
        assertThat(res.getSteps().get(1).getDependsOnStepIds()).containsExactly(stepCutPowerId);
        assertThat(res.getSteps().get(1).getSubSteps()).hasSize(1);

        // Step 2b overrides managementLevel = WARD
        assertThat(res.getSteps().get(2).getManagementLevel()).isEqualTo(ManagementLevel.WARD);
        assertThat(res.getSteps().get(2).getDependsOnStepIds()).containsExactly(stepCutPowerId);

        // Step 3 depends ONLY on Step 2a (CutTree), NOT on Step 2b (Traffic)
        assertThat(res.getSteps().get(3).getDependsOnStepIds()).containsExactly(stepCutTreeId);
    }

    @Test
    @DisplayName("createWorkflow_duplicateActiveSignature_throwsConflict")
    void createWorkflow_duplicateActiveSignature_throwsConflict() {
        String signature = WorkflowSignatureUtils.buildSignature(List.of(subCatPowerId, subCatTreeId));
        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình mới")
                .isActive(true)
                .subCategoryIds(List.of(subCatPowerId, subCatTreeId))
                .steps(List.of(WorkflowStepItemRequest.builder().stepId(stepCutTreeId).orderIndex(1).build()))
                .build();

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình mới")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree, subCatPower));
        when(workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(signature)).thenReturn(true);

        assertThatThrownBy(() -> workflowService.createWorkflow(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_SIGNATURE_EXISTS);

        verify(workflowRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateWorkflowStatus_activateDraftWhenAnotherActiveExists_throwsConflict")
    void updateWorkflowStatus_activateDraftWhenAnotherActiveExists_throwsConflict() {
        UUID draftId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId));
        Workflow draft = Workflow.builder()
                .workflowId(draftId)
                .name("Bản nháp cây ngã")
                .subCategorySignature(sig)
                .isActive(false)
                .build();

        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(draftId)).thenReturn(Optional.of(draft));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(draft).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowStep.builder().id(UUID.randomUUID()).workflow(draft).step(stepCutTree).orderIndex(1).build()));
        when(workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndWorkflowIdNotAndIsDeletedFalse(sig, draftId))
                .thenReturn(true);

        assertThatThrownBy(() -> workflowService.updateWorkflowStatus(
                draftId, UpdateWorkflowStatusRequest.builder().isActive(true).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_SIGNATURE_EXISTS);
    }

    @Test
    @DisplayName("updateWorkflowStatus_activateWithInactiveSubCategory_throwsSubCategoryNotFound")
    void updateWorkflowStatus_activateWithInactiveSubCategory_throwsSubCategoryNotFound() {
        UUID draftId = UUID.randomUUID();
        subCatTree.setActive(false);
        Workflow draft = Workflow.builder()
                .workflowId(draftId)
                .name("Bản nháp cây ngã")
                .subCategorySignature(subCatTreeId.toString())
                .isActive(false)
                .build();

        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(draftId)).thenReturn(Optional.of(draft));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(draft).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowStep.builder().id(UUID.randomUUID()).workflow(draft).step(stepCutTree).orderIndex(1).build()));

        assertThatThrownBy(() -> workflowService.updateWorkflowStatus(
                draftId, UpdateWorkflowStatusRequest.builder().isActive(true).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SUBCATEGORY_NOT_FOUND);
        verify(workflowRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateWorkflowStatus_activateWithSoftDeletedStep_throwsStepNotFound")
    void updateWorkflowStatus_activateWithSoftDeletedStep_throwsStepNotFound() {
        UUID draftId = UUID.randomUUID();
        stepCutTree.setDeleted(true);
        Workflow draft = Workflow.builder()
                .workflowId(draftId)
                .name("Bản nháp cây ngã")
                .subCategorySignature(subCatTreeId.toString())
                .isActive(false)
                .build();

        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(draftId)).thenReturn(Optional.of(draft));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(draft).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(draftId))
                .thenReturn(List.of(WorkflowStep.builder().id(UUID.randomUUID()).workflow(draft).step(stepCutTree).orderIndex(1).build()));

        assertThatThrownBy(() -> workflowService.updateWorkflowStatus(
                draftId, UpdateWorkflowStatusRequest.builder().isActive(true).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
        verify(workflowRepository, never()).save(any());
    }

    @Test
    @DisplayName("createWorkflow_duplicateStepId_throwsWorkflowDuplicateStep")
    void createWorkflow_duplicateStepId_throwsWorkflowDuplicateStep() {
        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình cây ngã")
                .isActive(false)
                .subCategoryIds(List.of(subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder().stepId(stepCutTreeId).orderIndex(1).build(),
                        WorkflowStepItemRequest.builder().stepId(stepCutTreeId).orderIndex(2).build()
                ))
                .build();

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình cây ngã")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree));

        assertThatThrownBy(() -> workflowService.createWorkflow(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_DUPLICATE_STEP);
    }

    @Test
    @DisplayName("createWorkflow_stepBelongsToForeignSubCategory_throwsSubCategoryMismatch")
    void createWorkflow_stepBelongsToForeignSubCategory_throwsSubCategoryMismatch() {
        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình cây ngã")
                .isActive(false)
                .subCategoryIds(List.of(subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder().stepId(stepCutPowerId).orderIndex(1).build()
                ))
                .build();

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình cây ngã")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree));
        when(stepRepository.findByStepIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(stepCutPower));

        assertThatThrownBy(() -> workflowService.createWorkflow(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_STEP_SUBCATEGORY_MISMATCH);
    }

    @Test
    @DisplayName("createWorkflow_dagCycleWithoutAnchor_throwsAnchorStepRequired")
    void createWorkflow_dagCycleWithoutAnchor_throwsAnchorStepRequired() {
        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình lỗi")
                .isActive(false)
                .subCategoryIds(List.of(subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCutTreeId).orderIndex(1).dependsOnStepIds(List.of(stepCleanRoadId)).build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCleanRoadId).orderIndex(2).dependsOnStepIds(List.of(stepCutTreeId)).build()
                ))
                .build();

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình lỗi")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree));
        when(stepRepository.findByStepIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(stepCutTree, stepCleanRoad));

        assertThatThrownBy(() -> workflowService.createWorkflow(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ANCHOR_STEP_REQUIRED);
    }

    @Test
    @DisplayName("createWorkflow_dagCycleWithAnchor_throwsStepCycleDetected")
    void createWorkflow_dagCycleWithAnchor_throwsStepCycleDetected() {
        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình chu trình")
                .isActive(false)
                .subCategoryIds(List.of(subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder()
                                .stepId(stepTrafficId).orderIndex(1).dependsOnStepIds(List.of()).build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCutTreeId).orderIndex(2).dependsOnStepIds(List.of(stepCleanRoadId)).build(),
                        WorkflowStepItemRequest.builder()
                                .stepId(stepCleanRoadId).orderIndex(3).dependsOnStepIds(List.of(stepCutTreeId)).build()
                ))
                .build();

        when(workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Quy trình chu trình")).thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree));
        when(stepRepository.findByStepIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(stepTraffic, stepCutTree, stepCleanRoad));

        assertThatThrownBy(() -> workflowService.createWorkflow(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_CYCLE_DETECTED);
    }

    @Test
    @DisplayName("suggestStepsForSubCategories_flagsPotentialDuplicatesByNormalizedStepName")
    void suggestStepsForSubCategories_flagsPotentialDuplicatesByNormalizedStepName() {
        Step dupBarrierPower = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCatPower)
                .stepName("  Đặt rào chắn   an toàn ")
                .duration(1)
                .build();
        Step dupBarrierTree = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCatTree)
                .stepName("đặt rào chắn an toàn")
                .duration(1)
                .build();

        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId, subCatPowerId));
        UUID existingWfId = UUID.randomUUID();
        Workflow existingActive = Workflow.builder()
                .workflowId(existingWfId)
                .name("Quy trình hiện tại")
                .subCategorySignature(sig)
                .isActive(true)
                .build();

        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree, subCatPower));
        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.of(existingActive));
        when(stepRepository.findBySubCategory_SubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(dupBarrierPower, dupBarrierTree, stepCutTree));
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of());

        WorkflowStepSuggestionResponse res = workflowService.suggestStepsForSubCategories(
                List.of(subCatPowerId, subCatTreeId)
        );

        assertThat(res.getSubCategorySignature()).isEqualTo(sig);
        assertThat(res.getExistingActiveWorkflowId()).isEqualTo(existingWfId);
        assertThat(res.getSuggestedSteps()).hasSize(3);
        // Sorted deterministically by subCategory.name ("Cây ngã" -> "Đứt dây điện"), then stepName
        assertThat(res.getSuggestedSteps().get(0).getStepId()).isEqualTo(stepCutTreeId);
        assertThat(res.getSuggestedSteps().get(0).isPotentialDuplicate()).isFalse();
        assertThat(res.getSuggestedSteps().get(1).getStepId()).isEqualTo(dupBarrierTree.getStepId());
        assertThat(res.getSuggestedSteps().get(1).isPotentialDuplicate()).isTrue();
        assertThat(res.getSuggestedSteps().get(2).getStepId()).isEqualTo(dupBarrierPower.getStepId());
        assertThat(res.getSuggestedSteps().get(2).isPotentialDuplicate()).isTrue();
    }

    @Test
    @DisplayName("findActiveWorkflowBySubCategoryIds_matchesRegardlessOfIdOrder")
    void findActiveWorkflowBySubCategoryIds_matchesRegardlessOfIdOrder() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId, subCatPowerId));
        Workflow activeWf = Workflow.builder()
                .workflowId(wfId)
                .name("Quy trình liên ngành")
                .subCategorySignature(sig)
                .isActive(true)
                .build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.of(activeWf));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(
                        WorkflowSubCategory.builder().workflow(activeWf).subCategory(subCatTree).build(),
                        WorkflowSubCategory.builder().workflow(activeWf).subCategory(subCatPower).build()
                ));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId)).thenReturn(List.of());

        WorkflowResponse res = workflowService.findActiveWorkflowBySubCategoryIds(
                List.of(subCatPowerId, subCatTreeId)
        );

        assertThat(res.getWorkflowId()).isEqualTo(wfId);
        assertThat(res.getSubCategories()).hasSize(2);
    }

    @Test
    @DisplayName("findActiveWorkflowBySubCategoryIds_parentCategorySoftDeleted_throwsWorkflowNotFound")
    void findActiveWorkflowBySubCategoryIds_parentCategorySoftDeleted_throwsWorkflowNotFound() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId));
        catTree.setDeleted(true);
        Workflow activeWf = Workflow.builder()
                .workflowId(wfId)
                .name("Quy trình cây ngã")
                .subCategorySignature(sig)
                .isActive(true)
                .build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.of(activeWf));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(activeWf).subCategory(subCatTree).build()));

        assertThatThrownBy(() -> workflowService.findActiveWorkflowBySubCategoryIds(List.of(subCatTreeId)))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    @DisplayName("findActiveWorkflowBySubCategoryIds_subCategoryInactive_throwsWorkflowNotFound")
    void findActiveWorkflowBySubCategoryIds_subCategoryInactive_throwsWorkflowNotFound() {
        UUID wfId = UUID.randomUUID();
        String sig = WorkflowSignatureUtils.buildSignature(List.of(subCatTreeId));
        subCatTree.setActive(false);
        Workflow activeWf = Workflow.builder()
                .workflowId(wfId)
                .name("Quy trình cây ngã")
                .subCategorySignature(sig)
                .isActive(true)
                .build();

        when(workflowRepository.findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(sig))
                .thenReturn(Optional.of(activeWf));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(activeWf).subCategory(subCatTree).build()));

        assertThatThrownBy(() -> workflowService.findActiveWorkflowBySubCategoryIds(List.of(subCatTreeId)))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND);
    }

    @Test
    @DisplayName("deleteWorkflow_existing_marksInactiveAndSoftDeleted")
    void deleteWorkflow_existing_marksInactiveAndSoftDeleted() {
        UUID wfId = UUID.randomUUID();
        Workflow wf = Workflow.builder().workflowId(wfId).name("WF").subCategorySignature("sig").isActive(true).build();
        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(wfId)).thenReturn(Optional.of(wf));

        workflowService.deleteWorkflow(wfId);

        assertThat(wf.isActive()).isFalse();
        assertThat(wf.isDeleted()).isTrue();
        assertThat(wf.getDeletedAt()).isNotNull();
        verify(workflowRepository).save(wf);
    }

    @Test
    @DisplayName("updateWorkflow_onlyStepsChanged_refreshesUpdatedAtAndFlushesTwoPhases")
    void updateWorkflow_onlyStepsChanged_refreshesUpdatedAtAndFlushesTwoPhases() {
        UUID wfId = UUID.randomUUID();
        LocalDateTime oldTimestamp = LocalDateTime.of(2025, 1, 1, 0, 0);
        Workflow existing = Workflow.builder()
                .workflowId(wfId)
                .name("Quy trình cây ngã")
                .description("Mô tả cũ")
                .subCategorySignature(subCatTreeId.toString())
                .isActive(true)
                .build();
        existing.setUpdatedAt(oldTimestamp);

        WorkflowRequest req = WorkflowRequest.builder()
                .name("Quy trình cây ngã")
                .description("Mô tả cũ")
                .isActive(true)
                .subCategoryIds(List.of(subCatTreeId))
                .steps(List.of(
                        WorkflowStepItemRequest.builder().stepId(stepCutTreeId).orderIndex(1).build(),
                        WorkflowStepItemRequest.builder().stepId(stepCleanRoadId).orderIndex(2)
                                .dependsOnStepIds(List.of(stepCutTreeId)).build()
                ))
                .build();

        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(wfId)).thenReturn(Optional.of(existing));
        when(workflowRepository.existsByNameIgnoreCaseAndWorkflowIdNotAndIsDeletedFalse("Quy trình cây ngã", wfId))
                .thenReturn(false);
        when(subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(subCatTree));
        when(workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndWorkflowIdNotAndIsDeletedFalse(
                subCatTreeId.toString(), wfId)).thenReturn(false);
        when(stepRepository.findByStepIdInAndIsDeletedFalse(anyCollection()))
                .thenReturn(List.of(stepCutTree, stepCleanRoad));
        when(workflowRepository.save(existing)).thenReturn(existing);
        when(workflowSubCategoryRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(workflowStepRepository.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<WorkflowStep> list = inv.getArgument(0);
            for (WorkflowStep ws : list) {
                if (ws.getId() == null) {
                    ws.setId(UUID.randomUUID());
                }
            }
            return new ArrayList<>(list);
        });
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of());

        WorkflowResponse res = workflowService.updateWorkflow(wfId, req);

        assertThat(existing.getUpdatedAt()).isAfter(oldTimestamp);
        assertThat(res.getUpdatedAt()).isAfter(oldTimestamp);
        verify(workflowStepRepository, times(2)).saveAllAndFlush(any());
    }

    @Test
    @DisplayName("getWorkflowById_equalOrderIndexDependencies_sortedDeterministicallyByStepId")
    void getWorkflowById_equalOrderIndexDependencies_sortedDeterministicallyByStepId() {
        UUID wfId = UUID.randomUUID();
        UUID smallerStepId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID largerStepId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Step smallerStep = Step.builder().stepId(smallerStepId).subCategory(subCatTree).stepName("Step 1").duration(1).build();
        Step largerStep = Step.builder().stepId(largerStepId).subCategory(subCatTree).stepName("Step 2").duration(1).build();

        Workflow wf = Workflow.builder().workflowId(wfId).name("WF").subCategorySignature(subCatTreeId.toString()).isActive(true).build();
        WorkflowStep wsSmall = WorkflowStep.builder().id(UUID.randomUUID()).workflow(wf).step(smallerStep).orderIndex(1).build();
        WorkflowStep wsLarge = WorkflowStep.builder().id(UUID.randomUUID()).workflow(wf).step(largerStep).orderIndex(1).build();
        Set<WorkflowStep> reverseInsertionDeps = new LinkedHashSet<>();
        reverseInsertionDeps.add(wsLarge);
        reverseInsertionDeps.add(wsSmall);
        WorkflowStep wsFinal = WorkflowStep.builder()
                .id(UUID.randomUUID())
                .workflow(wf)
                .step(stepCleanRoad)
                .orderIndex(2)
                .dependsOn(reverseInsertionDeps)
                .build();

        when(workflowRepository.findByWorkflowIdAndIsDeletedFalse(wfId)).thenReturn(Optional.of(wf));
        when(workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(wfId))
                .thenReturn(List.of(WorkflowSubCategory.builder().workflow(wf).subCategory(subCatTree).build()));
        when(workflowStepRepository.findWithStepDetailsByWorkflowId(wfId))
                .thenReturn(List.of(wsSmall, wsLarge, wsFinal));
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of());

        WorkflowResponse res = workflowService.getWorkflowById(wfId);

        WorkflowResponse.WorkflowStepResponse finalStepResp = res.getSteps().get(2);
        assertThat(finalStepResp.getDependsOnStepIds()).containsExactly(smallerStepId, largerStepId);
    }

    @Test
    @DisplayName("workflowRequest_moreThan27SubCategoryIds_failsBeanValidation")
    void workflowRequest_moreThan27SubCategoryIds_failsBeanValidation() {
        List<UUID> twentyEightIds = new ArrayList<>();
        for (int i = 0; i < 28; i++) {
            twentyEightIds.add(UUID.randomUUID());
        }
        WorkflowRequest invalidReq = WorkflowRequest.builder()
                .name("Quá giới hạn")
                .subCategoryIds(twentyEightIds)
                .steps(List.of(WorkflowStepItemRequest.builder().stepId(stepCutTreeId).orderIndex(1).build()))
                .build();

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            Set<ConstraintViolation<WorkflowRequest>> violations = validator.validate(invalidReq);
            assertThat(violations)
                    .anyMatch(v -> "subCategoryIds".equals(v.getPropertyPath().toString()));
        }
    }
}
