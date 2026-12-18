package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubStepRequest {

    @NotNull(message = "Step ID không được để trống")
    private UUID stepId;

    @NotBlank(message = "Tiêu đề bước con không được để trống")
    @Size(max = 255, message = "Tiêu đề bước con không được vượt quá 255 ký tự")
    private String title;

    @Size(max = 1000, message = "Mô tả bước con không được vượt quá 1000 ký tự")
    private String description;

    @Min(value = 1, message = "Thứ tự thực hiện (orderIndex) phải từ 1 trở lên")
    private Integer orderIndex;
}
