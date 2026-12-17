package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;

import java.util.List;
import java.util.UUID;

public interface SpecialtyService {

    SpecialtyResponse createSpecialty(SpecialtyRequest request);

    SpecialtyResponse updateSpecialty(UUID id, SpecialtyRequest request);

    void deleteSpecialty(UUID id);

    SpecialtyResponse getSpecialtyById(UUID id);

    List<SpecialtyResponse> getAllSpecialties(boolean activeOnly);
}
