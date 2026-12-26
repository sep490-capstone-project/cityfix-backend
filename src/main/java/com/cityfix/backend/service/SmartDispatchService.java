package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.User;
import org.locationtech.jts.geom.Point;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface SmartDispatchService {

    Optional<User> selectBestStaff(Department department, Step step, Point ticketLocation);

    Optional<User> selectBestStaff(
            Department department,
            Step step,
            Point ticketLocation,
            Collection<UUID> excludedStaffIds
    );

    Optional<User> selectBestStaff(
            Department department,
            Step step,
            Point ticketLocation,
            Collection<UUID> excludedStaffIds,
            boolean isLifeThreatening
    );

    SmartDispatchRecommendationResponse recommendStaff(
            UUID departmentId,
            UUID stepId,
            Double latitude,
            Double longitude,
            Collection<UUID> excludedStaffIds,
            Integer limit
    );

    SmartDispatchRecommendationResponse recommendStaff(
            UUID departmentId,
            UUID stepId,
            Double latitude,
            Double longitude,
            Collection<UUID> excludedStaffIds,
            Integer limit,
            Boolean isLifeThreatening
    );
}
