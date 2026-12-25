package com.cityfix.backend.model.dto.request;

import com.cityfix.backend.model.enums.AcceptanceConfirmationStatus;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RespondAcceptanceConfirmationRequest {

    @NotNull(message = "Trạng thái xác nhận (CONFIRMED hoặc DISPUTED) không được để trống")
    private AcceptanceConfirmationStatus status;

    private String disputeReason;
}

