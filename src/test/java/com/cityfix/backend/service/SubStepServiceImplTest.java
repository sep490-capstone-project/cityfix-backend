package com.cityfix.backend.service;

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
import com.cityfix.backend.service.impl.SubStepServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SubStepServiceImplTest {

    @Mock
    private SubStepRepository subStepRepository;

    @Mock
    private StepRepository stepRepository;

    @Mock
    private SubStepMapper subStepMapper;

    @InjectMocks
    private SubStepServiceImpl subStepService;

    private UUID stepId;
    private UUID subStepId1;
    private UUID subStepId2;
    private Step masterStep;
    private SubStep subStep1;
    private SubStep subStep2;

    @BeforeEach
    void setUp() {
        stepId = UUID.randomUUID();
        subStepId1 = UUID.randomUUID();
        subStepId2 = UUID.randomUUID();

        masterStep = Step.builder()
                .stepId(stepId)
                .stepName("Xử lý cây ngã")
                .duration(4)
                .build();

        subStep1 = SubStep.builder()
                .subStepId(subStepId1)
                .step(masterStep)
                .title("Đặt rào chắn an toàn")
                .orderIndex(1)
                .build();

        subStep2 = SubStep.builder()
                .subStepId(subStepId2)
                .step(masterStep)
                .title("Cưa cắt thân cây")
                .orderIndex(2)
                .build();
    }

    @Test
    @DisplayName("createSubStep_withoutOrderIndex_autoAssignsMaxPlusOneAndNormalizesTitle")
    void createSubStep_withoutOrderIndex_autoAssignsMaxPlusOneAndNormalizesTitle() {
        SubStepRequest req = SubStepRequest.builder()
                .stepId(stepId)
                .title("  Thu   gom cành lá  ")
                .description("  Dọn sạch mặt đường  ")
                .orderIndex(null)
                .build();

        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(masterStep));
        when(subStepRepository.findMaxOrderIndexByStepId(stepId)).thenReturn(2);
        when(subStepRepository.save(any(SubStep.class))).thenAnswer(inv -> inv.getArgument(0));
        when(subStepMapper.toResponse(any(SubStep.class))).thenAnswer(inv -> {
            SubStep ss = inv.getArgument(0);
            return SubStepResponse.builder()
                    .stepId(stepId)
                    .title(ss.getTitle())
                    .description(ss.getDescription())
                    .orderIndex(ss.getOrderIndex())
                    .build();
        });

        SubStepResponse res = subStepService.createSubStep(req);

        ArgumentCaptor<SubStep> captor = ArgumentCaptor.forClass(SubStep.class);
        verify(subStepRepository).save(captor.capture());
        SubStep saved = captor.getValue();

        assertThat(saved.getTitle()).isEqualTo("Thu gom cành lá");
        assertThat(saved.getDescription()).isEqualTo("Dọn sạch mặt đường");
        assertThat(saved.getOrderIndex()).isEqualTo(3);
        assertThat(res.getOrderIndex()).isEqualTo(3);
    }

    @Test
    @DisplayName("createSubStep_stepNotFound_throwsStepNotFound")
    void createSubStep_stepNotFound_throwsStepNotFound() {
        SubStepRequest req = SubStepRequest.builder().stepId(stepId).title("Đặt rào chắn").orderIndex(1).build();
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> subStepService.createSubStep(req))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    @Test
    @DisplayName("updateSubStep_validRequest_updatesTitleAndOrderIndex")
    void updateSubStep_validRequest_updatesTitleAndOrderIndex() {
        SubStepRequest req = SubStepRequest.builder()
                .stepId(stepId)
                .title("Đặt biển cảnh báo & rào chắn")
                .description("Khoảng cách 20m")
                .orderIndex(5)
                .build();

        when(subStepRepository.findBySubStepIdAndIsDeletedFalse(subStepId1)).thenReturn(Optional.of(subStep1));
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(masterStep));
        when(subStepRepository.save(subStep1)).thenReturn(subStep1);
        when(subStepMapper.toResponse(subStep1)).thenReturn(SubStepResponse.builder()
                .subStepId(subStepId1).stepId(stepId).title(req.getTitle()).orderIndex(5).build());

        SubStepResponse res = subStepService.updateSubStep(subStepId1, req);

        assertThat(subStep1.getTitle()).isEqualTo("Đặt biển cảnh báo & rào chắn");
        assertThat(subStep1.getOrderIndex()).isEqualTo(5);
        assertThat(res.getOrderIndex()).isEqualTo(5);
    }

    @Test
    @DisplayName("reorderSubSteps_validPermutation_reassignsSequentialOrderIndex")
    void reorderSubSteps_validPermutation_reassignsSequentialOrderIndex() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(masterStep));
        when(subStepRepository.findByStep_StepIdAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepId))
                .thenReturn(List.of(subStep1, subStep2));
        when(subStepRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(subStepMapper.toResponseList(any())).thenAnswer(inv -> {
            List<SubStep> list = inv.getArgument(0);
            return list.stream()
                    .map(s -> SubStepResponse.builder()
                            .subStepId(s.getSubStepId())
                            .orderIndex(s.getOrderIndex())
                            .build())
                    .toList();
        });

        List<SubStepResponse> res = subStepService.reorderSubSteps(
                stepId,
                ReorderSubStepsRequest.builder().orderedSubStepIds(List.of(subStepId2, subStepId1)).build()
        );

        assertThat(subStep2.getOrderIndex()).isEqualTo(1);
        assertThat(subStep1.getOrderIndex()).isEqualTo(2);
        assertThat(res).hasSize(2);
        assertThat(res.get(0).getSubStepId()).isEqualTo(subStepId2);
        assertThat(res.get(0).getOrderIndex()).isEqualTo(1);
    }

    @Test
    @DisplayName("reorderSubSteps_mismatchedIds_throwsValidationError")
    void reorderSubSteps_mismatchedIds_throwsValidationError() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(masterStep));
        when(subStepRepository.findByStep_StepIdAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(stepId))
                .thenReturn(List.of(subStep1, subStep2));

        assertThatThrownBy(() -> subStepService.reorderSubSteps(
                stepId,
                ReorderSubStepsRequest.builder().orderedSubStepIds(List.of(subStepId1)).build()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        verify(subStepRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("deleteSubStep_existing_softDeletes")
    void deleteSubStep_existing_softDeletes() {
        when(subStepRepository.findBySubStepIdAndIsDeletedFalse(subStepId1)).thenReturn(Optional.of(subStep1));

        subStepService.deleteSubStep(subStepId1);

        assertThat(subStep1.isDeleted()).isTrue();
        assertThat(subStep1.getDeletedAt()).isNotNull();
        verify(subStepRepository).save(subStep1);
    }

    @Test
    @DisplayName("updateSubStep_moveToDifferentStepWithoutOrderIndex_appendsToTargetStepEnd")
    void updateSubStep_moveToDifferentStepWithoutOrderIndex_appendsToTargetStepEnd() {
        UUID targetStepId = UUID.randomUUID();
        Step targetStep = Step.builder().stepId(targetStepId).stepName("Thu gom vệ sinh").duration(2).build();
        SubStepRequest req = SubStepRequest.builder()
                .stepId(targetStepId)
                .title("Quét dọn hiện trường")
                .orderIndex(null)
                .build();

        when(subStepRepository.findBySubStepIdAndIsDeletedFalse(subStepId1)).thenReturn(Optional.of(subStep1));
        when(stepRepository.findByStepIdAndIsDeletedFalse(targetStepId)).thenReturn(Optional.of(targetStep));
        when(subStepRepository.findMaxOrderIndexByStepId(targetStepId)).thenReturn(3);
        when(subStepRepository.save(subStep1)).thenReturn(subStep1);
        when(subStepMapper.toResponse(subStep1)).thenAnswer(inv -> SubStepResponse.builder()
                .subStepId(subStepId1)
                .stepId(targetStepId)
                .title(subStep1.getTitle())
                .orderIndex(subStep1.getOrderIndex())
                .build());

        SubStepResponse res = subStepService.updateSubStep(subStepId1, req);

        assertThat(subStep1.getStep().getStepId()).isEqualTo(targetStepId);
        assertThat(subStep1.getOrderIndex()).isEqualTo(4);
        assertThat(res.getOrderIndex()).isEqualTo(4);
    }

    @Test
    @DisplayName("getSubStepById_parentStepSoftDeleted_throwsSubStepNotFound")
    void getSubStepById_parentStepSoftDeleted_throwsSubStepNotFound() {
        masterStep.setDeleted(true);
        when(subStepRepository.findBySubStepIdAndIsDeletedFalse(subStepId1)).thenReturn(Optional.of(subStep1));

        assertThatThrownBy(() -> subStepService.getSubStepById(subStepId1))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SUB_STEP_NOT_FOUND);
    }
}
