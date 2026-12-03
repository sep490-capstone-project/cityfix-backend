package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdatePhoneRequest;
import com.cityfix.backend.model.dto.request.UpdateProfileRequest;
import com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.TemporaryLocationResponse;
import com.cityfix.backend.model.dto.response.UserProfileResponse;
import com.cityfix.backend.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/profile")
@RequiredArgsConstructor
@Tag(name = "Profile", description = "Quản lý Profile Người dùng")
public class ProfileController {

    private final UserService userService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lấy thông tin profile của người dùng hiện tại", description = "Trả về thông tin chi tiết profile của tài khoản đã xác thực thông qua JWT token.")
    public ResponseEntity<BaseResponse<UserProfileResponse>> getMyProfile() {
        UserProfileResponse response = userService.getMyProfile();
        return ResponseEntity.ok(BaseResponse.success("Lấy thông tin profile thành công.", response));
    }

    @PutMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cập nhật thông tin profile của người dùng hiện tại", description = "Cập nhật thông tin cá nhân (email, fullName, address, province, ward) của người dùng đã xác thực và trả về thông tin mới. Nếu thay đổi email, hệ thống sẽ tự động thu hồi phiên đăng nhập hiện tại (Refresh Token & Access Token) để yêu cầu đăng nhập lại.")
    public ResponseEntity<BaseResponse<UserProfileResponse>> updateMyProfile(
            @Valid @RequestBody UpdateProfileRequest request) {
        UserProfileResponse response = userService.updateMyProfile(request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật profile thành công.", response));
    }

    @PutMapping("/phone")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cập nhật số điện thoại của người dùng hiện tại", description = "Cập nhật số điện thoại mới sau khi xác thực OTP qua Firebase ID Token.")
    public ResponseEntity<BaseResponse<UserProfileResponse>> updateMyPhoneNumber(
            @Valid @RequestBody UpdatePhoneRequest request) {
        UserProfileResponse response = userService.updateMyPhoneNumber(request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật số điện thoại thành công.", response));
    }

    @PutMapping("/temporary-location")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cập nhật vị trí tạm thời từ GPS", description = "Cập nhật tọa độ GPS tạm thời của người dùng hiện tại để nhận cảnh báo SOS cùng phường và trong bán kính 1km. Tự động bỏ qua ghi DB nếu di chuyển dưới 100m và chưa quá 5 phút.")
    public ResponseEntity<BaseResponse<TemporaryLocationResponse>> updateTemporaryLocation(
            @Valid @RequestBody UpdateTemporaryLocationRequest request) {
        TemporaryLocationResponse response = userService.updateTemporaryLocation(request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật vị trí tạm thời thành công.", response));
    }
}
