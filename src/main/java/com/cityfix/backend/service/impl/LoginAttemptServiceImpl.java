package com.cityfix.backend.service.impl;

import com.cityfix.backend.config.LoginAttemptProperties;
import com.cityfix.backend.service.LoginAttemptService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoginAttemptServiceImpl implements LoginAttemptService {

    static final String FAIL_KEY_PREFIX = "auth:login:fail:";
    static final String LOCK_KEY_PREFIX = "auth:login:lock:";

    private final StringRedisTemplate stringRedisTemplate;
    private final LoginAttemptProperties loginAttemptProperties;

    @Override
    public long getLockRemainingSeconds(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null || normalized.isEmpty()) {
            return 0L;
        }
        try {
            Long ttlSeconds = stringRedisTemplate.getExpire(LOCK_KEY_PREFIX + normalized, TimeUnit.SECONDS);
            return (ttlSeconds != null && ttlSeconds > 0) ? ttlSeconds : 0L;
        } catch (Exception e) {
            log.warn("Không thể kiểm tra khóa đăng nhập trên Redis cho email={}: {}", normalized, e.getMessage());
            return 0L;
        }
    }

    @Override
    public FailedAttemptResult recordFailedAttempt(String email) {
        int maxAttempts = loginAttemptProperties != null ? loginAttemptProperties.getMaxAttempts() : 5;
        long lockMinutes = loginAttemptProperties != null ? loginAttemptProperties.getLockDurationMinutes() : 2L;
        long failWindowMinutes = loginAttemptProperties != null ? loginAttemptProperties.getFailWindowMinutes() : 15L;

        String normalized = normalizeEmail(email);
        if (normalized == null || normalized.isEmpty()) {
            return new FailedAttemptResult(false, Math.max(0, maxAttempts - 1), maxAttempts, lockMinutes);
        }

        String failKey = FAIL_KEY_PREFIX + normalized;
        String lockKey = LOCK_KEY_PREFIX + normalized;

        try {
            Long countObj = stringRedisTemplate.opsForValue().increment(failKey);
            long count = countObj != null ? countObj : 1L;

            if (count == 1L) {
                stringRedisTemplate.expire(failKey, Duration.ofMinutes(failWindowMinutes));
            }

            if (count >= maxAttempts) {
                stringRedisTemplate.opsForValue().set(lockKey, "1", Duration.ofMinutes(lockMinutes));
                stringRedisTemplate.delete(failKey);
                return new FailedAttemptResult(true, 0, maxAttempts, lockMinutes);
            }

            int remaining = (int) Math.max(0L, maxAttempts - count);
            return new FailedAttemptResult(false, remaining, maxAttempts, lockMinutes);
        } catch (Exception e) {
            log.warn("Không thể ghi nhận lần đăng nhập sai trên Redis cho email={}: {}", normalized, e.getMessage());
            return new FailedAttemptResult(false, Math.max(0, maxAttempts - 1), maxAttempts, lockMinutes);
        }
    }

    @Override
    public void resetAttempts(String email) {
        String normalized = normalizeEmail(email);
        if (normalized == null || normalized.isEmpty()) {
            return;
        }
        try {
            stringRedisTemplate.delete(FAIL_KEY_PREFIX + normalized);
        } catch (Exception e) {
            log.warn("Không thể xóa bộ đếm đăng nhập sai trên Redis cho email={}: {}", normalized, e.getMessage());
        }
    }

    private String normalizeEmail(String rawEmail) {
        return rawEmail == null ? null : rawEmail.trim().toLowerCase(Locale.ROOT);
    }
}

