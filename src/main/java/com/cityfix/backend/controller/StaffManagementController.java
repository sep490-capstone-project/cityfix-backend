package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdateStaffAvailabilityRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffLocationRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffSpecialtiesRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.StaffDispatchProfileResponse;
import com.cityfix.backend.service.StaffManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/staffs")
@RequiredArgsConstructor
@Tag(name = "Staff Dispatch Management", description = "Quản lý chuyên môn, trạng thái rảnh/bận và vị trí Đội thi công (Staff)")
public class StaffManagementController {

    private final StaffManagementService staffManagementService;

    @GetMapping("/{staffId}/dispatch-profile")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Xem thông tin điều phối của Đội (Staff)")
    public ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> getStaffDispatchProfile(
            @PathVariable UUID staffId) {
        return ResponseEntity.ok(BaseResponse.success(
                "Lấy thông tin điều phối của đội thành công",
                staffManagementService.getStaffDispatchProfile(staffId)
        ));
    }

    @PutMapping("/{staffId}/specialties")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Cập nhật danh sách chuyên môn của Đội (Staff)")
    public ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> updateStaffSpecialties(
            @PathVariable UUID staffId,
            @Valid @RequestBody UpdateStaffSpecialtiesRequest request) {
        return ResponseEntity.ok(BaseResponse.success(
                "Cập nhật chuyên môn của đội thành công",
                staffManagementService.updateStaffSpecialties(staffId, request)
        ));
    }

    @PatchMapping("/{staffId}/availability")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Bật/tắt trạng thái rảnh/bận của Đội (chỉ dành cho Admin và Manager)")
    public ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> updateStaffAvailability(
            @PathVariable UUID staffId,
            @Valid @RequestBody UpdateStaffAvailabilityRequest request) {
        return ResponseEntity.ok(BaseResponse.success(
                "Cập nhật trạng thái sẵn sàng của đội thành công",
                staffManagementService.updateStaffAvailability(staffId, request)
        ));
    }

    @PatchMapping("/location")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(summary = "Đội (Staff) cập nhật tọa độ hoạt động gần nhất")
    public ResponseEntity<BaseResponse<StaffDispatchProfileResponse>> updateMyLocation(
            @Valid @RequestBody UpdateStaffLocationRequest request) {
        return ResponseEntity.ok(BaseResponse.success(
                "Cập nhật vị trí hoạt động của đội thành công",
                staffManagementService.updateMyLocation(request)
        ));
    }
}
