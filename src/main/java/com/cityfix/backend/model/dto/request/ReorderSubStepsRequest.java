package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReorderSubStepsRequest {

    @NotEmpty(message = "Danh sách thứ tự sub-step không được để trống")
    private List<@NotNull(message = "Mã sub-step không được null") UUID> orderedSubStepIds;
}
