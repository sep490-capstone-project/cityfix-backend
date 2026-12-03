package com.cityfix.backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.location")
public class LocationProperties {

    /**
     * Thời hạn hiệu lực vị trí tạm thời (giờ). Mặc định 4 giờ.
     */
    private long temporaryTtlHours = 4L;

    /**
     * Bán kính cảnh báo sự cố SOS quanh vị trí tạm thời (mét). Mặc định 1000m.
     */
    private double sosRadiusMeters = 1000.0;

    /**
     * Khoảng cách tối thiểu (mét) để cập nhật lại vị trí tạm thời nếu chưa quá minUpdateIntervalMinutes.
     */
    private double minUpdateDistanceMeters = 100.0;

    /**
     * Thời gian tối thiểu (phút) giữa 2 lần cập nhật vị trí tạm thời khi di chuyển dưới ngưỡng khoảng cách.
     */
    private long minUpdateIntervalMinutes = 5L;
}

