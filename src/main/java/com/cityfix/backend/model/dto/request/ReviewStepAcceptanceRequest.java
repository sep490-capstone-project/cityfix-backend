package com.cityfix.backend.model.dto.request;

import com.cityfix.backend.model.enums.StepAcceptanceStatus;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviewStepAcceptanceRequest {

    @NotNull(message = "Trạng thái duyệt (APPROVED hoặc REJECTED) không được để trống")
    private StepAcceptanceStatus status;

    private String reviewNote;
}

