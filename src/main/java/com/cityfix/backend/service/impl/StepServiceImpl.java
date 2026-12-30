package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.StepMapper;
import com.cityfix.backend.model.dto.request.StepRequest;
import com.cityfix.backend.model.dto.response.StepResponse;
import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.SubStep;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.repository.WorkflowStepRepository;
import com.cityfix.backend.service.StepService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StepServiceImpl implements StepService {

    private final StepRepository stepRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final SpecialtyRepository specialtyRepository;
    private final SubStepRepository subStepRepository;
    private final WorkflowStepRepository workflowStepRepository;
    private final StepMapper stepMapper;

    @Override
    @Transactional
    public StepResponse createStep(StepRequest request) {
        SubCategory subCategory = subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())
                .orElseThrow(() -> new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND));

        Specialty requiredSpecialty = resolveRequiredSpecialty(request.getRequiredSpecialtyId());

        boolean effectiveIsPDF = Boolean.TRUE.equals(request.getIsPDF());
        boolean effectiveIsImage = Boolean.TRUE.equals(request.getIsImage());
        validateEvidenceRequirements(effectiveIsPDF, effectiveIsImage);

        Step step = stepMapper.toEntity(request);
        step.setSubCategory(subCategory);
        step.setRequiredSpecialty(requiredSpecialty);
        step.setIsPDF(effectiveIsPDF);
        step.setIsImage(effectiveIsImage);
        Step savedStep = stepRepository.save(step);

        recalculateSubCategorySla(subCategory);

        StepResponse response = stepMapper.toResponse(savedStep);
        if (response != null) {
            enrichSubSteps(List.of(response));
        }
        return response;
    }

    @Override
    @Transactional
    public StepResponse updateStep(UUID id, StepRequest request) {
        Step step = stepRepository.findByStepIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        SubCategory oldSubCategory = step.getSubCategory();

        SubCategory subCategory = subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())
                .orElseThrow(() -> new AppException(ErrorCode.SUBCATEGORY_NOT_FOUND));

        boolean subCategoryChanged = oldSubCategory != null && oldSubCategory.getSubCategoryId() != null
                && !oldSubCategory.getSubCategoryId().equals(subCategory.getSubCategoryId());
        if (subCategoryChanged
                && workflowStepRepository != null
                && workflowStepRepository.existsNonDeletedWorkflowUsingStepWithoutSubCategory(id, subCategory.getSubCategoryId())) {
            throw new AppException(
                    ErrorCode.STEP_IN_USE_BY_WORKFLOW,
                    "Bước xử lý đang được sử dụng trong quy trình mẫu không chứa sự cố phụ mới"
            );
        }

        Specialty requiredSpecialty = resolveRequiredSpecialty(request.getRequiredSpecialtyId());

        boolean effectiveIsPDF = request.getIsPDF() != null
                ? request.getIsPDF()
                : Boolean.TRUE.equals(step.getIsPDF());
        boolean effectiveIsImage = request.getIsImage() != null
                ? request.getIsImage()
                : Boolean.TRUE.equals(step.getIsImage());
        validateEvidenceRequirements(effectiveIsPDF, effectiveIsImage);

        step.setSubCategory(subCategory);
        step.setRequiredSpecialty(requiredSpecialty);
        step.setStepName(request.getStepName());
        step.setDescription(request.getDescription());
        step.setDuration(request.getDuration());
        step.setIsPDF(effectiveIsPDF);
        step.setIsImage(effectiveIsImage);

        Step savedStep = stepRepository.save(step);

        if (oldSubCategory != null && oldSubCategory.getSubCategoryId() != null
                && !oldSubCategory.getSubCategoryId().equals(subCategory.getSubCategoryId())) {
            recalculateSubCategorySla(oldSubCategory);
        }
        recalculateSubCategorySla(subCategory);

        StepResponse response = stepMapper.toResponse(savedStep);
        if (response != null) {
            enrichSubSteps(List.of(response));
        }
        return response;
    }

    private void validateEvidenceRequirements(boolean isPDF, boolean isImage) {
        if (!isPDF && !isImage) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Mỗi bước xử lý phải yêu cầu ít nhất một loại minh chứng: hình ảnh (isImage) hoặc tài liệu PDF (isPDF)"
            );
        }
    }

    private Specialty resolveRequiredSpecialty(UUID specialtyId) {
        if (specialtyId == null) {
            return null;
        }
        if (specialtyRepository == null) {
            throw new AppException(ErrorCode.SPECIALTY_NOT_FOUND);
        }
        return specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)
                .filter(Specialty::isActive)
                .orElseThrow(() -> new AppException(ErrorCode.SPECIALTY_NOT_FOUND));
    }

    @Override
    @Transactional
    public void deleteStep(UUID id) {
        Step step = stepRepository.findByStepIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        if (workflowStepRepository != null && workflowStepRepository.existsByStep_StepIdAndWorkflow_IsDeletedFalse(id)) {
            throw new AppException(
                    ErrorCode.STEP_IN_USE_BY_WORKFLOW,
                    "Bước xử lý đang được sử dụng trong quy trình mẫu, vui lòng gỡ khỏi quy trình trước khi xóa"
            );
        }

        SubCategory subCategory = step.getSubCategory();
        LocalDateTime now = LocalDateTime.now();
        step.setDeleted(true);
        step.setDeletedAt(now);
        stepRepository.save(step);

        if (subStepRepository != null) {
            subStepRepository.softDeleteByStepId(id, now);
        }

        if (subCategory != null) {
            recalculateSubCategorySla(subCategory, id);
        }
    }

    private void recalculateSubCategorySla(SubCategory subCategory) {
        recalculateSubCategorySla(subCategory, null);
    }

    private void recalculateSubCategorySla(SubCategory subCategory, UUID excludedStepId) {
        if (subCategory == null || subCategory.getSubCategoryId() == null) {
            return;
        }
        List<Step> steps = stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategory.getSubCategoryId());
        int totalSla = 0;
        if (steps != null) {
            totalSla = steps.stream()
                    .filter(s -> s != null && !s.isDeleted())
                    .filter(s -> excludedStepId == null || !excludedStepId.equals(s.getStepId()))
                    .filter(s -> s.getDuration() != null && s.getDuration() > 0)
                    .mapToInt(Step::getDuration)
                    .sum();
        }
        subCategory.setSla(totalSla);
        subCategoryRepository.save(subCategory);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StepResponse> getAllSteps() {
        List<StepResponse> responses = stepRepository.findByIsDeletedFalse().stream()
                .map(stepMapper::toResponse)
                .collect(Collectors.toList());
        enrichSubSteps(responses);
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StepResponse> getStepsBySubCategoryId(UUID subCategoryId) {
        if (subCategoryId == null) {
            return Collections.emptyList();
        }
        List<StepResponse> responses = stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId).stream()
                .map(stepMapper::toResponse)
                .collect(Collectors.toList());
        enrichSubSteps(responses);
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StepResponse> getStepsBySubCategoryIds(List<UUID> subCategoryIds) {
        if (subCategoryIds == null || subCategoryIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<UUID> distinctIds = subCategoryIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (distinctIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<StepResponse> responses = stepRepository.findBySubCategory_SubCategoryIdInAndIsDeletedFalse(distinctIds).stream()
                .map(stepMapper::toResponse)
                .collect(Collectors.toList());
        enrichSubSteps(responses);
        return responses;
    }

    private void enrichSubSteps(List<StepResponse> responses) {
        if (responses == null || responses.isEmpty()) {
            return;
        }
        for (StepResponse resp : responses) {
            if (resp != null && resp.getSubSteps() == null) {
                resp.setSubSteps(Collections.emptyList());
            }
        }
        if (subStepRepository == null) {
            return;
        }
        List<UUID> stepIds = responses.stream()
                .filter(Objects::nonNull)
                .map(StepResponse::getStepId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (stepIds.isEmpty()) {
            return;
        }
        List<SubStep> subSteps = subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepIds);
        if (subSteps == null || subSteps.isEmpty()) {
            return;
        }
        Map<UUID, List<SubStepResponse>> subStepsByStepId = new HashMap<>();
        for (SubStep ss : subSteps) {
            if (ss != null && !ss.isDeleted() && ss.getStep() != null && ss.getStep().getStepId() != null) {
                subStepsByStepId.computeIfAbsent(ss.getStep().getStepId(), k -> new ArrayList<>())
                        .add(SubStepResponse.builder()
                                .subStepId(ss.getSubStepId())
                                .stepId(ss.getStep().getStepId())
                                .title(ss.getTitle())
                                .description(ss.getDescription())
                                .orderIndex(ss.getOrderIndex())
                                .build());
            }
        }
        for (StepResponse resp : responses) {
            if (resp != null && resp.getStepId() != null) {
                resp.setSubSteps(subStepsByStepId.getOrDefault(resp.getStepId(), Collections.emptyList()));
            }
        }
    }
}
