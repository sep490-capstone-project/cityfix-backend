package com.cityfix.backend.model.dto.response;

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
public class StaffDispatchProfileResponse {
    private UUID userId;
    private String fullName;
    private Boolean isAvailable;
    private Integer completedTasksCount;
    private Double lastLoginLatitude;
    private Double lastLoginLongitude;
    private List<SpecialtyResponse> specialties;
}
