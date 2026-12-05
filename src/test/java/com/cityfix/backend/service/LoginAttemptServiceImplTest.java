package com.cityfix.backend.service;

import com.cityfix.backend.config.LoginAttemptProperties;
import com.cityfix.backend.service.impl.LoginAttemptServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoginAttemptServiceImplTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private LoginAttemptProperties properties;
    private LoginAttemptServiceImpl loginAttemptService;

    @BeforeEach
    void setUp() {
        properties = new LoginAttemptProperties();
        properties.setMaxAttempts(5);
        properties.setLockDurationMinutes(2L);
        properties.setFailWindowMinutes(15L);
        loginAttemptService = new LoginAttemptServiceImpl(stringRedisTemplate, properties);
    }

    @Test
    @DisplayName("recordFailedAttempt_attempts1To4_setsExpireOnFirstAndReturnsRemainingAttempts")
    void recordFailedAttempt_attempts1To4_setsExpireOnFirstAndReturnsRemainingAttempts() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment("auth:login:fail:vanc@gmail.com")).thenReturn(1L, 2L, 3L, 4L);

        LoginAttemptService.FailedAttemptResult r1 = loginAttemptService.recordFailedAttempt("  Vanc@Gmail.com ");
        assertThat(r1.locked()).isFalse();
        assertThat(r1.remainingAttempts()).isEqualTo(4);
        verify(stringRedisTemplate, times(1)).expire("auth:login:fail:vanc@gmail.com", Duration.ofMinutes(15));

        LoginAttemptService.FailedAttemptResult r2 = loginAttemptService.recordFailedAttempt("vanc@gmail.com");
        assertThat(r2.locked()).isFalse();
        assertThat(r2.remainingAttempts()).isEqualTo(3);

        LoginAttemptService.FailedAttemptResult r3 = loginAttemptService.recordFailedAttempt("vanc@gmail.com");
        assertThat(r3.locked()).isFalse();
        assertThat(r3.remainingAttempts()).isEqualTo(2);

        LoginAttemptService.FailedAttemptResult r4 = loginAttemptService.recordFailedAttempt("vanc@gmail.com");
        assertThat(r4.locked()).isFalse();
        assertThat(r4.remainingAttempts()).isEqualTo(1);

        // expire chỉ gọi đúng 1 lần khi count == 1; chưa set lock hay xóa fail key
        verify(stringRedisTemplate, times(1)).expire("auth:login:fail:vanc@gmail.com", Duration.ofMinutes(15));
        verify(valueOperations, never()).set(eq("auth:login:lock:vanc@gmail.com"), anyString(), any(Duration.class));
        verify(stringRedisTemplate, never()).delete("auth:login:fail:vanc@gmail.com");
    }

    @Test
    @DisplayName("recordFailedAttempt_attempt5_setsLock2MinutesAndDeletesFailKey")
    void recordFailedAttempt_attempt5_setsLock2MinutesAndDeletesFailKey() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment("auth:login:fail:vanc@gmail.com")).thenReturn(5L);

        LoginAttemptService.FailedAttemptResult result = loginAttemptService.recordFailedAttempt("Vanc@gmail.com");

        assertThat(result.locked()).isTrue();
        assertThat(result.remainingAttempts()).isEqualTo(0);
        assertThat(result.maxAttempts()).isEqualTo(5);
        assertThat(result.lockDurationMinutes()).isEqualTo(2L);

        verify(valueOperations, times(1)).set("auth:login:lock:vanc@gmail.com", "1", Duration.ofMinutes(2));
        verify(stringRedisTemplate, times(1)).delete("auth:login:fail:vanc@gmail.com");
    }

    @Test
    @DisplayName("resetAttempts_deletesFailKey")
    void resetAttempts_deletesFailKey() {
        loginAttemptService.resetAttempts("  Vanc@Gmail.com  ");

        verify(stringRedisTemplate, times(1)).delete("auth:login:fail:vanc@gmail.com");
    }

    @Test
    @DisplayName("getLockRemainingSeconds_returnsPositiveTtlOrZero")
    void getLockRemainingSeconds_returnsPositiveTtlOrZero() {
        when(stringRedisTemplate.getExpire("auth:login:lock:vanc@gmail.com", TimeUnit.SECONDS)).thenReturn(95L);
        assertThat(loginAttemptService.getLockRemainingSeconds("Vanc@gmail.com")).isEqualTo(95L);

        when(stringRedisTemplate.getExpire("auth:login:lock:other@gmail.com", TimeUnit.SECONDS)).thenReturn(-2L);
        assertThat(loginAttemptService.getLockRemainingSeconds("other@gmail.com")).isEqualTo(0L);
    }
}

