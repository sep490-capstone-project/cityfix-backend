package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.ReorderSubStepsRequest;
import com.cityfix.backend.model.dto.request.SubStepRequest;
import com.cityfix.backend.model.dto.response.SubStepResponse;

import java.util.List;
import java.util.UUID;

public interface SubStepService {

    SubStepResponse createSubStep(SubStepRequest request);

    SubStepResponse updateSubStep(UUID id, SubStepRequest request);

    List<SubStepResponse> reorderSubSteps(UUID stepId, ReorderSubStepsRequest request);

    void deleteSubStep(UUID id);

    SubStepResponse getSubStepById(UUID id);

    List<SubStepResponse> getSubStepsByStepId(UUID stepId);
}
