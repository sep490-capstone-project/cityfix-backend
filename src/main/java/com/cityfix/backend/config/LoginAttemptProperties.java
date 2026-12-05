package com.cityfix.backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.auth.login")
public class LoginAttemptProperties {

    /**
     * Số lần nhập sai mật khẩu tối đa trước khi tạm khóa. Mặc định 5 lần.
     */
    private int maxAttempts = 5;

    /**
     * Thời gian tạm khóa tài khoản (phút). Mặc định 2 phút.
     */
    private long lockDurationMinutes = 2L;

    /**
     * Cửa sổ thời gian tích lũy số lần nhập sai mật khẩu (phút). Mặc định 15 phút.
     */
    private long failWindowMinutes = 15L;
}

