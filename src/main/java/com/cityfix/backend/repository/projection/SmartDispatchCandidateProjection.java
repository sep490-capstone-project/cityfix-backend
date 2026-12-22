package com.cityfix.backend.repository.projection;

import java.util.UUID;

public interface SmartDispatchCandidateProjection {

    UUID getUserId();

    String getFullName();

    String getEmail();

    Boolean getIsAvailable();

    Integer getActiveStepsCount();

    Integer getMonthlyCompletedStepsCount();

    Integer getCompletedTasksCount();

    Double getLastLoginLatitude();

    Double getLastLoginLongitude();

    Double getDistanceMeters();
}
