package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.service.SmartDispatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staffs/dispatch")
@RequiredArgsConstructor
@Tag(name = "Staff Dispatch Management", description = "Thuật toán điều phối thông minh (Smart Dispatch) và gợi ý chọn Đội thi công")
public class SmartDispatchController {

    private final SmartDispatchService smartDispatchService;

    @GetMapping("/recommend")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(
            summary = "Gợi ý danh sách Đội thi công tối ưu (Smart Dispatch)",
            description = "Gán thẳng 1 Staff đại diện cho cơ quan THIRD_PARTY; với WARD/CITY ưu tiên Staff rảnh (is_available = true, đúng cơ quan & chuyên môn -> ít việc đang mở -> ít bước hoàn thành trong tháng -> gần nhất). Nếu tất cả Staff phù hợp đều bận sẽ fallback sang hàng chờ: vé thường xét ít vé hàng chờ -> tổng ETA thấp nhất -> vị trí vé cuối hàng chờ gần nhất; vé SOS (isLifeThreatening = true) xét ít vé SOS đang mở -> ít vé IN_PROGRESS -> vị trí vé IN_PROGRESS gần nhất."
    )
    public ResponseEntity<BaseResponse<SmartDispatchRecommendationResponse>> recommendStaff(
            @RequestParam("departmentId") UUID departmentId,
            @RequestParam(value = "stepId", required = false) UUID stepId,
            @RequestParam(value = "latitude", required = false) Double latitude,
            @RequestParam(value = "longitude", required = false) Double longitude,
            @RequestParam(value = "excludedStaffIds", required = false) List<UUID> excludedStaffIds,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "isLifeThreatening", required = false, defaultValue = "false") Boolean isLifeThreatening
    ) {
        SmartDispatchRecommendationResponse response = smartDispatchService.recommendStaff(
                departmentId, stepId, latitude, longitude, excludedStaffIds, limit, isLifeThreatening
        );
        return ResponseEntity.ok(BaseResponse.success("Gợi ý đội thi công tối ưu thành công", response));
    }
}
