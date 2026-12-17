package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.model.entity.Specialty;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface SpecialtyMapper {

    @Mapping(target = "isActive", source = "active")
    SpecialtyResponse toResponse(Specialty specialty);

    List<SpecialtyResponse> toResponseList(List<Specialty> specialties);

    @Mapping(target = "specialtyId", ignore = true)
    @Mapping(target = "isActive", expression = "java(request.getIsActive() != null ? request.getIsActive() : true)")
    Specialty toEntity(SpecialtyRequest request);
}
