package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.StaffMonthlyDeadlineViolationResponse;
import com.cityfix.backend.service.StaffDeadlineViolationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staff/deadline-violations")
@RequiredArgsConstructor
@Tag(name = "Staff Deadline Violations", description = "APIs thống kê số lượng và thời gian các lần trễ deadline của nhân viên theo tháng")
public class StaffDeadlineViolationController {

    private final StaffDeadlineViolationService staffDeadlineViolationService;

    @GetMapping("/me")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(
            summary = "Staff xem thống kê trễ deadline của bản thân trong tháng",
            description = "Trả về tổng số lần trễ deadline và danh sách mốc thời gian các lần trễ của nhân viên đang đăng nhập. Nếu không truyền month/year sẽ mặc định lấy tháng và năm hiện tại."
    )
    public ResponseEntity<BaseResponse<StaffMonthlyDeadlineViolationResponse>> getMyMonthlyViolations(
            @Parameter(description = "Tháng cần thống kê (1-12). Mặc định là tháng hiện tại.")
            @RequestParam(value = "month", required = false) Integer month,
            @Parameter(description = "Năm cần thống kê (2000-2100). Mặc định là năm hiện tại.")
            @RequestParam(value = "year", required = false) Integer year) {
        StaffMonthlyDeadlineViolationResponse response = staffDeadlineViolationService.getMyMonthlyViolations(month, year);
        return ResponseEntity.ok(BaseResponse.success("Lấy thống kê trễ deadline trong tháng thành công", response));
    }

    @GetMapping("/{staffId}")
    @PreAuthorize("hasAnyRole('MANAGER', 'ADMIN')")
    @Operation(
            summary = "Xem thống kê trễ deadline trong tháng của một nhân viên cụ thể",
            description = "Manager chỉ xem được nhân viên thuộc phòng ban mình quản lý; Admin xem được mọi nhân viên. Mặc định lấy tháng và năm hiện tại nếu không truyền month/year."
    )
    public ResponseEntity<BaseResponse<StaffMonthlyDeadlineViolationResponse>> getStaffMonthlyViolations(
            @PathVariable UUID staffId,
            @Parameter(description = "Tháng cần thống kê (1-12). Mặc định là tháng hiện tại.")
            @RequestParam(value = "month", required = false) Integer month,
            @Parameter(description = "Năm cần thống kê (2000-2100). Mặc định là năm hiện tại.")
            @RequestParam(value = "year", required = false) Integer year) {
        StaffMonthlyDeadlineViolationResponse response = staffDeadlineViolationService.getStaffMonthlyViolations(staffId, month, year);
        return ResponseEntity.ok(BaseResponse.success("Lấy thống kê trễ deadline của nhân viên thành công", response));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('MANAGER', 'ADMIN')")
    @Operation(
            summary = "Xem thống kê trễ deadline trong tháng của danh sách nhân viên",
            description = "Manager xem toàn bộ nhân viên trong các phòng ban mình quản lý (hoặc lọc theo 1 departmentId quản lý); Admin xem toàn bộ nhân viên hệ thống hoặc lọc theo departmentId. Mặc định lấy tháng và năm hiện tại."
    )
    public ResponseEntity<BaseResponse<List<StaffMonthlyDeadlineViolationResponse>>> getDepartmentOrAllStaffMonthlyViolations(
            @Parameter(description = "Mã phòng ban cần lọc (tùy chọn).")
            @RequestParam(value = "departmentId", required = false) UUID departmentId,
            @Parameter(description = "Tháng cần thống kê (1-12). Mặc định là tháng hiện tại.")
            @RequestParam(value = "month", required = false) Integer month,
            @Parameter(description = "Năm cần thống kê (2000-2100). Mặc định là năm hiện tại.")
            @RequestParam(value = "year", required = false) Integer year) {
        List<StaffMonthlyDeadlineViolationResponse> response = staffDeadlineViolationService
                .getDepartmentOrAllStaffMonthlyViolations(departmentId, month, year);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách thống kê trễ deadline trong tháng thành công", response));
    }
}
