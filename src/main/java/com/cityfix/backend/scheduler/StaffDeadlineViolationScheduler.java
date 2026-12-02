package com.cityfix.backend.scheduler;

import com.cityfix.backend.service.StaffDeadlineViolationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "cityfix.deadline-monitor.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class StaffDeadlineViolationScheduler {

    private final StaffDeadlineViolationService staffDeadlineViolationService;

    @Scheduled(
            fixedRateString = "${cityfix.deadline-monitor.fixed-rate-ms:60000}",
            initialDelayString = "${cityfix.deadline-monitor.initial-delay-ms:15000}"
    )
    public void monitorOverdueTicketSteps() {
        try {
            int recorded = staffDeadlineViolationService.scanAndRecordOverdueSteps();
            if (recorded > 0) {
                log.info("StaffDeadlineViolationScheduler recorded {} new deadline violation(s).", recorded);
            }
        } catch (Exception ex) {
            log.error("Lỗi khi chạy tác vụ quét trễ deadline của nhân viên: {}", ex.getMessage(), ex);
        }
    }
}
