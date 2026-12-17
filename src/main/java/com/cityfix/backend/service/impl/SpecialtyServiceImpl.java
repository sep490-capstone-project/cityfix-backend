package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.SpecialtyMapper;
import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.repository.SpecialtyRepository;
import com.cityfix.backend.service.SpecialtyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SpecialtyServiceImpl implements SpecialtyService {

    private final SpecialtyRepository specialtyRepository;
    private final SpecialtyMapper specialtyMapper;

    @Override
    @Transactional
    public SpecialtyResponse createSpecialty(SpecialtyRequest request) {
        String normalizedName = normalizeName(request.getName());
        if (specialtyRepository.existsByNameIgnoreCaseAndIsDeletedFalse(normalizedName)) {
            throw new AppException(ErrorCode.SPECIALTY_NAME_EXISTS);
        }

        Specialty specialty = specialtyMapper.toEntity(request);
        specialty.setName(normalizedName);
        if (request.getDescription() != null) {
            specialty.setDescription(request.getDescription().trim());
        }
        specialty.setActive(request.getIsActive() == null || request.getIsActive());

        return specialtyMapper.toResponse(specialtyRepository.save(specialty));
    }

    @Override
    @Transactional
    public SpecialtyResponse updateSpecialty(UUID id, SpecialtyRequest request) {
        Specialty specialty = specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SPECIALTY_NOT_FOUND));

        String normalizedName = normalizeName(request.getName());
        if (specialtyRepository.existsByNameIgnoreCaseAndSpecialtyIdNotAndIsDeletedFalse(normalizedName, id)) {
            throw new AppException(ErrorCode.SPECIALTY_NAME_EXISTS);
        }

        specialty.setName(normalizedName);
        specialty.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);
        if (request.getIsActive() != null) {
            specialty.setActive(request.getIsActive());
        }

        return specialtyMapper.toResponse(specialtyRepository.save(specialty));
    }

    @Override
    @Transactional
    public void deleteSpecialty(UUID id) {
        Specialty specialty = specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SPECIALTY_NOT_FOUND));

        specialty.setActive(false);
        specialty.setDeleted(true);
        specialty.setDeletedAt(LocalDateTime.now());
        specialtyRepository.save(specialty);
    }

    @Override
    @Transactional(readOnly = true)
    public SpecialtyResponse getSpecialtyById(UUID id) {
        Specialty specialty = specialtyRepository.findBySpecialtyIdAndIsDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SPECIALTY_NOT_FOUND));
        return specialtyMapper.toResponse(specialty);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SpecialtyResponse> getAllSpecialties(boolean activeOnly) {
        List<Specialty> specialties = activeOnly
                ? specialtyRepository.findByIsActiveTrueAndIsDeletedFalseOrderByNameAsc()
                : specialtyRepository.findByIsDeletedFalseOrderByNameAsc();
        return specialtyMapper.toResponseList(specialties);
    }

    private String normalizeName(String rawName) {
        if (rawName == null || rawName.trim().isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Tên chuyên môn không được để trống");
        }
        return rawName.trim().replaceAll("\\s+", " ");
    }
}
