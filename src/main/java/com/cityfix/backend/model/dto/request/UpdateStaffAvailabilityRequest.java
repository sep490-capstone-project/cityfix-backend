package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateStaffAvailabilityRequest {

    @NotNull(message = "Trạng thái rảnh/bận không được để trống")
    private Boolean isAvailable;
}
