package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SpecialtyRequest {

    @NotBlank(message = "Tên chuyên môn không được để trống")
    @Size(max = 150, message = "Tên chuyên môn không được vượt quá 150 ký tự")
    private String name;

    @Size(max = 500, message = "Mô tả chuyên môn không được vượt quá 500 ký tự")
    private String description;

    private Boolean isActive;
}
