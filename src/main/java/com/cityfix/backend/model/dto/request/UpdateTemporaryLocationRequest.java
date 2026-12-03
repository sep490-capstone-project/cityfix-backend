package com.cityfix.backend.model.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.validator.constraints.Range;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateTemporaryLocationRequest {

    @NotNull(message = "Vĩ độ không được để trống")
    @Range(min = -90, max = 90, message = "Vĩ độ phải nằm trong khoảng từ -90 đến 90")
    private Double latitude;

    @NotNull(message = "Kinh độ không được để trống")
    @Range(min = -180, max = 180, message = "Kinh độ phải nằm trong khoảng từ -180 đến 180")
    private Double longitude;
}

