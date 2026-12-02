package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.response.StaffMonthlyDeadlineViolationResponse;
import com.cityfix.backend.model.entity.TicketStep;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface StaffDeadlineViolationService {

    int scanAndRecordOverdueSteps();

    boolean recordViolationIfOverdue(TicketStep step, LocalDateTime referenceTime);

    boolean recordViolationIfOverdueInNewTx(TicketStep step, LocalDateTime referenceTime);

    void recordViolationOnStepCompletion(TicketStep step);

    StaffMonthlyDeadlineViolationResponse getMyMonthlyViolations(Integer month, Integer year);

    StaffMonthlyDeadlineViolationResponse getStaffMonthlyViolations(UUID staffId, Integer month, Integer year);

    List<StaffMonthlyDeadlineViolationResponse> getDepartmentOrAllStaffMonthlyViolations(
            UUID departmentId,
            Integer month,
            Integer year
    );
}
