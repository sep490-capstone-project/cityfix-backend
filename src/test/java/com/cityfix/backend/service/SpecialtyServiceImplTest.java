package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.SpecialtyMapper;
import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.service.impl.SpecialtyServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
class SpecialtyServiceImplTest {

    @Mock
    private SpecialtyRepository specialtyRepository;

    @Mock
    private SpecialtyMapper specialtyMapper;

    @InjectMocks
    private SpecialtyServiceImpl specialtyService;

    private UUID specialtyId;
    private Specialty specialty;
    private SpecialtyRequest request;
    private SpecialtyResponse response;

    @BeforeEach
    void setUp() {
        specialtyId = UUID.randomUUID();
        specialty = Specialty.builder()
                .specialtyId(specialtyId)
                .name("Cưa cắt cây xanh")
                .description("Đội chuyên xử lý cây ngã")
                .isActive(true)
                .build();

        request = SpecialtyRequest.builder()
                .name("  Cưa   cắt cây xanh  ")
                .description("  Đội chuyên xử lý cây ngã  ")
                .isActive(true)
                .build();

        response = SpecialtyResponse.builder()
                .specialtyId(specialtyId)
                .name("Cưa cắt cây xanh")
                .description("Đội chuyên xử lý cây ngã")
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("createSpecialty_validRequest_normalizesNameAndSaves")
    void createSpecialty_validRequest_normalizesNameAndSaves() {
        when(specialtyRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Cưa cắt cây xanh")).thenReturn(false);
        when(specialtyMapper.toEntity(request)).thenReturn(specialty);
        when(specialtyRepository.save(any(Specialty.class))).thenReturn(specialty);
        when(specialtyMapper.toResponse(specialty)).thenReturn(response);

        SpecialtyResponse result = specialtyService.createSpecialty(request);

        assertThat(result).isNotNull();
        assertThat(result.getName()).isEqualTo("Cưa cắt cây xanh");
        assertThat(specialty.getName()).isEqualTo("Cưa cắt cây xanh");
        assertThat(specialty.getDescription()).isEqualTo("Đội chuyên xử lý cây ngã");
        verify(specialtyRepository).save(specialty);
    }

    @Test
    @DisplayName("createSpecialty_duplicateName_throwsConflict")
    void createSpecialty_duplicateName_throwsConflict() {
        when(specialtyRepository.existsByNameIgnoreCaseAndIsDeletedFalse("Cưa cắt cây xanh")).thenReturn(true);

        assertThatThrownBy(() -> specialtyService.createSpecialty(request))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SPECIALTY_NAME_EXISTS);

        verify(specialtyRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateSpecialty_validRequest_updatesFields")
    void updateSpecialty_validRequest_updatesFields() {
        SpecialtyRequest updateReq = SpecialtyRequest.builder()
                .name("Vệ sinh môi trường")
                .description("Thu gom cành lá")
                .isActive(false)
                .build();
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.of(specialty));
        when(specialtyRepository.existsByNameIgnoreCaseAndSpecialtyIdNotAndIsDeletedFalse("Vệ sinh môi trường", specialtyId))
                .thenReturn(false);
        when(specialtyRepository.save(specialty)).thenReturn(specialty);
        when(specialtyMapper.toResponse(specialty)).thenReturn(SpecialtyResponse.builder()
                .specialtyId(specialtyId)
                .name("Vệ sinh môi trường")
                .description("Thu gom cành lá")
                .isActive(false)
                .build());

        SpecialtyResponse result = specialtyService.updateSpecialty(specialtyId, updateReq);

        assertThat(result.getName()).isEqualTo("Vệ sinh môi trường");
        assertThat(result.isActive()).isFalse();
        assertThat(specialty.isActive()).isFalse();
    }

    @Test
    @DisplayName("updateSpecialty_duplicateName_throwsConflict")
    void updateSpecialty_duplicateName_throwsConflict() {
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.of(specialty));
        when(specialtyRepository.existsByNameIgnoreCaseAndSpecialtyIdNotAndIsDeletedFalse("Cưa cắt cây xanh", specialtyId))
                .thenReturn(true);

        assertThatThrownBy(() -> specialtyService.updateSpecialty(specialtyId, request))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SPECIALTY_NAME_EXISTS);
    }

    @Test
    @DisplayName("deleteSpecialty_existing_softDeletesAndDeactivates")
    void deleteSpecialty_existing_softDeletesAndDeactivates() {
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.of(specialty));

        specialtyService.deleteSpecialty(specialtyId);

        assertThat(specialty.isDeleted()).isTrue();
        assertThat(specialty.isActive()).isFalse();
        assertThat(specialty.getDeletedAt()).isNotNull();
        verify(specialtyRepository).save(specialty);
    }

    @Test
    @DisplayName("getSpecialtyById_notFound_throwsNotFound")
    void getSpecialtyById_notFound_throwsNotFound() {
        when(specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(specialtyId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> specialtyService.getSpecialtyById(specialtyId))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SPECIALTY_NOT_FOUND);
    }

    @Test
    @DisplayName("getAllSpecialties_activeOnlyTrue_callsActiveQuery")
    void getAllSpecialties_activeOnlyTrue_callsActiveQuery() {
        when(specialtyRepository.findByIsActiveTrueAndIsDeletedFalseOrderByNameAsc()).thenReturn(List.of(specialty));
        when(specialtyMapper.toResponseList(List.of(specialty))).thenReturn(List.of(response));

        List<SpecialtyResponse> result = specialtyService.getAllSpecialties(true);

        assertThat(result).hasSize(1);
        verify(specialtyRepository).findByIsActiveTrueAndIsDeletedFalseOrderByNameAsc();
    }

    @Test
    @DisplayName("getAllSpecialties_activeOnlyFalse_callsAllQuery")
    void getAllSpecialties_activeOnlyFalse_callsAllQuery() {
        when(specialtyRepository.findByIsDeletedFalseOrderByNameAsc()).thenReturn(List.of(specialty));
        when(specialtyMapper.toResponseList(List.of(specialty))).thenReturn(List.of(response));

        List<SpecialtyResponse> result = specialtyService.getAllSpecialties(false);

        assertThat(result).hasSize(1);
        verify(specialtyRepository).findByIsDeletedFalseOrderByNameAsc();
    }
}
