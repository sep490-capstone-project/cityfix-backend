package com.cityfix.backend.service;

import java.util.UUID;

public interface StaffAvailabilitySyncService {

    void markBusy(UUID staffId);

    void refreshAvailabilityOnStepFreed(UUID staffId);

    void syncCompletedTasksCount(UUID staffId);
}
