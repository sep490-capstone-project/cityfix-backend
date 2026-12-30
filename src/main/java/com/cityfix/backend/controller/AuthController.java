package com.cityfix.backend.controller;

import com.cityfix.backend.mapper.UserMapper;
import com.cityfix.backend.model.dto.request.LoginRequest;
import com.cityfix.backend.model.dto.request.LogoutRequest;
import com.cityfix.backend.model.dto.request.PhoneLoginRequest;
import com.cityfix.backend.model.dto.request.RefreshTokenRequest;
import com.cityfix.backend.model.dto.request.ResendOtpRequest;
import com.cityfix.backend.model.dto.request.ResetPasswordRequest;
import com.cityfix.backend.model.dto.request.UserRegisterRequest;
import com.cityfix.backend.model.dto.request.VerifyFirebaseTokenRequest;
import com.cityfix.backend.model.dto.request.VerifyOtpRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.LoginResponse;
import com.cityfix.backend.model.dto.response.UserRegisterResponse;
import com.cityfix.backend.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;

    @PostMapping("/register")
    public ResponseEntity<BaseResponse<UserRegisterResponse>> register(
            @Valid @RequestBody UserRegisterRequest request) {

        UserRegisterResponse data = userService.registerUser(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(BaseResponse.success("Đăng ký thành công. Vui lòng xác thực số điện thoại của bạn.", data));
    }

    /*
     * [LEGACY EMAIL OTP - COMMENTED OUT FOR FIREBASE PHONE AUTH MIGRATION]
     *
    @PostMapping("/verify-email")
    public ResponseEntity<BaseResponse<Void>> verifyEmail(
            @Valid @RequestBody VerifyOtpRequest request) {

        userService.verifyEmail(request);

        return ResponseEntity
                .ok(BaseResponse.success("Email đã được xác thực", null));
    }
    */

    @PostMapping("/verify-phone-firebase")
    public ResponseEntity<BaseResponse<LoginResponse>> verifyPhoneFirebase(
            @Valid @RequestBody VerifyFirebaseTokenRequest request) {

        LoginResponse data = userService.verifyPhoneByFirebaseToken(request.getFirebaseIdToken());

        return ResponseEntity
                .ok(BaseResponse.success("Xác thực số điện thoại thành công", data));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<BaseResponse<Void>> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request) {

        userService.resetPassword(request);

        return ResponseEntity
                .ok(BaseResponse.success("Đặt lại mật khẩu thành công. Vui lòng đăng nhập bằng mật khẩu mới.", null));
    }

    /*
     * [LEGACY EMAIL OTP - COMMENTED OUT FOR FIREBASE PHONE AUTH MIGRATION]
     *
    @PostMapping("/resend-otp")
    public ResponseEntity<BaseResponse<Void>> resendOtp(
            @Valid @RequestBody ResendOtpRequest request) {

        userService.resendOtp(request);

        return ResponseEntity
                .ok(BaseResponse.success("Mã OPT mới đã được gửi tới email của bạn", null));
    }
    */

    @PostMapping("/login")
    public ResponseEntity<BaseResponse<?>> login(@Valid @RequestBody LoginRequest request) {
        LoginResponse data = userService.login(request);
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(BaseResponse.success("Đăng nhập thành công", data));
    }

    @Deprecated(forRemoval = true)
    @PostMapping("/login/phone")
    @Operation(
            summary = "Đăng nhập bằng số điện thoại",
            description = "DEPRECATED: Web & Mobile đăng nhập chung qua POST /api/v1/auth/login.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<LoginResponse>> loginByPhone(
            @Valid @RequestBody PhoneLoginRequest request) {
        LoginResponse data = userService.loginByPhone(request);
        return ResponseEntity
                .status(HttpStatus.OK)
                .body(BaseResponse.success("Đăng nhập thành công", data));
    }

    @PostMapping("/refresh")
    public ResponseEntity<BaseResponse<LoginResponse>> refreshToken(
            @Valid @RequestBody RefreshTokenRequest request) {
        LoginResponse data = userService.refreshToken(request);
        return ResponseEntity
                .ok(BaseResponse.success("Làm mới token thành công", data));
    }

    @PostMapping("/logout")
    public ResponseEntity<BaseResponse<Void>> logout(
            HttpServletRequest request,
            @Valid @RequestBody(required = false) LogoutRequest logoutRequest) {
        String authHeader = request.getHeader("Authorization");
        String accessToken = (authHeader != null && authHeader.startsWith("Bearer "))
                ? authHeader.substring(7)
                : null;
        String refreshToken = logoutRequest != null ? logoutRequest.getRefreshToken() : null;
        if (accessToken != null || (refreshToken != null && !refreshToken.isBlank())) {
            userService.logout(accessToken, refreshToken);
        }
        return ResponseEntity
                .ok(BaseResponse.success("Đăng xuất thành công", null));
    }
}
