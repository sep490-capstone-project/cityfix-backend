package com.cityfix.backend.model.dto.request;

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
public class UpdateStaffSpecialtiesRequest {

    @NotNull(message = "Danh sách chuyên môn không được null")
    private List<@NotNull(message = "Mã chuyên môn không được null") UUID> specialtyIds;
}
