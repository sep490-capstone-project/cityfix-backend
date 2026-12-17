package com.cityfix.backend.service.impl;

import com.cityfix.backend.config.LocationProperties;
import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.UserMapper;
import com.cityfix.backend.model.dto.request.LoginRequest;
import com.cityfix.backend.model.dto.request.PhoneLoginRequest;
import com.cityfix.backend.model.dto.request.RefreshTokenRequest;
import com.cityfix.backend.model.dto.request.ResendOtpRequest;
import com.cityfix.backend.model.dto.request.ResetPasswordRequest;
import com.cityfix.backend.model.dto.request.UpdatePhoneRequest;
import com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest;
import com.cityfix.backend.model.dto.request.UserRegisterRequest;
import com.cityfix.backend.model.dto.request.VerifyOtpRequest;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.dto.response.LoginResponse;
import com.cityfix.backend.model.dto.response.TemporaryLocationResponse;
import com.cityfix.backend.model.dto.response.UserRegisterResponse;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.UserTemporaryAddress;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.repository.UserTemporaryAddressRepository;
import com.cityfix.backend.repository.RoleRepository;
import com.cityfix.backend.service.EmailService;
import com.cityfix.backend.service.LocationService;
import com.cityfix.backend.service.LoginAttemptService;
import com.cityfix.backend.service.OtpService;
import com.cityfix.backend.service.TokenService;
import com.cityfix.backend.service.UserService;
import com.cityfix.backend.util.GeoUtils;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.cityfix.backend.util.SecurityUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final OtpService otpService;
    private final EmailService emailService;
    private final UserTemporaryAddressRepository userTemporaryAddressRepository;
    private final LocationService locationService;
    private final LocationProperties locationProperties;
    private final LoginAttemptService loginAttemptService;

    @Override
    @Transactional
    public UserRegisterResponse registerUser(UserRegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.getEmail());

        java.util.Optional<User> existingUserOpt = userRepository.findByEmail(normalizedEmail);
        if (existingUserOpt.isPresent()) {
            User existingUser = existingUserOpt.get();
            if (existingUser.isDeleted()) {
                throw new AppException(ErrorCode.ACCOUNT_REACTIVATION_REQUIRED);
            }
            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        if (userRepository.findByPhoneNumber(request.getPhoneNumber()).isPresent()) {
            throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
        }

        User user = userMapper.toUser(request);
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        Role residentRole = roleRepository.findByRoleName("RESIDENT")
                .orElseThrow(() -> new RuntimeException("Default role not found"));
        user.setRole(residentRole);
        user.setStatus(com.cityfix.backend.model.enums.UserStatus.BLOCKED);

        userRepository.save(user);

        // [LEGACY EMAIL OTP - COMMENTED OUT FOR FIREBASE PHONE AUTH MIGRATION]
        // String otp = otpService.generateAndStore(request.getEmail());
        // emailService.sendOtpEmail(request.getEmail(), otp);

        UserRegisterResponse response = userMapper.toCustomerRegisterResponse(user);
        // response.setNextStep("VERIFY_EMAIL");
        response.setNextStep("VERIFY_PHONE");
        return response;
    }

    @Override
    @Transactional
    public LoginResponse verifyPhoneByFirebaseToken(String firebaseIdToken) {
        try {
            FirebaseToken decodedToken = FirebaseAuth.getInstance().verifyIdToken(firebaseIdToken);
            String verifiedPhone = (String) decodedToken.getClaims().get("phone_number");

            if (verifiedPhone == null || verifiedPhone.isBlank()) {
                throw new AppException(ErrorCode.INVALID_TOKEN);
            }

            // Chuẩn hóa +84 thành đầu 0 (VD: +84948030249 -> 0948030249)
            String localPhone = verifiedPhone.startsWith("+84")
                    ? "0" + verifiedPhone.substring(3)
                    : verifiedPhone;

            User user = userRepository.findByPhoneNumberAndIsDeletedFalse(localPhone)
                    .or(() -> userRepository.findByPhoneNumberAndIsDeletedFalse(verifiedPhone))
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

            user.setStatus(com.cityfix.backend.model.enums.UserStatus.ACTIVE);
            userRepository.save(user);

            // Sinh JWT token của hệ thống và trả về cho client tương tự luồng verify/login cũ
            String accessToken = tokenService.generateAccessToken(user);
            String refreshToken = tokenService.generateRefreshToken(user);
            return LoginResponse.builder()
                    .accessToken(accessToken)
                    .refreshToken(refreshToken)
                    .build();
        } catch (FirebaseAuthException e) {
            log.error("Firebase verify token failed: {}", e.getMessage());
            throw new AppException(ErrorCode.UNAUTHENTICATED);
        }
    }

    @Override
    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        try {
            // 1. Xác thực và giải mã Firebase ID Token
            FirebaseToken decodedToken = FirebaseAuth.getInstance().verifyIdToken(request.getFirebaseIdToken());
            String verifiedPhone = (String) decodedToken.getClaims().get("phone_number");

            if (verifiedPhone == null || verifiedPhone.isBlank()) {
                throw new AppException(ErrorCode.INVALID_TOKEN);
            }

            // 2. Chuẩn hóa số điện thoại về định dạng local (ví dụ: +84948030249 -> 0948030249)
            String localPhone = verifiedPhone.startsWith("+84")
                    ? "0" + verifiedPhone.substring(3)
                    : verifiedPhone;

            // 3. Tìm kiếm người dùng trong cơ sở dữ liệu
            User user = userRepository.findByPhoneNumberAndIsDeletedFalse(localPhone)
                    .or(() -> userRepository.findByPhoneNumberAndIsDeletedFalse(verifiedPhone))
                    .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

            // 4. Mã hóa mật khẩu mới và lưu
            user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
            userRepository.save(user);

            // 5. Thu hồi toàn bộ Refresh Token cũ của user
            tokenService.revokeAllRefreshTokens(user.getUserId());

        } catch (FirebaseAuthException e) {
            log.error("Firebase token verification failed during password reset: {}", e.getMessage());
            throw new AppException(ErrorCode.UNAUTHENTICATED);
        }
    }

    @Override
    public LoginResponse login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.getEmail());

        if (loginAttemptService != null) {
            long remainingLockSeconds = loginAttemptService.getLockRemainingSeconds(normalizedEmail);
            if (remainingLockSeconds > 0) {
                throw new AppException(
                        ErrorCode.ACCOUNT_TEMPORARILY_LOCKED,
                        "Tài khoản tạm thời bị khóa do nhập sai mật khẩu quá nhiều lần. Vui lòng thử lại sau "
                                + remainingLockSeconds + " giây."
                );
            }
        }

        User user = userRepository.findByEmailAndIsDeletedFalse(normalizedEmail)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (user.getStatus() == com.cityfix.backend.model.enums.UserStatus.BLOCKED) {
            throw new AppException(ErrorCode.ACCOUNT_BANNED);
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            if (loginAttemptService != null) {
                LoginAttemptService.FailedAttemptResult attemptResult = loginAttemptService.recordFailedAttempt(normalizedEmail);
                if (attemptResult != null) {
                    if (attemptResult.locked()) {
                        throw new AppException(
                                ErrorCode.ACCOUNT_TEMPORARILY_LOCKED,
                                "Bạn đã nhập sai mật khẩu " + attemptResult.maxAttempts()
                                        + " lần liên tiếp. Tài khoản tạm thời bị khóa trong "
                                        + attemptResult.lockDurationMinutes() + " phút."
                        );
                    }
                    throw new AppException(
                            ErrorCode.INVALID_PASSWORD,
                            "Sai mật khẩu. Bạn còn " + attemptResult.remainingAttempts() + " lần thử."
                    );
                }
            }
            throw new AppException(ErrorCode.INVALID_PASSWORD);
        }

        if (loginAttemptService != null) {
            loginAttemptService.resetAttempts(normalizedEmail);
        }

        updateStaffLoginLocationIfPresent(user, request.getLatitude(), request.getLongitude());

        String accessToken = tokenService.generateAccessToken(user);
        String refreshToken = tokenService.generateRefreshToken(user);
        return LoginResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
    }

    @Override
    public LoginResponse loginByPhone(PhoneLoginRequest request) {
        String rawPhone = request.getPhoneNumber().trim();
        String localPhone = normalizeVietnamPhone(rawPhone);

        User user = userRepository.findByPhoneNumberAndIsDeletedFalse(localPhone)
                .or(() -> userRepository.findByPhoneNumberAndIsDeletedFalse(rawPhone))
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.INVALID_PASSWORD);
        }
        if (user.getStatus() == com.cityfix.backend.model.enums.UserStatus.BLOCKED) {
            throw new AppException(ErrorCode.ACCOUNT_BANNED);
        }

        updateStaffLoginLocationIfPresent(user, request.getLatitude(), request.getLongitude());

        String accessToken = tokenService.generateAccessToken(user);
        String refreshToken = tokenService.generateRefreshToken(user);
        return LoginResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
    }

    @Override
    public LoginResponse refreshToken(RefreshTokenRequest request) {
        if (request == null || request.getRefreshToken() == null || request.getRefreshToken().isBlank()) {
            throw new AppException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        String oldRefreshToken = request.getRefreshToken().trim();
        // Refresh Token Rotation nguyên tử: tiêu thụ token cũ ngay trước khi truy vấn DB để chặn race condition
        if (!tokenService.consumeRefreshToken(oldRefreshToken)) {
            throw new AppException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        User user;
        try {
            user = tokenService.extractUser(oldRefreshToken);
        } catch (Exception e) {
            throw new AppException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        if (user == null || user.isDeleted()) {
            throw new AppException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        if (user.getStatus() == com.cityfix.backend.model.enums.UserStatus.BLOCKED) {
            throw new AppException(ErrorCode.ACCOUNT_BANNED);
        }

        String newAccessToken = tokenService.generateAccessToken(user);
        String newRefreshToken = tokenService.generateRefreshToken(user);
        return LoginResponse.builder()
                .accessToken(newAccessToken)
                .refreshToken(newRefreshToken)
                .build();
    }

    @Override
    public void logout(String accessToken) {
        logout(accessToken, null);
    }

    @Override
    public void logout(String accessToken, String refreshToken) {
        if (accessToken != null && !accessToken.isBlank()) {
            tokenService.blacklistToken(accessToken);
        }
        if (refreshToken != null && !refreshToken.isBlank()) {
            tokenService.revokeRefreshToken(refreshToken);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public com.cityfix.backend.model.dto.response.UserProfileResponse getMyProfile() {
        String email = getCurrentUserEmail();
        User user = userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));
        return userMapper.toUserProfileResponse(user);
    }

    @Override
    @Transactional
    public com.cityfix.backend.model.dto.response.UserProfileResponse updateMyProfile(com.cityfix.backend.model.dto.request.UpdateProfileRequest request) {
        String email = getCurrentUserEmail();
        User user = userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        String oldEmail = normalizeEmail(user.getEmail());
        String newEmail = normalizeEmail(request.getEmail());
        boolean emailChanged = newEmail != null && !newEmail.equals(oldEmail);

        if (emailChanged) {
            userRepository.findByEmailAndIsDeletedFalse(newEmail)
                    .ifPresent(existingUser -> {
                        if (!existingUser.getUserId().equals(user.getUserId())) {
                            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
                        }
                    });
            user.setEmail(newEmail);
        }

        userMapper.updateUserFromRequest(request, user);
        userRepository.save(user);

        if (emailChanged) {
            tokenService.revokeAllRefreshTokens(user.getUserId());
            String currentAccessToken = extractCurrentBearerToken();
            if (currentAccessToken != null) {
                tokenService.blacklistToken(currentAccessToken);
            }
        }

        return userMapper.toUserProfileResponse(user);
    }

    @Override
    @Transactional
    public com.cityfix.backend.model.dto.response.UserProfileResponse updateMyPhoneNumber(UpdatePhoneRequest request) {
        String email = getCurrentUserEmail();
        User user = userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (user.getStatus() == com.cityfix.backend.model.enums.UserStatus.BLOCKED) {
            throw new AppException(ErrorCode.ACCOUNT_BANNED);
        }

        try {
            FirebaseToken decodedToken = FirebaseAuth.getInstance().verifyIdToken(request.getFirebaseIdToken());
            String verifiedPhone = (String) decodedToken.getClaims().get("phone_number");

            if (verifiedPhone == null || verifiedPhone.isBlank()) {
                throw new AppException(ErrorCode.INVALID_TOKEN);
            }

            String trimmedVerifiedPhone = verifiedPhone.trim();
            String localPhone = normalizeVietnamPhone(trimmedVerifiedPhone);

            if (localPhone.equals(user.getPhoneNumber()) || trimmedVerifiedPhone.equals(user.getPhoneNumber())) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Số điện thoại mới không được trùng với số điện thoại hiện tại");
            }

            userRepository.findByPhoneNumberAndIsDeletedFalse(localPhone)
                    .or(() -> userRepository.findByPhoneNumberAndIsDeletedFalse(trimmedVerifiedPhone))
                    .or(() -> userRepository.findByPhoneNumber(localPhone))
                    .ifPresent(existingUser -> {
                        if (!existingUser.getUserId().equals(user.getUserId())) {
                            throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
                        }
                    });

            user.setPhoneNumber(localPhone);
            userRepository.save(user);
            return userMapper.toUserProfileResponse(user);
        } catch (FirebaseAuthException e) {
            log.error("Firebase verify token failed during phone update: {}", e.getMessage());
            throw new AppException(ErrorCode.UNAUTHENTICATED);
        }
    }

    @Override
    @Transactional
    public TemporaryLocationResponse updateTemporaryLocation(UpdateTemporaryLocationRequest request) {
        String email = getCurrentUserEmail();
        User user = userRepository.findByEmailAndIsDeletedFalse(email)
                .orElseThrow(() -> new AppException(ErrorCode.ACCOUNT_NOT_FOUND));

        if (user.getStatus() == com.cityfix.backend.model.enums.UserStatus.BLOCKED) {
            throw new AppException(ErrorCode.ACCOUNT_BANNED);
        }

        double newLat = request.getLatitude();
        double newLng = request.getLongitude();
        LocalDateTime now = LocalDateTime.now();

        double minDistanceMeters = locationProperties != null ? locationProperties.getMinUpdateDistanceMeters() : 100.0;
        long minIntervalMinutes = locationProperties != null ? locationProperties.getMinUpdateIntervalMinutes() : 5L;

        Optional<UserTemporaryAddress> existingOpt = userTemporaryAddressRepository.findById(user.getUserId());
        if (existingOpt.isPresent()) {
            UserTemporaryAddress existing = existingOpt.get();
            if (existing.getLatitude() != null && existing.getLongitude() != null && existing.getUpdatedAt() != null) {
                double distanceMeters = GeoUtils.haversineMeters(
                        existing.getLatitude(), existing.getLongitude(), newLat, newLng
                );
                long elapsedSeconds = Duration.between(existing.getUpdatedAt(), now).getSeconds();
                if (distanceMeters < minDistanceMeters && elapsedSeconds < minIntervalMinutes * 60L) {
                    return TemporaryLocationResponse.builder()
                            .latitude(existing.getLatitude())
                            .longitude(existing.getLongitude())
                            .province(existing.getProvince())
                            .ward(existing.getWard())
                            .updatedAt(existing.getUpdatedAt())
                            .updated(false)
                            .build();
                }
            }
        }

        String province = null;
        String ward = null;
        if (locationService != null) {
            LocationBoundary boundary = locationService.getBoundaryFromCoordinates(newLat, newLng);
            if (boundary != null) {
                province = (boundary.getProvince() != null && !boundary.getProvince().isBlank())
                        ? boundary.getProvince().trim()
                        : null;
                ward = (boundary.getWard() != null && !boundary.getWard().isBlank())
                        ? boundary.getWard().trim()
                        : null;
            }
        }

        userTemporaryAddressRepository.upsertTemporaryLocation(
                user.getUserId(), newLat, newLng, province, ward, now
        );

        return TemporaryLocationResponse.builder()
                .latitude(newLat)
                .longitude(newLng)
                .province(province)
                .ward(ward)
                .updatedAt(now)
                .updated(true)
                .build();
    }

    private void updateStaffLoginLocationIfPresent(User user, Double latitude, Double longitude) {
        if (user == null || latitude == null || longitude == null) {
            return;
        }
        if (user.getRole() == null || user.getRole().getRoleName() == null) {
            return;
        }
        String roleName = user.getRole().getRoleName().trim().toUpperCase(Locale.ROOT);
        if (!"STAFF".equals(roleName) && !"ROLE_STAFF".equals(roleName)) {
            return;
        }
        Point point = GEOMETRY_FACTORY.createPoint(new Coordinate(longitude, latitude));
        point.setSRID(4326);
        user.setLastLoginLocation(point);
        userRepository.save(user);
    }

    private String normalizeEmail(String rawEmail) {
        if (rawEmail == null) {
            return null;
        }
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    private String extractCurrentBearerToken() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            String authHeader = attrs.getRequest().getHeader("Authorization");
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                String token = authHeader.substring(7).trim();
                return token.isEmpty() ? null : token;
            }
        }
        return null;
    }

    private String normalizeVietnamPhone(String rawPhone) {
        if (rawPhone == null) {
            return null;
        }
        String trimmed = rawPhone.trim();
        return trimmed.startsWith("+84") ? "0" + trimmed.substring(3) : trimmed;
    }

    private String getCurrentUserEmail() {
        return SecurityUtils.getCurrentUserEmail();
    }
}
