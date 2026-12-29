package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.request.UpdateWorkflowStatusRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest.WorkflowStepItemRequest;
import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.model.dto.response.WorkflowResponse;
import com.cityfix.backend.model.dto.response.WorkflowResponse.SubCategorySummaryResponse;
import com.cityfix.backend.model.dto.response.WorkflowResponse.WorkflowStepResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse.SuggestedStepItemResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.SubStep;
import com.cityfix.backend.model.entity.Workflow;
import com.cityfix.backend.model.entity.WorkflowStep;
import com.cityfix.backend.model.entity.WorkflowSubCategory;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.repository.WorkflowRepository;
import com.cityfix.backend.repository.WorkflowStepRepository;
import com.cityfix.backend.repository.WorkflowSubCategoryRepository;
import com.cityfix.backend.service.WorkflowService;
import com.cityfix.backend.util.StepDagValidator;
import com.cityfix.backend.util.WorkflowSignatureUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class WorkflowServiceImpl implements WorkflowService {

    private final WorkflowRepository workflowRepository;
    private final WorkflowSubCategoryRepository workflowSubCategoryRepository;
    private final WorkflowStepRepository workflowStepRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final StepRepository stepRepository;
    private final SubStepRepository subStepRepository;

    @Override
    @Transactional
    public WorkflowResponse createWorkflow(WorkflowRequest request) {
        String normalizedName = normalizeName(request.getName());
        if (workflowRepository.existsByNameIgnoreCaseAndIsDeletedFalse(normalizedName)) {
            throw new AppException(ErrorCode.WORKFLOW_NAME_EXISTS);
        }

        List<SubCategory> subCategories = resolveAndValidateActiveSubCategories(request.getSubCategoryIds());
        Set<UUID> allowedSubCategoryIds = subCategories.stream()
                .map(SubCategory::getSubCategoryId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        String signature = WorkflowSignatureUtils.buildSignature(allowedSubCategoryIds);

        boolean active = request.getIsActive() == null || request.getIsActive();
        if (active && workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(signature)) {
            throw new AppException(ErrorCode.WORKFLOW_SIGNATURE_EXISTS);
        }

        ValidatedWorkflowSteps validatedSteps = validateWorkflowStepsAndDag(request.getSteps(), allowedSubCategoryIds);

        Workflow workflow = Workflow.builder()
                .name(normalizedName)
                .description(request.getDescription() != null ? request.getDescription().trim() : null)
                .subCategorySignature(signature)
                .isActive(active)
                .build();
        Workflow savedWorkflow = workflowRepository.save(workflow);

        List<WorkflowSubCategory> savedSubCategoryMappings = persistWorkflowSubCategories(savedWorkflow, subCategories);
        List<WorkflowStep> savedWorkflowSteps = persistWorkflowStepsWithDag(savedWorkflow, validatedSteps);

        Map<UUID, List<SubStepResponse>> subStepsByStepId = loadSubStepsByStepIds(validatedSteps.stepById().keySet());
        return buildWorkflowResponse(savedWorkflow, savedSubCategoryMappings, savedWorkflowSteps, subStepsByStepId);
    }

    @Override
    @Transactional
    public WorkflowResponse updateWorkflow(UUID id, WorkflowRequest request) {
        Workflow workflow = workflowRepository.findByWorkflowIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.WORKFLOW_NOT_FOUND));

        String normalizedName = normalizeName(request.getName());
        if (workflowRepository.existsByNameIgnoreCaseAndWorkflowIdNotAndIsDeletedFalse(normalizedName, id)) {
            throw new AppException(ErrorCode.WORKFLOW_NAME_EXISTS);
        }

        List<SubCategory> subCategories = resolveAndValidateActiveSubCategories(request.getSubCategoryIds());
        Set<UUID> allowedSubCategoryIds = subCategories.stream()
                .map(SubCategory::getSubCategoryId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        String signature = WorkflowSignatureUtils.buildSignature(allowedSubCategoryIds);

        boolean active = request.getIsActive() != null ? request.getIsActive() : workflow.isActive();
        if (active && workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndWorkflowIdNotAndIsDeletedFalse(signature, id)) {
            throw new AppException(ErrorCode.WORKFLOW_SIGNATURE_EXISTS);
        }

        ValidatedWorkflowSteps validatedSteps = validateWorkflowStepsAndDag(request.getSteps(), allowedSubCategoryIds);

        workflow.setName(normalizedName);
        workflow.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);
        workflow.setSubCategorySignature(signature);
        workflow.setActive(active);
        workflow.setUpdatedAt(LocalDateTime.now());
        Workflow savedWorkflow = workflowRepository.save(workflow);

        workflowStepRepository.deleteDependenciesByWorkflowId(id);
        workflowStepRepository.deleteByWorkflowWorkflowId(id);
        workflowSubCategoryRepository.deleteByWorkflowWorkflowId(id);
        workflowStepRepository.flush();

        List<WorkflowSubCategory> savedSubCategoryMappings = persistWorkflowSubCategories(savedWorkflow, subCategories);
        List<WorkflowStep> savedWorkflowSteps = persistWorkflowStepsWithDag(savedWorkflow, validatedSteps);

        Map<UUID, List<SubStepResponse>> subStepsByStepId = loadSubStepsByStepIds(validatedSteps.stepById().keySet());
        return buildWorkflowResponse(savedWorkflow, savedSubCategoryMappings, savedWorkflowSteps, subStepsByStepId);
    }

    @Override
    @Transactional
    public WorkflowResponse updateWorkflowStatus(UUID id, UpdateWorkflowStatusRequest request) {
        Workflow workflow = workflowRepository.findByWorkflowIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.WORKFLOW_NOT_FOUND));

        if (request == null || request.getIsActive() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Trạng thái kích hoạt (isActive) không được để trống");
        }

        boolean targetActive = request.getIsActive();
        List<WorkflowSubCategory> subCatMappings = workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(id);
        List<WorkflowStep> workflowSteps = workflowStepRepository.findWithStepDetailsByWorkflowId(id);
        List<WorkflowSubCategory> safeSubCatMappings = subCatMappings != null ? subCatMappings : Collections.emptyList();
        List<WorkflowStep> safeWorkflowSteps = workflowSteps != null ? workflowSteps : Collections.emptyList();

        if (targetActive) {
            validateWorkflowIntegrityForActivation(safeSubCatMappings, safeWorkflowSteps);
            if (!workflow.isActive()
                    && workflowRepository.existsBySubCategorySignatureAndIsActiveTrueAndWorkflowIdNotAndIsDeletedFalse(
                            workflow.getSubCategorySignature(), id)) {
                throw new AppException(ErrorCode.WORKFLOW_SIGNATURE_EXISTS);
            }
        }

        workflow.setActive(targetActive);
        workflow.setUpdatedAt(LocalDateTime.now());
        Workflow saved = workflowRepository.save(workflow);
        return buildWorkflowResponseFromLoaded(saved, safeSubCatMappings, safeWorkflowSteps);
    }

    @Override
    @Transactional
    public void deleteWorkflow(UUID id) {
        Workflow workflow = workflowRepository.findByWorkflowIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.WORKFLOW_NOT_FOUND));

        workflow.setActive(false);
        workflow.setDeleted(true);
        workflow.setDeletedAt(LocalDateTime.now());
        workflowRepository.save(workflow);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowResponse getWorkflowById(UUID id) {
        Workflow workflow = workflowRepository.findByWorkflowIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.WORKFLOW_NOT_FOUND));
        return loadFullWorkflowResponse(workflow);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowResponse> getAllWorkflows(boolean activeOnly, String search) {
        List<Workflow> workflows = activeOnly
                ? workflowRepository.findByIsActiveTrueAndIsDeletedFalseOrderByUpdatedAtDesc()
                : workflowRepository.findByIsDeletedFalseOrderByUpdatedAtDesc();

        if (search != null && !search.isBlank()) {
            String keyword = search.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            workflows = workflows.stream()
                    .filter(w -> w.getName() != null && w.getName().toLowerCase(Locale.ROOT).contains(keyword))
                    .toList();
        }

        if (workflows.isEmpty()) {
            return Collections.emptyList();
        }

        List<UUID> workflowIds = workflows.stream()
                .map(Workflow::getWorkflowId)
                .filter(Objects::nonNull)
                .toList();

        Map<UUID, List<WorkflowSubCategory>> subCatsByWorkflowId = new HashMap<>();
        List<WorkflowSubCategory> allSubCatMappings = workflowSubCategoryRepository.findWithSubCategoryByWorkflowIdIn(workflowIds);
        if (allSubCatMappings != null) {
            for (WorkflowSubCategory wsc : allSubCatMappings) {
                if (wsc != null && wsc.getWorkflow() != null && wsc.getWorkflow().getWorkflowId() != null) {
                    subCatsByWorkflowId.computeIfAbsent(wsc.getWorkflow().getWorkflowId(), k -> new ArrayList<>())
                            .add(wsc);
                }
            }
        }

        Map<UUID, List<WorkflowStep>> stepsByWorkflowId = new HashMap<>();
        Set<UUID> allStepIds = new LinkedHashSet<>();
        List<WorkflowStep> allWorkflowSteps = workflowStepRepository.findWithStepDetailsByWorkflowIdIn(workflowIds);
        if (allWorkflowSteps != null) {
            for (WorkflowStep ws : allWorkflowSteps) {
                if (ws != null && ws.getWorkflow() != null && ws.getWorkflow().getWorkflowId() != null) {
                    stepsByWorkflowId.computeIfAbsent(ws.getWorkflow().getWorkflowId(), k -> new ArrayList<>())
                            .add(ws);
                    if (ws.getStep() != null && ws.getStep().getStepId() != null) {
                        allStepIds.add(ws.getStep().getStepId());
                    }
                }
            }
        }

        Map<UUID, List<SubStepResponse>> subStepsByStepId = loadSubStepsByStepIds(allStepIds);

        return workflows.stream()
                .map(w -> buildWorkflowResponse(
                        w,
                        subCatsByWorkflowId.getOrDefault(w.getWorkflowId(), Collections.emptyList()),
                        stepsByWorkflowId.getOrDefault(w.getWorkflowId(), Collections.emptyList()),
                        subStepsByStepId
                ))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowResponse findActiveWorkflowBySubCategoryIds(Collection<UUID> subCategoryIds) {
        String signature = WorkflowSignatureUtils.buildSignature(subCategoryIds);
        Workflow workflow = workflowRepository
                .findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(signature)
                .orElseThrow(() -> new AppException(ErrorCode.WORKFLOW_NOT_FOUND));

        UUID workflowId = workflow.getWorkflowId();
        List<WorkflowSubCategory> subCatMappings = workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(workflowId);
        List<WorkflowSubCategory> safeSubCatMappings = subCatMappings != null ? subCatMappings : Collections.emptyList();
        if (!hasAllActiveSubCategoriesAndCategories(safeSubCatMappings)) {
            throw new AppException(ErrorCode.WORKFLOW_NOT_FOUND);
        }

        List<WorkflowStep> workflowSteps = workflowStepRepository.findWithStepDetailsByWorkflowId(workflowId);
        return buildWorkflowResponseFromLoaded(
                workflow,
                safeSubCatMappings,
                workflowSteps != null ? workflowSteps : Collections.emptyList()
        );
    }

    private boolean hasAllActiveSubCategoriesAndCategories(List<WorkflowSubCategory> subCatMappings) {
        if (subCatMappings == null || subCatMappings.isEmpty()) {
            return false;
        }
        for (WorkflowSubCategory wsc : subCatMappings) {
            SubCategory sc = wsc != null ? wsc.getSubCategory() : null;
            if (sc == null || sc.isDeleted() || !sc.isActive()) {
                return false;
            }
            Category category = sc.getCategory();
            if (category != null && (category.isDeleted() || !category.isActive())) {
                return false;
            }
        }
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowStepSuggestionResponse suggestStepsForSubCategories(List<UUID> subCategoryIds) {
        List<SubCategory> subCategories = resolveAndValidateActiveSubCategories(subCategoryIds);
        Set<UUID> distinctIds = subCategories.stream()
                .map(SubCategory::getSubCategoryId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        String signature = WorkflowSignatureUtils.buildSignature(distinctIds);

        Optional<Workflow> existingActiveOpt = workflowRepository
                .findBySubCategorySignatureAndIsActiveTrueAndIsDeletedFalse(signature);

        List<Step> rawSteps = stepRepository.findBySubCategory_SubCategoryIdInAndIsDeletedFalse(distinctIds);
        List<Step> validSteps = (rawSteps == null ? Collections.<Step>emptyList() : rawSteps).stream()
                .filter(s -> s != null && !s.isDeleted())
                .sorted(Comparator
                        .comparing((Step s) -> s.getSubCategory() != null ? s.getSubCategory().getName() : null,
                                Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(Step::getStepName, Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(Step::getStepId, Comparator.nullsLast(UUID::compareTo)))
                .toList();

        Map<String, Long> normalizedNameCounts = validSteps.stream()
                .map(s -> normalizeStepKey(s.getStepName()))
                .filter(k -> !k.isEmpty())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

        Set<UUID> stepIds = validSteps.stream()
                .map(Step::getStepId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, List<SubStepResponse>> subStepsByStepId = loadSubStepsByStepIds(stepIds);

        List<SuggestedStepItemResponse> suggestedItems = validSteps.stream()
                .map(step -> {
                    SubCategory sc = step.getSubCategory();
                    Specialty sp = resolveActiveSpecialty(step.getRequiredSpecialty());
                    String normKey = normalizeStepKey(step.getStepName());
                    boolean potentialDuplicate = !normKey.isEmpty() && normalizedNameCounts.getOrDefault(normKey, 0L) > 1L;
                    return SuggestedStepItemResponse.builder()
                            .stepId(step.getStepId())
                            .stepName(step.getStepName())
                            .description(step.getDescription())
                            .duration(step.getDuration())
                            .subCategoryId(sc != null ? sc.getSubCategoryId() : null)
                            .subCategoryName(sc != null ? sc.getName() : null)
                            .defaultLevel(sc != null && sc.getDefaultLevel() != null ? sc.getDefaultLevel() : ManagementLevel.WARD)
                            .requiredSpecialtyId(sp != null ? sp.getSpecialtyId() : null)
                            .requiredSpecialtyName(sp != null ? sp.getName() : null)
                            .isPDF(Boolean.TRUE.equals(step.getIsPDF()))
                            .isImage(Boolean.TRUE.equals(step.getIsImage()))
                            .potentialDuplicate(potentialDuplicate)
                            .subSteps(subStepsByStepId.getOrDefault(step.getStepId(), Collections.emptyList()))
                            .build();
                })
                .toList();

        return WorkflowStepSuggestionResponse.builder()
                .subCategorySignature(signature)
                .existingActiveWorkflowId(existingActiveOpt.map(Workflow::getWorkflowId).orElse(null))
                .existingActiveWorkflowName(existingActiveOpt.map(Workflow::getName).orElse(null))
                .suggestedSteps(suggestedItems)
                .build();
    }

    private List<SubCategory> resolveAndValidateActiveSubCategories(Collection<UUID> subCategoryIds) {
        if (subCategoryIds == null || subCategoryIds.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Danh sách sự cố phụ không được để trống");
        }
        Set<UUID> distinctIds = new LinkedHashSet<>();
        for (UUID id : subCategoryIds) {
            if (id == null) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "Mã sự cố phụ không được null");
            }
            distinctIds.add(id);
        }

        List<SubCategory> found = subCategoryRepository.findBySubCategoryIdInAndIsDeletedFalse(distinctIds);
        List<SubCategory> activeSubCategories = (found == null ? Collections.<SubCategory>emptyList() : found).stream()
                .filter(sc -> sc != null && !sc.isDeleted() && sc.isActive()
                        && (sc.getCategory() == null || (!sc.getCategory().isDeleted() && sc.getCategory().isActive())))
                .toList();

        if (activeSubCategories.size() != distinctIds.size()) {
            throw new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND);
        }
        return activeSubCategories;
    }

    private ValidatedWorkflowSteps validateWorkflowStepsAndDag(
            List<WorkflowStepItemRequest> stepItems,
            Set<UUID> allowedSubCategoryIds) {
        if (stepItems == null || stepItems.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Danh sách bước xử lý không được để trống");
        }

        Set<UUID> distinctStepIds = new LinkedHashSet<>();
        Map<UUID, Set<UUID>> adjacencyMap = new LinkedHashMap<>();

        for (WorkflowStepItemRequest item : stepItems) {
            if (item == null || item.getStepId() == null) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "Mã bước xử lý không được để trống");
            }
            if (!distinctStepIds.add(item.getStepId())) {
                throw new AppException(ErrorCode.WORKFLOW_DUPLICATE_STEP);
            }
            if (item.getOrderIndex() != null && item.getOrderIndex() < 1) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "orderIndex phải từ 1 trở lên");
            }

            Set<UUID> deps = new LinkedHashSet<>();
            if (item.getDependsOnStepIds() != null) {
                for (UUID depId : item.getDependsOnStepIds()) {
                    if (depId == null) {
                        throw new AppException(ErrorCode.VALIDATION_ERROR, "Mã bước tiên quyết không được null");
                    }
                    deps.add(depId);
                }
            }
            adjacencyMap.put(item.getStepId(), deps);
        }

        List<Step> foundSteps = stepRepository.findByStepIdInAndIsDeletedFalse(distinctStepIds);
        Map<UUID, Step> stepById = (foundSteps == null ? Collections.<Step>emptyList() : foundSteps).stream()
                .filter(s -> s != null && !s.isDeleted() && s.getStepId() != null)
                .collect(Collectors.toMap(Step::getStepId, Function.identity(), (a, b) -> a));

        if (stepById.size() != distinctStepIds.size()) {
            throw new AppException(ErrorCode.STEP_NOT_FOUND);
        }

        for (Step step : stepById.values()) {
            UUID stepSubCatId = step.getSubCategory() != null ? step.getSubCategory().getSubCategoryId() : null;
            if (stepSubCatId == null || !allowedSubCategoryIds.contains(stepSubCatId)) {
                throw new AppException(ErrorCode.WORKFLOW_STEP_SUBCATEGORY_MISMATCH);
            }
        }

        StepDagValidator.validateDag(distinctStepIds, adjacencyMap);

        return new ValidatedWorkflowSteps(stepItems, stepById, adjacencyMap);
    }

    private List<WorkflowSubCategory> persistWorkflowSubCategories(Workflow workflow, List<SubCategory> subCategories) {
        List<WorkflowSubCategory> entities = subCategories.stream()
                .map(sc -> WorkflowSubCategory.builder()
                        .workflow(workflow)
                        .subCategory(sc)
                        .build())
                .toList();
        return workflowSubCategoryRepository.saveAll(entities);
    }

    private List<WorkflowStep> persistWorkflowStepsWithDag(Workflow workflow, ValidatedWorkflowSteps validated) {
        List<WorkflowStepItemRequest> items = validated.items();
        List<WorkflowStep> phase1Entities = new ArrayList<>(items.size());

        for (int i = 0; i < items.size(); i++) {
            WorkflowStepItemRequest item = items.get(i);
            Step step = validated.stepById().get(item.getStepId());
            int orderIndex = item.getOrderIndex() != null ? item.getOrderIndex() : (i + 1);
            ManagementLevel level = item.getManagementLevel() != null
                    ? item.getManagementLevel()
                    : resolveDefaultLevelForStep(step);

            phase1Entities.add(WorkflowStep.builder()
                    .workflow(workflow)
                    .step(step)
                    .orderIndex(orderIndex)
                    .managementLevel(level)
                    .dependsOn(new LinkedHashSet<>())
                    .build());
        }

        List<WorkflowStep> savedSteps = workflowStepRepository.saveAllAndFlush(phase1Entities);

        Map<UUID, WorkflowStep> workflowStepByMasterStepId = new HashMap<>();
        for (WorkflowStep ws : savedSteps) {
            if (ws.getStep() != null && ws.getStep().getStepId() != null) {
                workflowStepByMasterStepId.put(ws.getStep().getStepId(), ws);
            }
        }

        boolean hasAnyDependencies = false;
        for (WorkflowStep ws : savedSteps) {
            UUID masterStepId = ws.getStep() != null ? ws.getStep().getStepId() : null;
            Set<UUID> depMasterIds = masterStepId != null
                    ? validated.adjacencyMap().getOrDefault(masterStepId, Collections.emptySet())
                    : Collections.emptySet();
            if (!depMasterIds.isEmpty()) {
                Set<WorkflowStep> targetDependsOn = ws.getDependsOn();
                if (targetDependsOn == null) {
                    targetDependsOn = new LinkedHashSet<>();
                    ws.setDependsOn(targetDependsOn);
                } else {
                    targetDependsOn.clear();
                }
                for (UUID depMasterId : depMasterIds) {
                    WorkflowStep depWs = workflowStepByMasterStepId.get(depMasterId);
                    if (depWs != null) {
                        targetDependsOn.add(depWs);
                    }
                }
                hasAnyDependencies = true;
            }
        }

        if (hasAnyDependencies) {
            savedSteps = workflowStepRepository.saveAllAndFlush(savedSteps);
        }
        return savedSteps;
    }

    private void validateWorkflowIntegrityForActivation(
            List<WorkflowSubCategory> subCatMappings,
            List<WorkflowStep> workflowSteps) {
        if (subCatMappings == null || subCatMappings.isEmpty()) {
            throw new AppException(
                    ErrorCode.SUBCATEGORY_NOT_FOUND,
                    "Không thể kích hoạt quy trình mẫu: quy trình không có sự cố phụ hợp lệ"
            );
        }

        Set<UUID> allowedSubCategoryIds = new LinkedHashSet<>();
        for (WorkflowSubCategory wsc : subCatMappings) {
            SubCategory sc = wsc != null ? wsc.getSubCategory() : null;
            if (sc == null || sc.isDeleted() || !sc.isActive()
                    || (sc.getCategory() != null && (sc.getCategory().isDeleted() || !sc.getCategory().isActive()))) {
                throw new AppException(
                        ErrorCode.SUBCATEGORY_NOT_FOUND,
                        "Không thể kích hoạt quy trình mẫu: có sự cố phụ đã bị xóa hoặc ngừng hoạt động"
                );
            }
            if (sc.getSubCategoryId() != null) {
                allowedSubCategoryIds.add(sc.getSubCategoryId());
            }
        }

        if (workflowSteps == null || workflowSteps.isEmpty()) {
            throw new AppException(
                    ErrorCode.STEP_NOT_FOUND,
                    "Không thể kích hoạt quy trình mẫu: quy trình không có bước xử lý hợp lệ"
            );
        }

        Set<UUID> stepIds = new LinkedHashSet<>();
        Map<UUID, Set<UUID>> adjacencyMap = new LinkedHashMap<>();

        for (WorkflowStep ws : workflowSteps) {
            Step step = ws != null ? ws.getStep() : null;
            if (step == null || step.isDeleted() || step.getStepId() == null) {
                throw new AppException(
                        ErrorCode.STEP_NOT_FOUND,
                        "Không thể kích hoạt quy trình mẫu: có bước xử lý đã bị xóa"
                );
            }
            UUID stepSubCatId = step.getSubCategory() != null ? step.getSubCategory().getSubCategoryId() : null;
            if (stepSubCatId == null || !allowedSubCategoryIds.contains(stepSubCatId)) {
                throw new AppException(ErrorCode.WORKFLOW_STEP_SUBCATEGORY_MISMATCH);
            }
            if (!stepIds.add(step.getStepId())) {
                throw new AppException(ErrorCode.WORKFLOW_DUPLICATE_STEP);
            }

            Set<UUID> depStepIds = new LinkedHashSet<>();
            if (ws.getDependsOn() != null) {
                for (WorkflowStep dep : ws.getDependsOn()) {
                    Step depStep = dep != null ? dep.getStep() : null;
                    if (depStep == null || depStep.isDeleted() || depStep.getStepId() == null) {
                        throw new AppException(
                                ErrorCode.STEP_NOT_FOUND,
                                "Không thể kích hoạt quy trình mẫu: có bước tiên quyết đã bị xóa"
                        );
                    }
                    depStepIds.add(depStep.getStepId());
                }
            }
            adjacencyMap.put(step.getStepId(), depStepIds);
        }

        StepDagValidator.validateDag(stepIds, adjacencyMap);
    }

    private WorkflowResponse loadFullWorkflowResponse(Workflow workflow) {
        UUID workflowId = workflow.getWorkflowId();
        List<WorkflowSubCategory> subCatMappings = workflowSubCategoryRepository.findWithSubCategoryByWorkflowId(workflowId);
        List<WorkflowStep> workflowSteps = workflowStepRepository.findWithStepDetailsByWorkflowId(workflowId);
        return buildWorkflowResponseFromLoaded(
                workflow,
                subCatMappings != null ? subCatMappings : Collections.emptyList(),
                workflowSteps != null ? workflowSteps : Collections.emptyList()
        );
    }

    private WorkflowResponse buildWorkflowResponseFromLoaded(
            Workflow workflow,
            List<WorkflowSubCategory> subCatMappings,
            List<WorkflowStep> workflowSteps) {
        Set<UUID> stepIds = (workflowSteps == null ? Collections.<WorkflowStep>emptyList() : workflowSteps).stream()
                .filter(ws -> ws != null && ws.getStep() != null && ws.getStep().getStepId() != null)
                .map(ws -> ws.getStep().getStepId())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, List<SubStepResponse>> subStepsByStepId = loadSubStepsByStepIds(stepIds);

        return buildWorkflowResponse(
                workflow,
                subCatMappings != null ? subCatMappings : Collections.emptyList(),
                workflowSteps != null ? workflowSteps : Collections.emptyList(),
                subStepsByStepId
        );
    }

    private WorkflowResponse buildWorkflowResponse(
            Workflow workflow,
            List<WorkflowSubCategory> subCatMappings,
            List<WorkflowStep> workflowSteps,
            Map<UUID, List<SubStepResponse>> subStepsByStepId) {

        List<SubCategorySummaryResponse> subCatResponses = (subCatMappings == null ? Collections.<WorkflowSubCategory>emptyList() : subCatMappings)
                .stream()
                .filter(wsc -> wsc != null && wsc.getSubCategory() != null)
                .map(wsc -> {
                    SubCategory sc = wsc.getSubCategory();
                    Category cat = sc.getCategory();
                    return SubCategorySummaryResponse.builder()
                            .subCategoryId(sc.getSubCategoryId())
                            .name(sc.getName())
                            .categoryId(cat != null ? cat.getCategoryId() : null)
                            .categoryName(cat != null ? cat.getName() : null)
                            .defaultLevel(sc.getDefaultLevel() != null ? sc.getDefaultLevel() : ManagementLevel.WARD)
                            .build();
                })
                .sorted(Comparator.comparing(SubCategorySummaryResponse::getName, Comparator.nullsLast(String::compareToIgnoreCase)))
                .toList();

        List<WorkflowStepResponse> stepResponses = (workflowSteps == null ? Collections.<WorkflowStep>emptyList() : workflowSteps)
                .stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(WorkflowStep::getOrderIndex, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(WorkflowStep::getCreatedAt, Comparator.nullsLast(LocalDateTime::compareTo)))
                .map(ws -> {
                    Step step = ws.getStep();
                    SubCategory sc = step != null ? step.getSubCategory() : null;
                    Specialty sp = step != null ? resolveActiveSpecialty(step.getRequiredSpecialty()) : null;

                    List<WorkflowStep> sortedDeps = (ws.getDependsOn() == null ? Collections.<WorkflowStep>emptySet() : ws.getDependsOn())
                            .stream()
                            .filter(Objects::nonNull)
                            .sorted(Comparator
                                    .comparing(WorkflowStep::getOrderIndex, Comparator.nullsLast(Integer::compareTo))
                                    .thenComparing(dep -> dep.getStep() != null ? dep.getStep().getStepId() : null,
                                            Comparator.nullsLast(UUID::compareTo))
                                    .thenComparing(WorkflowStep::getId, Comparator.nullsLast(UUID::compareTo)))
                            .toList();

                    List<UUID> dependsOnStepIds = sortedDeps.stream()
                            .map(WorkflowStep::getStep)
                            .filter(Objects::nonNull)
                            .map(Step::getStepId)
                            .filter(Objects::nonNull)
                            .toList();

                    List<UUID> dependsOnWorkflowStepIds = sortedDeps.stream()
                            .map(WorkflowStep::getId)
                            .filter(Objects::nonNull)
                            .toList();

                    UUID masterStepId = step != null ? step.getStepId() : null;
                    return WorkflowStepResponse.builder()
                            .id(ws.getId())
                            .stepId(masterStepId)
                            .stepName(step != null ? step.getStepName() : null)
                            .description(step != null ? step.getDescription() : null)
                            .duration(step != null ? step.getDuration() : null)
                            .subCategoryId(sc != null ? sc.getSubCategoryId() : null)
                            .subCategoryName(sc != null ? sc.getName() : null)
                            .requiredSpecialtyId(sp != null ? sp.getSpecialtyId() : null)
                            .requiredSpecialtyName(sp != null ? sp.getName() : null)
                            .isPDF(step != null && Boolean.TRUE.equals(step.getIsPDF()))
                            .isImage(step != null && Boolean.TRUE.equals(step.getIsImage()))
                            .orderIndex(ws.getOrderIndex())
                            .managementLevel(ws.getManagementLevel() != null ? ws.getManagementLevel() : ManagementLevel.WARD)
                            .dependsOnStepIds(dependsOnStepIds)
                            .dependsOnWorkflowStepIds(dependsOnWorkflowStepIds)
                            .subSteps(masterStepId != null
                                    ? subStepsByStepId.getOrDefault(masterStepId, Collections.emptyList())
                                    : Collections.emptyList())
                            .build();
                })
                .toList();

        return WorkflowResponse.builder()
                .workflowId(workflow.getWorkflowId())
                .name(workflow.getName())
                .description(workflow.getDescription())
                .subCategorySignature(workflow.getSubCategorySignature())
                .isActive(workflow.isActive())
                .createdAt(workflow.getCreatedAt())
                .updatedAt(workflow.getUpdatedAt())
                .subCategories(subCatResponses)
                .steps(stepResponses)
                .build();
    }

    private Map<UUID, List<SubStepResponse>> loadSubStepsByStepIds(Collection<UUID> stepIds) {
        Map<UUID, List<SubStepResponse>> map = new HashMap<>();
        if (stepIds == null || stepIds.isEmpty() || subStepRepository == null) {
            return map;
        }
        List<SubStep> subSteps = subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepIds);
        if (subSteps != null) {
            for (SubStep ss : subSteps) {
                if (ss != null && !ss.isDeleted() && ss.getStep() != null && ss.getStep().getStepId() != null) {
                    UUID stepId = ss.getStep().getStepId();
                    map.computeIfAbsent(stepId, k -> new ArrayList<>())
                            .add(SubStepResponse.builder()
                                    .subStepId(ss.getSubStepId())
                                    .stepId(stepId)
                                    .title(ss.getTitle())
                                    .description(ss.getDescription())
                                    .orderIndex(ss.getOrderIndex())
                                    .build());
                }
            }
        }
        return map;
    }

    private ManagementLevel resolveDefaultLevelForStep(Step step) {
        if (step != null && step.getSubCategory() != null && step.getSubCategory().getDefaultLevel() != null) {
            return step.getSubCategory().getDefaultLevel();
        }
        return ManagementLevel.WARD;
    }

    private Specialty resolveActiveSpecialty(Specialty specialty) {
        if (specialty != null && specialty.isActive() && !specialty.isDeleted()) {
            return specialty;
        }
        return null;
    }

    private String normalizeName(String rawName) {
        if (rawName == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tên quy trình mẫu không được để trống");
        }
        String normalized = rawName.trim().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tên quy trình mẫu không được để trống");
        }
        return normalized;
    }

    private String normalizeStepKey(String stepName) {
        if (stepName == null) {
            return "";
        }
        return stepName.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private record ValidatedWorkflowSteps(
            List<WorkflowStepItemRequest> items,
            Map<UUID, Step> stepById,
            Map<UUID, Set<UUID>> adjacencyMap
    ) {}
}
