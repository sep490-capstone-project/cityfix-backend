package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.SubStepMapper;
import com.cityfix.backend.model.dto.request.ReorderSubStepsRequest;
import com.cityfix.backend.model.dto.request.SubStepRequest;
import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.SubStep;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.service.SubStepService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SubStepServiceImpl implements SubStepService {

    private final SubStepRepository subStepRepository;
    private final StepRepository stepRepository;
    private final SubStepMapper subStepMapper;

    @Override
    @Transactional
    public SubStepResponse createSubStep(SubStepRequest request) {
        Step step = stepRepository.findByStepIdAndIsDeletedFalse(request.getStepId())
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        String normalizedTitle = normalizeTitle(request.getTitle());
        int orderIndex = resolveOrderIndexOnCreate(step.getStepId(), request.getOrderIndex());

        SubStep subStep = SubStep.builder()
                .step(step)
                .title(normalizedTitle)
                .description(request.getDescription() != null ? request.getDescription().trim() : null)
                .orderIndex(orderIndex)
                .build();

        return subStepMapper.toResponse(subStepRepository.save(subStep));
    }

    @Override
    @Transactional
    public SubStepResponse updateSubStep(UUID id, SubStepRequest request) {
        SubStep subStep = requireActiveSubStep(id);

        Step step = stepRepository.findByStepIdAndIsDeletedFalse(request.getStepId())
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        UUID currentStepId = subStep.getStep() != null ? subStep.getStep().getStepId() : null;
        boolean movingToDifferentStep = currentStepId != null && !currentStepId.equals(step.getStepId());

        String normalizedTitle = normalizeTitle(request.getTitle());
        if (request.getOrderIndex() != null) {
            if (request.getOrderIndex() < 1) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "orderIndex phải từ 1 trở lên");
            }
            subStep.setOrderIndex(request.getOrderIndex());
        } else if (movingToDifferentStep) {
            subStep.setOrderIndex(subStepRepository.findMaxOrderIndexByStepId(step.getStepId()) + 1);
        }

        subStep.setStep(step);
        subStep.setTitle(normalizedTitle);
        subStep.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);

        return subStepMapper.toResponse(subStepRepository.save(subStep));
    }

    @Override
    @Transactional
    public List<SubStepResponse> reorderSubSteps(UUID stepId, ReorderSubStepsRequest request) {
        stepRepository.findByStepIdAndIsDeletedFalse(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        if (request == null || request.getOrderedSubStepIds() == null || request.getOrderedSubStepIds().isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Danh sách thứ tự sub-step không được để trống");
        }

        List<UUID> requestedIds = request.getOrderedSubStepIds();
        Set<UUID> distinctRequestedIds = new LinkedHashSet<>(requestedIds);
        if (distinctRequestedIds.contains(null) || distinctRequestedIds.size() != requestedIds.size()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Danh sách thứ tự sub-step chứa mã trùng lặp hoặc null");
        }

        List<SubStep> existingSubSteps = subStepRepository
                .findByStep_StepIdAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepId);
        Map<UUID, SubStep> subStepMap = existingSubSteps.stream()
                .collect(Collectors.toMap(SubStep::getSubStepId, Function.identity()));

        if (subStepMap.size() != distinctRequestedIds.size() || !subStepMap.keySet().containsAll(distinctRequestedIds)) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Danh sách sub-step cần sắp xếp không khớp đầy đủ với các sub-step hiện có của bước xử lý"
            );
        }

        List<SubStep> orderedEntities = new ArrayList<>(requestedIds.size());
        for (int i = 0; i < requestedIds.size(); i++) {
            SubStep entity = subStepMap.get(requestedIds.get(i));
            entity.setOrderIndex(i + 1);
            orderedEntities.add(entity);
        }

        List<SubStep> saved = subStepRepository.saveAll(orderedEntities);
        return subStepMapper.toResponseList(saved);
    }

    @Override
    @Transactional
    public void deleteSubStep(UUID id) {
        SubStep subStep = requireActiveSubStep(id);

        subStep.setDeleted(true);
        subStep.setDeletedAt(LocalDateTime.now());
        subStepRepository.save(subStep);
    }

    @Override
    @Transactional(readOnly = true)
    public SubStepResponse getSubStepById(UUID id) {
        SubStep subStep = requireActiveSubStep(id);
        return subStepMapper.toResponse(subStep);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubStepResponse> getSubStepsByStepId(UUID stepId) {
        stepRepository.findByStepIdAndIsDeletedFalse(stepId)
                .orElseThrow(() -> new AppException(ErrorCode.STEP_NOT_FOUND));

        List<SubStep> subSteps = subStepRepository
                .findByStep_StepIdAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepId);
        return subStepMapper.toResponseList(subSteps);
    }

    private SubStep requireActiveSubStep(UUID id) {
        SubStep subStep = subStepRepository.findBySubStepIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SUB_STEP_NOT_FOUND));
        if (subStep.getStep() == null || subStep.getStep().isDeleted()) {
            throw new AppException(ErrorCode.SUB_STEP_NOT_FOUND);
        }
        return subStep;
    }

    private int resolveOrderIndexOnCreate(UUID stepId, Integer requestedOrderIndex) {
        if (requestedOrderIndex != null) {
            if (requestedOrderIndex < 1) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "orderIndex phải từ 1 trở lên");
            }
            return requestedOrderIndex;
        }
        return subStepRepository.findMaxOrderIndexByStepId(stepId) + 1;
    }

    private String normalizeTitle(String rawTitle) {
        if (rawTitle == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tiêu đề bước con không được để trống");
        }
        String normalized = rawTitle.trim().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tiêu đề bước con không được để trống");
        }
        return normalized;
    }
}
