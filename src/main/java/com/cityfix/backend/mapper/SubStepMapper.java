package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.model.entity.SubStep;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface SubStepMapper {

    @Mapping(target = "stepId", source = "step.stepId")
    SubStepResponse toResponse(SubStep subStep);

    List<SubStepResponse> toResponseList(List<SubStep> subSteps);
}
