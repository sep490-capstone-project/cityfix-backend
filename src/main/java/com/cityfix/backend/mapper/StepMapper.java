package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.StepRequest;
import com.cityfix.backend.model.dto.response.StepResponse;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import java.util.UUID;

@Mapper(componentModel = "spring")
public interface StepMapper {
    
    @Mapping(target = "subCategoryId", source = "subCategory.subCategoryId")
    @Mapping(target = "requiredSpecialtyId", source = "requiredSpecialty", qualifiedByName = "toActiveSpecialtyId")
    @Mapping(target = "requiredSpecialtyName", source = "requiredSpecialty", qualifiedByName = "toActiveSpecialtyName")
    @Mapping(target = "isPDF", expression = "java(Boolean.TRUE.equals(step.getIsPDF()))")
    @Mapping(target = "isImage", expression = "java(Boolean.TRUE.equals(step.getIsImage()))")
    @Mapping(target = "subSteps", ignore = true)
    StepResponse toResponse(Step step);

    @Named("toActiveSpecialtyId")
    default UUID toActiveSpecialtyId(Specialty specialty) {
        return (specialty != null && specialty.isActive() && !specialty.isDeleted())
                ? specialty.getSpecialtyId()
                : null;
    }

    @Named("toActiveSpecialtyName")
    default String toActiveSpecialtyName(Specialty specialty) {
        return (specialty != null && specialty.isActive() && !specialty.isDeleted())
                ? specialty.getName()
                : null;
    }
    
    @Mapping(target = "subCategory", ignore = true)
    @Mapping(target = "requiredSpecialty", ignore = true)
    @Mapping(target = "stepId", ignore = true)
    @Mapping(target = "isPDF", expression = "java(request != null && Boolean.TRUE.equals(request.getIsPDF()))")
    @Mapping(target = "isImage", expression = "java(request != null && Boolean.TRUE.equals(request.getIsImage()))")
    Step toEntity(StepRequest request);

    @Mapping(target = "subCategory", ignore = true)
    @Mapping(target = "requiredSpecialty", ignore = true)
    @Mapping(target = "stepId", ignore = true)
    @Mapping(target = "isPDF", ignore = true)
    @Mapping(target = "isImage", ignore = true)
    void updateEntityFromRequest(StepRequest request, @MappingTarget Step step);
}
