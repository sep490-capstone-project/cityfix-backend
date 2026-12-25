package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
public class CreateTicketStepRequest {

    @NotNull(message = "stepId không được để trống")
    private UUID stepId;

    @NotNull(message = "assigneeId không được để trống")
    private UUID assigneeId;

    @NotEmpty(message = "dependsOnStepIds không được để trống — bước bổ sung bắt buộc phải phụ thuộc vào ít nhất 1 bước trong quy trình")
    private List<UUID> dependsOnStepIds;

    private List<UUID> dependentStepIds;

    @Size(max = 2000, message = "Ghi chú không được vượt quá 2000 ký tự")
    private String notes;
}

