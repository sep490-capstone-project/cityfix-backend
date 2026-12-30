package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.StepMapper;
import com.cityfix.backend.model.dto.request.StepRequest;
import com.cityfix.backend.model.dto.response.StepResponse;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.SubStep;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.repository.SubStepRepository;
import com.cityfix.backend.repository.WorkflowStepRepository;
import com.cityfix.backend.service.impl.StepServiceImpl;
import org.mapstruct.factory.Mappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StepServiceTest {

    @Mock
    private StepRepository stepRepository;

    @Mock
    private SubCategoryRepository subCategoryRepository;

    @Mock
    private SpecialtyRepository specialtyRepository;

    @Mock
    private SubStepRepository subStepRepository;

    @Mock
    private WorkflowStepRepository workflowStepRepository;

    @Mock
    private StepMapper stepMapper;

    @InjectMocks
    private StepServiceImpl stepService;

    private StepRequest request;
    private SubCategory subCategory;
    private Step step;
    private StepResponse response;
    private UUID stepId;
    private UUID subCategoryId;

    @BeforeEach
    void setUp() {
        stepId = UUID.randomUUID();
        subCategoryId = UUID.randomUUID();

        request = new StepRequest();
        request.setSubCategoryId(subCategoryId);
        request.setStepName("Khảo sát");
        request.setDescription("Khảo sát chi tiết");
        request.setDuration(24);
        request.setIsImage(true);

        subCategory = SubCategory.builder()
                .subCategoryId(subCategoryId)
                .name("Test SubCategory")
                .build();

        step = Step.builder()
                .stepId(stepId)
                .subCategory(subCategory)
                .stepName("Khảo sát")
                .description("Khảo sát chi tiết")
                .duration(24)
                .isImage(true)
                .build();

        response = StepResponse.builder()
                .stepId(stepId)
                .subCategoryId(subCategoryId)
                .stepName("Khảo sát")
                .description("Khảo sát chi tiết")
                .duration(24)
                .build();
    }

    @Test
    void createStep_Success() {
        Step step2 = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCategory)
                .stepName("Sửa chữa")
                .duration(12)
                .build();
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())).thenReturn(Optional.of(subCategory));
        when(stepMapper.toEntity(request)).thenReturn(step);
        when(stepRepository.save(any(Step.class))).thenReturn(step);
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(step, step2));
        when(stepMapper.toResponse(step)).thenReturn(response);

        StepResponse result = stepService.createStep(request);

        assertNotNull(result);
        assertEquals("Khảo sát", result.getStepName());
        assertEquals(24, result.getDuration());
        assertEquals(36, subCategory.getSla());
        verify(stepRepository).save(any(Step.class));
        verify(subCategoryRepository).save(subCategory);
    }

    @Test
    void createStep_SubCategoryNotFound() {
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> stepService.createStep(request));
        assertEquals(ErrorCode.SUBCATEGORY_NOT_FOUND, ex.getErrorCode());
    }
    
    @Test
    void updateStep_Success() {
        request.setDuration(48);
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())).thenReturn(Optional.of(subCategory));
        when(stepRepository.save(any(Step.class))).thenReturn(step);
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);

        StepResponse result = stepService.updateStep(stepId, request);

        assertNotNull(result);
        assertEquals("Khảo sát", result.getStepName());
        assertEquals(48, subCategory.getSla());
        verify(stepRepository).save(any(Step.class));
        verify(subCategoryRepository).save(subCategory);
    }

    @Test
    void updateStep_StepNotFound() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> stepService.updateStep(stepId, request));
        assertEquals(ErrorCode.STEP_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void deleteStep_Success() {
        Step remainingStep = Step.builder()
                .stepId(UUID.randomUUID())
                .subCategory(subCategory)
                .duration(10)
                .build();
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(remainingStep));
        
        stepService.deleteStep(stepId);
        
        assertTrue(step.isDeleted());
        assertNotNull(step.getDeletedAt());
        verify(stepRepository).save(step);
        assertEquals(10, subCategory.getSla());
        verify(subCategoryRepository).save(subCategory);
    }

    @Test
    void deleteStep_StepNotFound() {
        UUID unknownStepId = UUID.randomUUID();
        when(stepRepository.findByStepIdAndIsDeletedFalse(unknownStepId)).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> stepService.deleteStep(unknownStepId));
        assertEquals(ErrorCode.STEP_NOT_FOUND, ex.getErrorCode());
        verify(stepRepository, never()).save(any());
    }

    @Test
    void getAllSteps_WhenExist_ReturnsList() {
        when(stepRepository.findByIsDeletedFalse()).thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);

        java.util.List<StepResponse> result = stepService.getAllSteps();

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("Khảo sát", result.get(0).getStepName());
        verify(stepRepository).findByIsDeletedFalse();
    }

    @Test
    void getAllSteps_WhenEmpty_ReturnsEmptyList() {
        when(stepRepository.findByIsDeletedFalse()).thenReturn(java.util.Collections.emptyList());

        java.util.List<StepResponse> result = stepService.getAllSteps();

        assertNotNull(result);
        assertTrue(result.isEmpty());
        verify(stepRepository).findByIsDeletedFalse();
    }

    @Test
    void getStepsBySubCategoryId_WhenExist_ReturnsList() {
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId))
                .thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);

        java.util.List<StepResponse> result = stepService.getStepsBySubCategoryId(subCategoryId);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(subCategoryId, result.get(0).getSubCategoryId());
        verify(stepRepository).findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId);
    }

    @Test
    void getStepsBySubCategoryId_WhenEmpty_ReturnsEmptyList() {
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId))
                .thenReturn(java.util.Collections.emptyList());

        java.util.List<StepResponse> result = stepService.getStepsBySubCategoryId(subCategoryId);

        assertNotNull(result);
        assertTrue(result.isEmpty());
        verify(stepRepository).findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId);
    }

    @Test
    void getStepsBySubCategoryIds_MultipleIds_ReturnsList() {
        UUID subCatId2 = UUID.randomUUID();
        when(stepRepository.findBySubCategory_SubCategoryIdInAndIsDeletedFalse(any()))
                .thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);

        java.util.List<StepResponse> result = stepService.getStepsBySubCategoryIds(java.util.List.of(subCategoryId, subCatId2));

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(stepRepository).findBySubCategory_SubCategoryIdInAndIsDeletedFalse(any());
    }

    @Test
    void getStepsBySubCategoryIds_WhenEmptyOrNull_ReturnsEmptyList() {
        assertTrue(stepService.getStepsBySubCategoryIds(null).isEmpty());
        assertTrue(stepService.getStepsBySubCategoryIds(java.util.Collections.emptyList()).isEmpty());
        verify(stepRepository, never()).findBySubCategory_SubCategoryIdInAndIsDeletedFalse(any());
    }

    @Test
    void updateStep_SubCategoryNotFound_ThrowsSubcategoryNotFound() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(request.getSubCategoryId())).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> stepService.updateStep(stepId, request));
        assertEquals(ErrorCode.SUBCATEGORY_NOT_FOUND, ex.getErrorCode());
        verify(stepRepository, never()).save(any());
    }

    @Test
    void createStep_WithRequiredSpecialty_SetsSpecialty() {
        UUID specialtyId = UUID.randomUUID();
        Specialty specialty = Specialty.builder().specialtyId(specialtyId).name("Cưa cắt cây xanh").isActive(true).build();
        request.setRequiredSpecialtyId(specialtyId);

        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(Optional.of(subCategory));
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.of(specialty));
        when(stepMapper.toEntity(request)).thenReturn(step);
        when(stepRepository.save(any(Step.class))).thenReturn(step);
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);

        stepService.createStep(request);

        assertEquals(specialty, step.getRequiredSpecialty());
        verify(specialtyRepository).findBySpecialtyIdAndIsDeletedFalse(specialtyId);
    }

    @Test
    void createStep_WithMissingSpecialty_ThrowsSpecialtyNotFound() {
        UUID specialtyId = UUID.randomUUID();
        request.setRequiredSpecialtyId(specialtyId);

        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(Optional.of(subCategory));
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> stepService.createStep(request));
        assertEquals(ErrorCode.SPECIALTY_NOT_FOUND, ex.getErrorCode());
        verify(stepRepository, never()).save(any());
    }

    @Test
    void getStepsBySubCategoryId_EnrichesOrderedSubSteps() {
        SubStep ss1 = SubStep.builder().subStepId(UUID.randomUUID()).step(step).title("Đặt rào chắn").orderIndex(1).build();
        SubStep ss2 = SubStep.builder().subStepId(UUID.randomUUID()).step(step).title("Cưa cây").orderIndex(2).build();

        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId))
                .thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenReturn(response);
        when(subStepRepository.findByStep_StepIdInAndIsDeletedFalseOrderByOrderIndexAscCreatedAtAsc(java.util.List.of(stepId)))
                .thenReturn(java.util.List.of(ss1, ss2));

        java.util.List<StepResponse> results = stepService.getStepsBySubCategoryId(subCategoryId);

        assertEquals(1, results.size());
        assertNotNull(results.get(0).getSubSteps());
        assertEquals(2, results.get(0).getSubSteps().size());
        assertEquals("Đặt rào chắn", results.get(0).getSubSteps().get(0).getTitle());
        assertEquals("Cưa cây", results.get(0).getSubSteps().get(1).getTitle());
    }

    @Test
    void deleteStep_WhenReferencedByWorkflow_ThrowsConflict() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(workflowStepRepository.existsByStep_StepIdAndWorkflow_IsDeletedFalse(stepId)).thenReturn(true);

        AppException ex = assertThrows(AppException.class, () -> stepService.deleteStep(stepId));

        assertEquals(ErrorCode.STEP_IN_USE_BY_WORKFLOW, ex.getErrorCode());
        verify(stepRepository, never()).save(any());
        verify(subStepRepository, never()).softDeleteByStepId(any(), any());
    }

    @Test
    void deleteStep_WhenNotInWorkflow_CascadesSoftDeleteToSubSteps() {
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(workflowStepRepository.existsByStep_StepIdAndWorkflow_IsDeletedFalse(stepId)).thenReturn(false);
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId))
                .thenReturn(java.util.List.of());

        stepService.deleteStep(stepId);

        assertTrue(step.isDeleted());
        verify(stepRepository).save(step);
        verify(subStepRepository).softDeleteByStepId(eq(stepId), any(java.time.LocalDateTime.class));
    }

    @Test
    void updateStep_ChangeSubCategoryWhileUsedByWorkflowWithoutNewSubCategory_ThrowsConflict() {
        UUID newSubCategoryId = UUID.randomUUID();
        SubCategory newSubCategory = SubCategory.builder()
                .subCategoryId(newSubCategoryId)
                .name("Other SubCategory")
                .build();
        request.setSubCategoryId(newSubCategoryId);

        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(newSubCategoryId))
                .thenReturn(Optional.of(newSubCategory));
        when(workflowStepRepository.existsNonDeletedWorkflowUsingStepWithoutSubCategory(stepId, newSubCategoryId))
                .thenReturn(true);

        AppException ex = assertThrows(AppException.class, () -> stepService.updateStep(stepId, request));

        assertEquals(ErrorCode.STEP_IN_USE_BY_WORKFLOW, ex.getErrorCode());
        verify(stepRepository, never()).save(any());
    }

    @Test
    void stepMapper_InactiveOrDeletedSpecialty_MapsSpecialtyFieldsToNull() {
        StepMapper realMapper = Mappers.getMapper(StepMapper.class);

        Specialty inactiveSpecialty = Specialty.builder()
                .specialtyId(UUID.randomUUID())
                .name("Chuyên môn đã tắt")
                .isActive(false)
                .build();
        step.setRequiredSpecialty(inactiveSpecialty);

        StepResponse inactiveResp = realMapper.toResponse(step);
        assertNull(inactiveResp.getRequiredSpecialtyId());
        assertNull(inactiveResp.getRequiredSpecialtyName());

        Specialty deletedSpecialty = Specialty.builder()
                .specialtyId(UUID.randomUUID())
                .name("Chuyên môn đã xóa")
                .isActive(true)
                .build();
        deletedSpecialty.setDeleted(true);
        step.setRequiredSpecialty(deletedSpecialty);

        StepResponse deletedResp = realMapper.toResponse(step);
        assertNull(deletedResp.getRequiredSpecialtyId());
        assertNull(deletedResp.getRequiredSpecialtyName());

        Specialty activeSpecialty = Specialty.builder()
                .specialtyId(UUID.randomUUID())
                .name("Điện lực")
                .isActive(true)
                .build();
        step.setRequiredSpecialty(activeSpecialty);

        StepResponse activeResp = realMapper.toResponse(step);
        assertEquals(activeSpecialty.getSpecialtyId(), activeResp.getRequiredSpecialtyId());
        assertEquals("Điện lực", activeResp.getRequiredSpecialtyName());
    }

    @Test
    void createStep_WhenBothIsPdfAndIsImageAreFalseOrNull_ThrowsValidationError() {
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(Optional.of(subCategory));

        request.setIsPDF(null);
        request.setIsImage(null);
        AppException nullEx = assertThrows(AppException.class, () -> stepService.createStep(request));
        assertEquals(ErrorCode.VALIDATION_ERROR, nullEx.getErrorCode());

        request.setIsPDF(false);
        request.setIsImage(false);
        AppException falseEx = assertThrows(AppException.class, () -> stepService.createStep(request));
        assertEquals(ErrorCode.VALIDATION_ERROR, falseEx.getErrorCode());

        verify(stepRepository, never()).save(any());
    }

    @Test
    void createStep_AllowsPdfOnlyImageOnlyAndBothEnabled() {
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(Optional.of(subCategory));
        when(stepMapper.toEntity(any(StepRequest.class))).thenAnswer(inv -> new Step());
        when(stepRepository.save(any(Step.class))).thenAnswer(inv -> inv.getArgument(0));
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(any(Step.class))).thenAnswer(inv -> {
            Step s = inv.getArgument(0);
            return StepResponse.builder()
                    .stepId(s.getStepId())
                    .isPDF(s.getIsPDF())
                    .isImage(s.getIsImage())
                    .build();
        });

        request.setIsPDF(true);
        request.setIsImage(false);
        StepResponse pdfOnly = stepService.createStep(request);
        assertEquals(Boolean.TRUE, pdfOnly.getIsPDF());
        assertEquals(Boolean.FALSE, pdfOnly.getIsImage());

        request.setIsPDF(false);
        request.setIsImage(true);
        StepResponse imageOnly = stepService.createStep(request);
        assertEquals(Boolean.FALSE, imageOnly.getIsPDF());
        assertEquals(Boolean.TRUE, imageOnly.getIsImage());

        request.setIsPDF(true);
        request.setIsImage(true);
        StepResponse bothEnabled = stepService.createStep(request);
        assertEquals(Boolean.TRUE, bothEnabled.getIsPDF());
        assertEquals(Boolean.TRUE, bothEnabled.getIsImage());
    }

    @Test
    void updateStep_ValidatesAndTogglesIsPdfAndIsImageFlags() {
        step.setIsPDF(false);
        step.setIsImage(false);

        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(step));
        when(subCategoryRepository.findBySubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(Optional.of(subCategory));

        // Cả 2 giá trị hiệu lực đều false -> bị chặn
        request.setIsPDF(false);
        request.setIsImage(false);
        AppException bothFalseEx = assertThrows(AppException.class, () -> stepService.updateStep(stepId, request));
        assertEquals(ErrorCode.VALIDATION_ERROR, bothFalseEx.getErrorCode());

        request.setIsPDF(null);
        request.setIsImage(null);
        AppException bothNullOnLegacyFalseEx = assertThrows(AppException.class, () -> stepService.updateStep(stepId, request));
        assertEquals(ErrorCode.VALIDATION_ERROR, bothNullOnLegacyFalseEx.getErrorCode());
        verify(stepRepository, never()).save(any());

        when(stepRepository.save(any(Step.class))).thenAnswer(inv -> inv.getArgument(0));
        when(stepRepository.findBySubCategory_SubCategoryIdAndIsDeletedFalse(subCategoryId)).thenReturn(java.util.List.of(step));
        when(stepMapper.toResponse(step)).thenAnswer(inv -> StepResponse.builder()
                .stepId(step.getStepId())
                .isPDF(step.getIsPDF())
                .isImage(step.getIsImage())
                .build());

        request.setIsPDF(true);
        request.setIsImage(false);
        StepResponse pdfOnly = stepService.updateStep(stepId, request);
        assertEquals(Boolean.TRUE, pdfOnly.getIsPDF());
        assertEquals(Boolean.FALSE, pdfOnly.getIsImage());

        request.setIsPDF(false);
        request.setIsImage(true);
        StepResponse imageOnly = stepService.updateStep(stepId, request);
        assertEquals(Boolean.FALSE, imageOnly.getIsPDF());
        assertEquals(Boolean.TRUE, imageOnly.getIsImage());

        request.setIsPDF(true);
        request.setIsImage(true);
        StepResponse bothEnabled = stepService.updateStep(stepId, request);
        assertEquals(Boolean.TRUE, bothEnabled.getIsPDF());
        assertEquals(Boolean.TRUE, bothEnabled.getIsImage());
    }
}
