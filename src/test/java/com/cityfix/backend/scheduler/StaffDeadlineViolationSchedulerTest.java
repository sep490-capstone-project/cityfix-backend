package com.cityfix.backend.scheduler;

import com.cityfix.backend.service.StaffDeadlineViolationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StaffDeadlineViolationSchedulerTest {

    @Mock
    private StaffDeadlineViolationService staffDeadlineViolationService;

    @InjectMocks
    private StaffDeadlineViolationScheduler scheduler;

    @Test
    @DisplayName("monitorOverdueTicketSteps_invokesScanService")
    void monitorOverdueTicketSteps_invokesScanService() {
        when(staffDeadlineViolationService.scanAndRecordOverdueSteps()).thenReturn(2);

        scheduler.monitorOverdueTicketSteps();

        verify(staffDeadlineViolationService).scanAndRecordOverdueSteps();
    }

    @Test
    @DisplayName("monitorOverdueTicketSteps_whenServiceThrows_swallowsExceptionSafely")
    void monitorOverdueTicketSteps_whenServiceThrows_swallowsExceptionSafely() {
        when(staffDeadlineViolationService.scanAndRecordOverdueSteps())
                .thenThrow(new RuntimeException("DB connection error"));

        assertThatCode(() -> scheduler.monitorOverdueTicketSteps()).doesNotThrowAnyException();
        verify(staffDeadlineViolationService).scanAndRecordOverdueSteps();
    }
}
