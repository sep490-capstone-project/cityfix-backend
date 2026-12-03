package com.cityfix.backend.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TemporaryLocationResponse {

    private Double latitude;
    private Double longitude;
    private String province;
    private String ward;
    private LocalDateTime updatedAt;
    private boolean updated;
}

