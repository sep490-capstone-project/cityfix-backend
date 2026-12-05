package com.cityfix.backend.service;

public interface LoginAttemptService {

    record FailedAttemptResult(
            boolean locked,
            int remainingAttempts,
            int maxAttempts,
            long lockDurationMinutes
    ) {}

    long getLockRemainingSeconds(String email);

    FailedAttemptResult recordFailedAttempt(String email);

    void resetAttempts(String email);
}

