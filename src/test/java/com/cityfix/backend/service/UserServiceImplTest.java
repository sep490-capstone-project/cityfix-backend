package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.mapper.UserMapper;
import com.cityfix.backend.model.dto.request.LoginRequest;
import com.cityfix.backend.model.dto.request.UserRegisterRequest;
import com.cityfix.backend.model.dto.response.LoginResponse;
import com.cityfix.backend.model.dto.response.UserRegisterResponse;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.UserRole;
import com.cityfix.backend.model.enums.UserStatus;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserMapper userMapper;

    @Mock
    private com.cityfix.backend.repository.RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private TokenService tokenService;

    @Mock
    private OtpService otpService;

    @Mock
    private EmailService emailService;

    @Mock
    private com.cityfix.backend.repository.UserTemporaryAddressRepository userTemporaryAddressRepository;

    @Mock
    private LocationService locationService;

    @Mock
    private com.cityfix.backend.config.LocationProperties locationProperties;

    @Mock
    private LoginAttemptService loginAttemptService;

    @InjectMocks
    private UserServiceImpl userService;

    private UserRegisterRequest registerRequest;
    private User mockUser;

    @BeforeEach
    void setUp() {
        registerRequest = UserRegisterRequest.builder()
                .email("nguyenvana@gmail.com")
                .password("password123")
                .fullName("Nguyen Van A")
                .phoneNumber("0912345678")
                .build();

        mockUser = new User();
        mockUser.setUserId(UUID.randomUUID());
        mockUser.setEmail("nguyenvana@gmail.com");
        mockUser.setPasswordHash("encodedPassword123");
        mockUser.setFullName("Nguyen Van A");
        mockUser.setPhoneNumber("0912345678");
        mockUser.setRole(new com.cityfix.backend.model.entity.Role(java.util.UUID.randomUUID(), "RESIDENT"));
        mockUser.setStatus(UserStatus.ACTIVE);
    }

    @Test
    @DisplayName("registerCustomer_validRequest_savesUserAndSendsOtp: Luồng đăng ký thành công")
    void registerCustomer_validRequest_savesUserAndSendsOtp() {
        when(userRepository.findByEmail("nguyenvana@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0912345678")).thenReturn(Optional.empty());
        when(userMapper.toUser(any(UserRegisterRequest.class))).thenReturn(mockUser);
        when(passwordEncoder.encode("password123")).thenReturn("encodedPassword123");
        when(roleRepository.findByRoleName("RESIDENT")).thenReturn(Optional.of(mockUser.getRole()));
        when(userRepository.save(any(User.class))).thenReturn(mockUser);
        when(otpService.generateAndStore("nguyenvana@gmail.com")).thenReturn("123456");
        doNothing().when(emailService).sendOtpEmail("nguyenvana@gmail.com", "123456");

        UserRegisterResponse expectedResponse = UserRegisterResponse.builder()
                .id(mockUser.getUserId())
                .email("nguyenvana@gmail.com")
                .fullName("Nguyen Van A")
                .role("RESIDENT")
                .status(UserStatus.BLOCKED)
                .createdAt(LocalDateTime.now())
                .nextStep("VERIFY_PHONE")
                .build();


        when(userMapper.toCustomerRegisterResponse(any(User.class))).thenReturn(expectedResponse);

        UserRegisterResponse actualResponse = userService.registerUser(registerRequest);

        assertThat(actualResponse).isNotNull();
        assertThat(actualResponse.getEmail()).isEqualTo("nguyenvana@gmail.com");
        assertThat(actualResponse.getNextStep()).isEqualTo("VERIFY_PHONE");

        verify(passwordEncoder, times(1)).encode("password123");
        verify(userRepository, times(1)).save(any(User.class));
        // [LEGACY EMAIL OTP - COMMENTED OUT FOR FIREBASE PHONE AUTH MIGRATION]
        // verify(otpService, times(1)).generateAndStore("nguyenvana@gmail.com");
        // verify(emailService, times(1)).sendOtpEmail("nguyenvana@gmail.com", "123456");
    }

    @Test
    @DisplayName("registerCustomer_duplicateEmail_throwsConflict: Trùng email ném ra EMAIL_ALREADY_EXISTS")
    void registerCustomer_duplicateEmail_throwsConflict() {
        when(userRepository.findByEmail("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));

        assertThatThrownBy(() -> userService.registerUser(registerRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);

        verify(userRepository, never()).save(any());
        verify(otpService, never()).generateAndStore(any());
    }

    @Test
    @DisplayName("registerCustomer_duplicatePhone_throwsConflict: Trùng SĐT ném ra PHONE_ALREADY_EXISTS")
    void registerCustomer_duplicatePhone_throwsConflict() {
        when(userRepository.findByEmail("nguyenvana@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0912345678")).thenReturn(Optional.of(mockUser));

        assertThatThrownBy(() -> userService.registerUser(registerRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_ALREADY_EXISTS);

        verify(userRepository, never()).save(any());
        verify(otpService, never()).generateAndStore(any());
    }

    @Test
    @DisplayName("login_validCredentials_returnsTokenResponse: Đăng nhập thành công trả về cặp token")
    void login_validCredentials_returnsTokenResponse() {
        LoginRequest loginRequest = LoginRequest.builder()
                .email("nguyenvana@gmail.com")
                .password("password123")
                .build();

        when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("password123", "encodedPassword123")).thenReturn(true);
        when(tokenService.generateAccessToken(mockUser)).thenReturn("access-token-123");
        when(tokenService.generateRefreshToken(mockUser)).thenReturn("refresh-token-123");

        LoginResponse loginResponse = userService.login(loginRequest);

        assertThat(loginResponse).isNotNull();
        assertThat(loginResponse.getAccessToken()).isEqualTo("access-token-123");
        assertThat(loginResponse.getRefreshToken()).isEqualTo("refresh-token-123");

        verify(tokenService, times(1)).generateAccessToken(mockUser);
        verify(tokenService, times(1)).generateRefreshToken(mockUser);
    }

    @Test
    @DisplayName("login_wrongPassword_throwsUnauthorized: Sai mật khẩu ném INVALID_PASSWORD")
    void login_wrongPassword_throwsUnauthorized() {
        LoginRequest loginRequest = LoginRequest.builder()
                .email("nguyenvana@gmail.com")
                .password("wrongpassword")
                .build();

        when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("wrongpassword", "encodedPassword123")).thenReturn(false);

        assertThatThrownBy(() -> userService.login(loginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PASSWORD);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("login_nonExistentEmail_throwsAccountNotFound")
    void login_nonExistentEmail_throwsAccountNotFound() {
        LoginRequest loginRequest = LoginRequest.builder()
                .email("unknown@gmail.com")
                .password("password123")
                .build();

        when(userRepository.findByEmailAndIsDeletedFalse("unknown@gmail.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.login(loginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("login_softDeletedAccount_throwsAccountNotFound")
    void login_softDeletedAccount_throwsAccountNotFound() {
        LoginRequest loginRequest = LoginRequest.builder()
                .email("deleted@gmail.com")
                .password("password123")
                .build();

        when(userRepository.findByEmailAndIsDeletedFalse("deleted@gmail.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.login(loginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("login_blockedUser_throwsAccountBanned")
    void login_blockedUser_throwsAccountBanned() {
        mockUser.setStatus(UserStatus.BLOCKED);
        LoginRequest loginRequest = LoginRequest.builder()
                .email("nguyenvana@gmail.com")
                .password("password123")
                .build();

        when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("password123", "encodedPassword123")).thenReturn(true);

        assertThatThrownBy(() -> userService.login(loginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_BANNED);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("loginByPhone_validLocalAndE164Credentials_returnsTokenResponse")
    void loginByPhone_validLocalAndE164Credentials_returnsTokenResponse() {
        com.cityfix.backend.model.dto.request.PhoneLoginRequest phoneLoginRequest =
                com.cityfix.backend.model.dto.request.PhoneLoginRequest.builder()
                        .phoneNumber("+84912345678")
                        .password("password123")
                        .build();

        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("password123", "encodedPassword123")).thenReturn(true);
        when(tokenService.generateAccessToken(mockUser)).thenReturn("access-token-phone");
        when(tokenService.generateRefreshToken(mockUser)).thenReturn("refresh-token-phone");

        LoginResponse loginResponse = userService.loginByPhone(phoneLoginRequest);

        assertThat(loginResponse).isNotNull();
        assertThat(loginResponse.getAccessToken()).isEqualTo("access-token-phone");
        assertThat(loginResponse.getRefreshToken()).isEqualTo("refresh-token-phone");
        verify(tokenService, times(1)).generateAccessToken(mockUser);
        verify(tokenService, times(1)).generateRefreshToken(mockUser);
    }

    @Test
    @DisplayName("loginByPhone_nonExistentPhone_throwsAccountNotFound")
    void loginByPhone_nonExistentPhone_throwsAccountNotFound() {
        com.cityfix.backend.model.dto.request.PhoneLoginRequest phoneLoginRequest =
                com.cityfix.backend.model.dto.request.PhoneLoginRequest.builder()
                        .phoneNumber("0999888777")
                        .password("password123")
                        .build();

        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0999888777")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.loginByPhone(phoneLoginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("loginByPhone_wrongPassword_throwsInvalidPassword")
    void loginByPhone_wrongPassword_throwsInvalidPassword() {
        com.cityfix.backend.model.dto.request.PhoneLoginRequest phoneLoginRequest =
                com.cityfix.backend.model.dto.request.PhoneLoginRequest.builder()
                        .phoneNumber("0912345678")
                        .password("wrongpassword")
                        .build();

        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("wrongpassword", "encodedPassword123")).thenReturn(false);

        assertThatThrownBy(() -> userService.loginByPhone(phoneLoginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_PASSWORD);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("loginByPhone_blockedUser_throwsAccountBanned")
    void loginByPhone_blockedUser_throwsAccountBanned() {
        mockUser.setStatus(UserStatus.BLOCKED);
        com.cityfix.backend.model.dto.request.PhoneLoginRequest phoneLoginRequest =
                com.cityfix.backend.model.dto.request.PhoneLoginRequest.builder()
                        .phoneNumber("0912345678")
                        .password("password123")
                        .build();

        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("password123", "encodedPassword123")).thenReturn(true);

        assertThatThrownBy(() -> userService.loginByPhone(phoneLoginRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_BANNED);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("logout_callsTokenServiceBlacklist: Đăng xuất gọi đúng phương thức vô hiệu hóa token")
    void logout_callsTokenServiceBlacklist() {
        String token = "jwt-access-token-xyz";

        doNothing().when(tokenService).blacklistToken(token);

        userService.logout(token);

        verify(tokenService, times(1)).blacklistToken(token);
    }

    @Test
    @DisplayName("logout_nullOrBlankToken_doesNotCallTokenService")
    void logout_nullOrBlankToken_doesNotCallTokenService() {
        userService.logout(null);
        userService.logout("   ");
        userService.logout("   ", "   ");

        verify(tokenService, never()).blacklistToken(any());
        verify(tokenService, never()).revokeRefreshToken(any());
    }

    @Test
    @DisplayName("getMyProfile_authenticatedUser_returnsProfileResponse")
    void getMyProfile_authenticatedUser_returnsProfileResponse() {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.response.UserProfileResponse profileResponse =
                com.cityfix.backend.model.dto.response.UserProfileResponse.builder()
                        .email("nguyenvana@gmail.com")
                        .roleName("USER")
                        .fullName("Nguyen Van A")
                        .phoneNumber("0912345678")
                        .build();

        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));
        when(userMapper.toUserProfileResponse(mockUser)).thenReturn(profileResponse);

        com.cityfix.backend.model.dto.response.UserProfileResponse result = userService.getMyProfile();

        assertThat(result).isNotNull();
        assertThat(result.getFullName()).isEqualTo("Nguyen Van A");
        assertThat(result.getPhoneNumber()).isEqualTo("0912345678");

        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("getMyProfile_accountNotFound_throwsAccountNotFound")
    void getMyProfile_accountNotFound_throwsAccountNotFound() {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.empty());

        try {
            assertThatThrownBy(() -> userService.getMyProfile())
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("getMyProfile_unauthenticated_throwsUnauthenticated")
    void getMyProfile_unauthenticated_throwsUnauthenticated() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> userService.getMyProfile())
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);
    }

    @Test
    @DisplayName("updateMyProfile_validRequest_updatesAndReturnsProfile")
    void updateMyProfile_validRequest_updatesAndReturnsProfile() {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdateProfileRequest updateRequest =
                com.cityfix.backend.model.dto.request.UpdateProfileRequest.builder()
                        .fullName("Nguyen Van B")
                        .address("123 Le Loi")
                        .province("TP.HCM")
                        .ward("Phuong 1")
                        .build();

        com.cityfix.backend.model.dto.response.UserProfileResponse updatedResponse =
                com.cityfix.backend.model.dto.response.UserProfileResponse.builder()
                        .email("nguyenvana@gmail.com")
                        .roleName("USER")
                        .fullName("Nguyen Van B")
                        .phoneNumber("0912345678")
                        .address("123 Le Loi")
                        .province("TP.HCM")
                        .ward("Phuong 1")
                        .build();

        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));
        when(userMapper.toUserProfileResponse(mockUser)).thenReturn(updatedResponse);

        com.cityfix.backend.model.dto.response.UserProfileResponse result = userService.updateMyProfile(updateRequest);

        assertThat(result).isNotNull();
        assertThat(result.getFullName()).isEqualTo("Nguyen Van B");
        assertThat(result.getPhoneNumber()).isEqualTo("0912345678");

        verify(userMapper, times(1)).updateUserFromRequest(updateRequest, mockUser);
        verify(userRepository, times(1)).save(mockUser);
        verify(userRepository, never()).findByPhoneNumber(anyString());

        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("updateMyProfile_unauthenticated_throwsUnauthenticated")
    void updateMyProfile_unauthenticated_throwsUnauthenticated() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();

        com.cityfix.backend.model.dto.request.UpdateProfileRequest updateRequest =
                com.cityfix.backend.model.dto.request.UpdateProfileRequest.builder()
                        .fullName("Nguyen Van A")
                        .address("123 Le Loi")
                        .province("TP.HCM")
                        .ward("Phuong 1")
                        .build();

        assertThatThrownBy(() -> userService.updateMyProfile(updateRequest))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHENTICATED);

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateMyPhoneNumber_validFirebaseToken_updatesPhoneNumberAndReturnsProfile")
    void updateMyPhoneNumber_validFirebaseToken_updatesPhoneNumberAndReturnsProfile() throws Exception {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("valid-firebase-new-phone-token")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84987654321"));
        when(mockFirebaseAuth.verifyIdToken("valid-firebase-new-phone-token")).thenReturn(mockFirebaseToken);

        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0987654321")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("+84987654321")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0987654321")).thenReturn(Optional.empty());

        com.cityfix.backend.model.dto.response.UserProfileResponse updatedResponse =
                com.cityfix.backend.model.dto.response.UserProfileResponse.builder()
                        .email("nguyenvana@gmail.com")
                        .fullName("Nguyen Van A")
                        .phoneNumber("0987654321")
                        .build();
        when(userMapper.toUserProfileResponse(mockUser)).thenReturn(updatedResponse);

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            com.cityfix.backend.model.dto.response.UserProfileResponse result =
                    userService.updateMyPhoneNumber(phoneRequest);

            assertThat(result).isNotNull();
            assertThat(result.getPhoneNumber()).isEqualTo("0987654321");
            assertThat(mockUser.getPhoneNumber()).isEqualTo("0987654321");
            verify(userRepository, times(1)).save(mockUser);
            verifyNoInteractions(emailService);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyPhoneNumber_samePhoneNumberAsCurrentUser_throwsInvalidRequest")
    void updateMyPhoneNumber_samePhoneNumberAsCurrentUser_throwsInvalidRequest() throws Exception {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("same-phone-firebase-token")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84912345678"));
        when(mockFirebaseAuth.verifyIdToken("same-phone-firebase-token")).thenReturn(mockFirebaseToken);
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.updateMyPhoneNumber(phoneRequest))
                    .isInstanceOf(AppException.class)
                    .satisfies(e -> {
                        AppException appEx = (AppException) e;
                        assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                        assertThat(appEx.getMessage()).isEqualTo("Số điện thoại mới không được trùng với số điện thoại hiện tại");
                    });

            verify(userRepository, never()).save(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyPhoneNumber_duplicatePhoneBelongingToAnotherUser_throwsPhoneAlreadyExists")
    void updateMyPhoneNumber_duplicatePhoneBelongingToAnotherUser_throwsPhoneAlreadyExists() throws Exception {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        User otherUser = new User();
        otherUser.setUserId(UUID.randomUUID());
        otherUser.setPhoneNumber("0999888777");

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("duplicate-phone-firebase-token")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84999888777"));
        when(mockFirebaseAuth.verifyIdToken("duplicate-phone-firebase-token")).thenReturn(mockFirebaseToken);
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0999888777")).thenReturn(Optional.of(otherUser));

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.updateMyPhoneNumber(phoneRequest))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.PHONE_ALREADY_EXISTS);

            verify(userRepository, never()).save(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyPhoneNumber_missingPhoneClaim_throwsInvalidToken")
    void updateMyPhoneNumber_missingPhoneClaim_throwsInvalidToken() throws Exception {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("token-without-phone")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Collections.emptyMap());
        when(mockFirebaseAuth.verifyIdToken("token-without-phone")).thenReturn(mockFirebaseToken);
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.updateMyPhoneNumber(phoneRequest))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_TOKEN);

            verify(userRepository, never()).save(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyPhoneNumber_firebaseAuthException_throwsUnauthenticated")
    void updateMyPhoneNumber_firebaseAuthException_throwsUnauthenticated() throws Exception {
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("expired-firebase-token")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseAuthException mockEx = mock(com.google.firebase.auth.FirebaseAuthException.class);
        when(mockFirebaseAuth.verifyIdToken("expired-firebase-token")).thenThrow(mockEx);
        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.updateMyPhoneNumber(phoneRequest))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.UNAUTHENTICATED);

            verify(userRepository, never()).save(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyPhoneNumber_blockedUser_throwsAccountBanned")
    void updateMyPhoneNumber_blockedUser_throwsAccountBanned() {
        mockUser.setStatus(UserStatus.BLOCKED);
        org.springframework.security.core.Authentication auth = mock(org.springframework.security.core.Authentication.class);
        when(auth.getPrincipal()).thenReturn(mockUser);
        when(auth.isAuthenticated()).thenReturn(true);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);

        com.cityfix.backend.model.dto.request.UpdatePhoneRequest phoneRequest =
                com.cityfix.backend.model.dto.request.UpdatePhoneRequest.builder()
                        .firebaseIdToken("valid-firebase-token")
                        .build();

        when(userRepository.findByEmailAndIsDeletedFalse(anyString())).thenReturn(Optional.of(mockUser));

        try {
            assertThatThrownBy(() -> userService.updateMyPhoneNumber(phoneRequest))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ACCOUNT_BANNED);

            verify(userRepository, never()).save(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("verifyPhoneByFirebaseToken_validE164Phone_activatesUserAndReturnsTokens")
    void verifyPhoneByFirebaseToken_validE164Phone_activatesUserAndReturnsTokens() throws Exception {
        mockUser.setStatus(UserStatus.BLOCKED);
        mockUser.setPhoneNumber("0912345678");

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);

        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84912345678"));
        when(mockFirebaseAuth.verifyIdToken("valid-firebase-token")).thenReturn(mockFirebaseToken);
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.of(mockUser));
        when(tokenService.generateAccessToken(mockUser)).thenReturn("jwt-access-token");
        when(tokenService.generateRefreshToken(mockUser)).thenReturn("jwt-refresh-token");

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            LoginResponse result = userService.verifyPhoneByFirebaseToken("valid-firebase-token");

            assertThat(result).isNotNull();
            assertThat(result.getAccessToken()).isEqualTo("jwt-access-token");
            assertThat(result.getRefreshToken()).isEqualTo("jwt-refresh-token");
            assertThat(mockUser.getStatus()).isEqualTo(UserStatus.ACTIVE);
            verify(userRepository).save(mockUser);
        }
    }

    @Test
    @DisplayName("verifyPhoneByFirebaseToken_missingPhoneClaim_throwsInvalidToken")
    void verifyPhoneByFirebaseToken_missingPhoneClaim_throwsInvalidToken() throws Exception {
        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);

        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Collections.emptyMap());
        when(mockFirebaseAuth.verifyIdToken("token-without-phone")).thenReturn(mockFirebaseToken);

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.verifyPhoneByFirebaseToken("token-without-phone"))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_TOKEN);
        }
    }

    @Test
    @DisplayName("verifyPhoneByFirebaseToken_firebaseAuthException_throwsUnauthenticated")
    void verifyPhoneByFirebaseToken_firebaseAuthException_throwsUnauthenticated() throws Exception {
        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseAuthException mockEx = mock(com.google.firebase.auth.FirebaseAuthException.class);
        when(mockFirebaseAuth.verifyIdToken("expired-firebase-token")).thenThrow(mockEx);

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.verifyPhoneByFirebaseToken("expired-firebase-token"))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.UNAUTHENTICATED);
        }
    }

    @Test
    @DisplayName("verifyPhoneByFirebaseToken_phoneNotFoundInDatabase_throwsUserNotFound")
    void verifyPhoneByFirebaseToken_phoneNotFoundInDatabase_throwsUserNotFound() throws Exception {
        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);

        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84912345678"));
        when(mockFirebaseAuth.verifyIdToken("valid-token-unknown-phone")).thenReturn(mockFirebaseToken);
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("+84912345678")).thenReturn(Optional.empty());

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.verifyPhoneByFirebaseToken("valid-token-unknown-phone"))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.USER_NOT_FOUND);
        }
    }

    @Test
    @DisplayName("resetPassword_validFirebaseToken_encodesAndSavesNewPassword")
    void resetPassword_validFirebaseToken_encodesAndSavesNewPassword() throws Exception {
        mockUser.setPhoneNumber("0912345678");
        com.cityfix.backend.model.dto.request.ResetPasswordRequest resetRequest =
                com.cityfix.backend.model.dto.request.ResetPasswordRequest.builder()
                        .firebaseIdToken("valid-firebase-reset-token")
                        .newPassword("newSecret123")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);

        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84912345678"));
        when(mockFirebaseAuth.verifyIdToken("valid-firebase-reset-token")).thenReturn(mockFirebaseToken);
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.encode("newSecret123")).thenReturn("encodedNewSecret123");

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            userService.resetPassword(resetRequest);

            assertThat(mockUser.getPasswordHash()).isEqualTo("encodedNewSecret123");
            verify(passwordEncoder).encode("newSecret123");
            verify(userRepository).save(mockUser);
            verify(tokenService).revokeAllRefreshTokens(mockUser.getUserId());
        }
    }

    @Test
    @DisplayName("resetPassword_missingPhoneClaimOrInvalidToken_throwsInvalidTokenOrUnauthenticated")
    void resetPassword_missingPhoneClaimOrInvalidToken_throwsInvalidTokenOrUnauthenticated() throws Exception {
        com.cityfix.backend.model.dto.request.ResetPasswordRequest missingPhoneReq =
                com.cityfix.backend.model.dto.request.ResetPasswordRequest.builder()
                        .firebaseIdToken("token-no-phone")
                        .newPassword("newSecret123")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Collections.emptyMap());
        when(mockFirebaseAuth.verifyIdToken("token-no-phone")).thenReturn(mockFirebaseToken);

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.resetPassword(missingPhoneReq))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_TOKEN);
        }
    }

    @Test
    @DisplayName("resetPassword_phoneNotFoundInDatabase_throwsUserNotFound")
    void resetPassword_phoneNotFoundInDatabase_throwsUserNotFound() throws Exception {
        com.cityfix.backend.model.dto.request.ResetPasswordRequest resetRequest =
                com.cityfix.backend.model.dto.request.ResetPasswordRequest.builder()
                        .firebaseIdToken("valid-token-unknown-user")
                        .newPassword("newSecret123")
                        .build();

        com.google.firebase.auth.FirebaseAuth mockFirebaseAuth = mock(com.google.firebase.auth.FirebaseAuth.class);
        com.google.firebase.auth.FirebaseToken mockFirebaseToken = mock(com.google.firebase.auth.FirebaseToken.class);
        when(mockFirebaseToken.getClaims()).thenReturn(java.util.Map.of("phone_number", "+84912345678"));
        when(mockFirebaseAuth.verifyIdToken("valid-token-unknown-user")).thenReturn(mockFirebaseToken);
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("0912345678")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumberAndIsDeletedFalse("+84912345678")).thenReturn(Optional.empty());

        try (org.mockito.MockedStatic<com.google.firebase.auth.FirebaseAuth> firebaseAuthStatic =
                     mockStatic(com.google.firebase.auth.FirebaseAuth.class)) {
            firebaseAuthStatic.when(com.google.firebase.auth.FirebaseAuth::getInstance).thenReturn(mockFirebaseAuth);

            assertThatThrownBy(() -> userService.resetPassword(resetRequest))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.USER_NOT_FOUND);
        }
    }

    @Test
    @DisplayName("refreshToken_validActiveToken_consumesAtomicallyAndReturnsNewTokenPair")
    void refreshToken_validActiveToken_consumesAtomicallyAndReturnsNewTokenPair() {
        com.cityfix.backend.model.dto.request.RefreshTokenRequest request =
                com.cityfix.backend.model.dto.request.RefreshTokenRequest.builder()
                        .refreshToken("old-refresh-token")
                        .build();

        when(tokenService.consumeRefreshToken("old-refresh-token")).thenReturn(true);
        when(tokenService.extractUser("old-refresh-token")).thenReturn(mockUser);
        when(tokenService.generateAccessToken(mockUser)).thenReturn("new-access-token");
        when(tokenService.generateRefreshToken(mockUser)).thenReturn("new-refresh-token");

        LoginResponse response = userService.refreshToken(request);

        assertThat(response).isNotNull();
        assertThat(response.getAccessToken()).isEqualTo("new-access-token");
        assertThat(response.getRefreshToken()).isEqualTo("new-refresh-token");
        verify(tokenService, times(1)).consumeRefreshToken("old-refresh-token");
        verify(tokenService, never()).revokeRefreshToken(any());
        verify(tokenService).generateAccessToken(mockUser);
        verify(tokenService).generateRefreshToken(mockUser);
    }

    @Test
    @DisplayName("refreshToken_inactiveOrAlreadyConsumedToken_throwsInvalidRefreshToken")
    void refreshToken_inactiveOrAlreadyConsumedToken_throwsInvalidRefreshToken() {
        com.cityfix.backend.model.dto.request.RefreshTokenRequest request =
                com.cityfix.backend.model.dto.request.RefreshTokenRequest.builder()
                        .refreshToken("revoked-refresh-token")
                        .build();

        when(tokenService.consumeRefreshToken("revoked-refresh-token")).thenReturn(false);

        assertThatThrownBy(() -> userService.refreshToken(request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN);

        verify(tokenService, never()).extractUser(any());
        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("refreshToken_blockedUser_throwsAccountBannedAfterAtomicConsume")
    void refreshToken_blockedUser_throwsAccountBannedAfterAtomicConsume() {
        mockUser.setStatus(UserStatus.BLOCKED);
        com.cityfix.backend.model.dto.request.RefreshTokenRequest request =
                com.cityfix.backend.model.dto.request.RefreshTokenRequest.builder()
                        .refreshToken("valid-refresh-token")
                        .build();

        when(tokenService.consumeRefreshToken("valid-refresh-token")).thenReturn(true);
        when(tokenService.extractUser("valid-refresh-token")).thenReturn(mockUser);

        assertThatThrownBy(() -> userService.refreshToken(request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_BANNED);

        verify(tokenService, times(1)).consumeRefreshToken("valid-refresh-token");
        verify(tokenService, never()).revokeRefreshToken(any());
        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("refreshToken_userNotFoundOrSoftDeleted_throwsInvalidRefreshToken")
    void refreshToken_userNotFoundOrSoftDeleted_throwsInvalidRefreshToken() {
        mockUser.setDeleted(true);
        com.cityfix.backend.model.dto.request.RefreshTokenRequest request =
                com.cityfix.backend.model.dto.request.RefreshTokenRequest.builder()
                        .refreshToken("valid-refresh-token")
                        .build();

        when(tokenService.consumeRefreshToken("valid-refresh-token")).thenReturn(true);
        when(tokenService.extractUser("valid-refresh-token")).thenReturn(mockUser);

        assertThatThrownBy(() -> userService.refreshToken(request))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN);

        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("logout_withAccessAndRefreshToken_blacklistsAccessAndRevokesRefresh")
    void logout_withAccessAndRefreshToken_blacklistsAccessAndRevokesRefresh() {
        userService.logout("access-token-123", "refresh-token-456");

        verify(tokenService).blacklistToken("access-token-123");
        verify(tokenService).revokeRefreshToken("refresh-token-456");
    }

    @Test
    @DisplayName("updateTemporaryLocation_within100mAndWithin5Min_skipsPostGisAndDbWrite")
    void updateTemporaryLocation_within100mAndWithin5Min_skipsPostGisAndDbWrite() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        try {
            when(userRepository.findByEmailAndIsDeletedFalse(mockUser.getEmail())).thenReturn(Optional.of(mockUser));
            when(locationProperties.getMinUpdateDistanceMeters()).thenReturn(100.0);
            when(locationProperties.getMinUpdateIntervalMinutes()).thenReturn(5L);

            LocalDateTime twoMinsAgo = LocalDateTime.now().minusMinutes(2);
            com.cityfix.backend.model.entity.UserTemporaryAddress existing =
                    com.cityfix.backend.model.entity.UserTemporaryAddress.builder()
                            .userId(mockUser.getUserId())
                            .latitude(10.7769)
                            .longitude(106.7009)
                            .province("Thành phố Hồ Chí Minh")
                            .ward("Phường Bến Nghé")
                            .updatedAt(twoMinsAgo)
                            .build();
            when(userTemporaryAddressRepository.findById(mockUser.getUserId())).thenReturn(Optional.of(existing));

            com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest req =
                    com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest.builder()
                            .latitude(10.7770) // ~11m away
                            .longitude(106.7009)
                            .build();

            com.cityfix.backend.model.dto.response.TemporaryLocationResponse response = userService.updateTemporaryLocation(req);

            assertThat(response.isUpdated()).isFalse();
            assertThat(response.getWard()).isEqualTo("Phường Bến Nghé");
            verify(locationService, never()).getBoundaryFromCoordinates(any(), any());
            verify(userTemporaryAddressRepository, never()).upsertTemporaryLocation(any(), any(), any(), any(), any(), any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateTemporaryLocation_movedOver100m_queriesBoundaryAndUpserts")
    void updateTemporaryLocation_movedOver100m_queriesBoundaryAndUpserts() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        try {
            when(userRepository.findByEmailAndIsDeletedFalse(mockUser.getEmail())).thenReturn(Optional.of(mockUser));
            when(locationProperties.getMinUpdateDistanceMeters()).thenReturn(100.0);
            when(locationProperties.getMinUpdateIntervalMinutes()).thenReturn(5L);

            com.cityfix.backend.model.entity.UserTemporaryAddress existing =
                    com.cityfix.backend.model.entity.UserTemporaryAddress.builder()
                            .userId(mockUser.getUserId())
                            .latitude(10.7769)
                            .longitude(106.7009)
                            .updatedAt(LocalDateTime.now().minusMinutes(1))
                            .build();
            when(userTemporaryAddressRepository.findById(mockUser.getUserId())).thenReturn(Optional.of(existing));
            when(locationService.getBoundaryFromCoordinates(10.7800, 106.7009))
                    .thenReturn(com.cityfix.backend.model.dto.response.LocationBoundary.builder()
                            .province("Thành phố Hồ Chí Minh")
                            .ward("Đặc khu Côn Đảo")
                            .build());

            com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest req =
                    com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest.builder()
                            .latitude(10.7800) // ~345m away
                            .longitude(106.7009)
                            .build();

            com.cityfix.backend.model.dto.response.TemporaryLocationResponse response = userService.updateTemporaryLocation(req);

            assertThat(response.isUpdated()).isTrue();
            assertThat(response.getWard()).isEqualTo("Đặc khu Côn Đảo");
            verify(userTemporaryAddressRepository, times(1)).upsertTemporaryLocation(
                    eq(mockUser.getUserId()), eq(10.7800), eq(106.7009),
                    eq("Thành phố Hồ Chí Minh"), eq("Đặc khu Côn Đảo"), any(LocalDateTime.class)
            );
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateTemporaryLocation_outsideBoundary_savesNullWardAndProvinceWithCoordinates")
    void updateTemporaryLocation_outsideBoundary_savesNullWardAndProvinceWithCoordinates() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        try {
            when(userRepository.findByEmailAndIsDeletedFalse(mockUser.getEmail())).thenReturn(Optional.of(mockUser));
            when(locationProperties.getMinUpdateDistanceMeters()).thenReturn(100.0);
            when(locationProperties.getMinUpdateIntervalMinutes()).thenReturn(5L);
            when(userTemporaryAddressRepository.findById(mockUser.getUserId())).thenReturn(Optional.empty());
            when(locationService.getBoundaryFromCoordinates(10.0, 107.5)).thenReturn(null);

            com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest req =
                    com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest.builder()
                            .latitude(10.0)
                            .longitude(107.5)
                            .build();

            com.cityfix.backend.model.dto.response.TemporaryLocationResponse response = userService.updateTemporaryLocation(req);

            assertThat(response.isUpdated()).isTrue();
            assertThat(response.getProvince()).isNull();
            assertThat(response.getWard()).isNull();
            verify(userTemporaryAddressRepository, times(1)).upsertTemporaryLocation(
                    eq(mockUser.getUserId()), eq(10.0), eq(107.5), isNull(), isNull(), any(LocalDateTime.class)
            );
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyProfile_sameEmailAfterNormalization_updatesProfileWithoutRevokingTokens")
    void updateMyProfile_sameEmailAfterNormalization_updatesProfileWithoutRevokingTokens() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        try {
            when(userRepository.findByEmailAndIsDeletedFalse(mockUser.getEmail())).thenReturn(Optional.of(mockUser));
            com.cityfix.backend.model.dto.response.UserProfileResponse expectedResp =
                    com.cityfix.backend.model.dto.response.UserProfileResponse.builder()
                            .userId(mockUser.getUserId())
                            .email(mockUser.getEmail())
                            .fullName("Nguyen Van Updated")
                            .build();
            when(userMapper.toUserProfileResponse(mockUser)).thenReturn(expectedResp);

            com.cityfix.backend.model.dto.request.UpdateProfileRequest req =
                    com.cityfix.backend.model.dto.request.UpdateProfileRequest.builder()
                            .email("  NGUYENVANA@GMAIL.COM  ")
                            .fullName("Nguyen Van Updated")
                            .address("456 Le Loi")
                            .province("TP.HCM")
                            .ward("Phường Bến Thành")
                            .build();

            com.cityfix.backend.model.dto.response.UserProfileResponse result = userService.updateMyProfile(req);

            assertThat(result.getEmail()).isEqualTo("nguyenvana@gmail.com");
            verify(userRepository, times(1)).save(mockUser);
            verifyNoInteractions(tokenService);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyProfile_newValidEmail_updatesEmailAndRevokesRefreshAndBlacklistsAccessToken")
    void updateMyProfile_newValidEmail_updatesEmailAndRevokesRefreshAndBlacklistsAccessToken() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        org.springframework.mock.web.MockHttpServletRequest httpRequest = new org.springframework.mock.web.MockHttpServletRequest();
        httpRequest.addHeader("Authorization", "Bearer current-access-token-xyz");
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(httpRequest)
        );
        try {
            when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
            when(userRepository.findByEmailAndIsDeletedFalse("newemail@gmail.com")).thenReturn(Optional.empty());
            when(userMapper.toUserProfileResponse(mockUser)).thenAnswer(inv ->
                    com.cityfix.backend.model.dto.response.UserProfileResponse.builder()
                            .userId(mockUser.getUserId())
                            .email(mockUser.getEmail())
                            .build()
            );

            com.cityfix.backend.model.dto.request.UpdateProfileRequest req =
                    com.cityfix.backend.model.dto.request.UpdateProfileRequest.builder()
                            .email("  NewEmail@Gmail.com ")
                            .fullName("Nguyen Van B")
                            .address("456 Le Loi")
                            .province("TP.HCM")
                            .ward("Phường Bến Thành")
                            .build();

            com.cityfix.backend.model.dto.response.UserProfileResponse result = userService.updateMyProfile(req);

            assertThat(mockUser.getEmail()).isEqualTo("newemail@gmail.com");
            assertThat(result.getEmail()).isEqualTo("newemail@gmail.com");
            verify(userRepository, times(1)).save(mockUser);
            verify(tokenService, times(1)).revokeAllRefreshTokens(mockUser.getUserId());
            verify(tokenService, times(1)).blacklistToken("current-access-token-xyz");
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("updateMyProfile_duplicateEmailBelongingToAnotherUser_throwsEmailAlreadyExistsWithoutSavingOrRevoking")
    void updateMyProfile_duplicateEmailBelongingToAnotherUser_throwsEmailAlreadyExistsWithoutSavingOrRevoking() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        mockUser.getEmail(), null, java.util.Collections.emptyList()
                )
        );
        try {
            User anotherUser = new User();
            anotherUser.setUserId(UUID.randomUUID());
            anotherUser.setEmail("taken@gmail.com");

            when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
            when(userRepository.findByEmailAndIsDeletedFalse("taken@gmail.com")).thenReturn(Optional.of(anotherUser));

            com.cityfix.backend.model.dto.request.UpdateProfileRequest req =
                    com.cityfix.backend.model.dto.request.UpdateProfileRequest.builder()
                            .email("Taken@Gmail.com")
                            .fullName("Nguyen Van B")
                            .address("456 Le Loi")
                            .province("TP.HCM")
                            .ward("Phường Bến Thành")
                            .build();

            assertThatThrownBy(() -> userService.updateMyProfile(req))
                    .isInstanceOf(AppException.class)
                    .extracting(e -> ((AppException) e).getErrorCode())
                    .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);

            assertThat(mockUser.getEmail()).isEqualTo("nguyenvana@gmail.com");
            verify(userRepository, never()).save(any());
            verifyNoInteractions(tokenService);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("registerUser_uppercaseAndWhitespaceEmail_savesAndReturnsLowercaseEmail")
    void registerUser_uppercaseAndWhitespaceEmail_savesAndReturnsLowercaseEmail() {
        com.cityfix.backend.model.entity.Role residentRole =
                new com.cityfix.backend.model.entity.Role(UUID.randomUUID(), "RESIDENT");
        when(roleRepository.findByRoleName("RESIDENT")).thenReturn(Optional.of(residentRole));
        when(passwordEncoder.encode(anyString())).thenReturn("encodedPwd");

        // Case 1: "Vanc@gmail.com"
        UserRegisterRequest req1 = UserRegisterRequest.builder()
                .email("Vanc@gmail.com")
                .password("Password@123")
                .fullName("Van C")
                .phoneNumber("0901111111")
                .build();
        User mappedUser1 = new User();
        mappedUser1.setUserId(UUID.randomUUID());
        mappedUser1.setEmail("Vanc@gmail.com"); // Giả lập mapper chưa lowercase để kiểm tra Service vẫn ép lowercase
        when(userRepository.findByEmail("vanc@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0901111111")).thenReturn(Optional.empty());
        when(userMapper.toUser(req1)).thenReturn(mappedUser1);
        when(userMapper.toCustomerRegisterResponse(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            return UserRegisterResponse.builder().id(u.getUserId()).email(u.getEmail()).build();
        });

        UserRegisterResponse resp1 = userService.registerUser(req1);

        org.mockito.ArgumentCaptor<User> userCaptor1 = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor1.capture());
        assertThat(userCaptor1.getValue().getEmail()).isEqualTo("vanc@gmail.com");
        assertThat(resp1.getEmail()).isEqualTo("vanc@gmail.com");

        // Case 2: "  VanD@Gmail.COM  "
        UserRegisterRequest req2 = UserRegisterRequest.builder()
                .email("  VanD@Gmail.COM  ")
                .password("Password@123")
                .fullName("Van D")
                .phoneNumber("0902222222")
                .build();
        User mappedUser2 = new User();
        mappedUser2.setUserId(UUID.randomUUID());
        mappedUser2.setEmail("  VanD@Gmail.COM  ");
        when(userRepository.findByEmail("vand@gmail.com")).thenReturn(Optional.empty());
        when(userRepository.findByPhoneNumber("0902222222")).thenReturn(Optional.empty());
        when(userMapper.toUser(req2)).thenReturn(mappedUser2);

        UserRegisterResponse resp2 = userService.registerUser(req2);

        org.mockito.ArgumentCaptor<User> userCaptor2 = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository, times(2)).save(userCaptor2.capture());
        assertThat(userCaptor2.getAllValues().get(1).getEmail()).isEqualTo("vand@gmail.com");
        assertThat(resp2.getEmail()).isEqualTo("vand@gmail.com");
    }

    @Test
    @DisplayName("registerUser_existingLowercaseEmailSubmittedInUppercase_throwsEmailAlreadyExists")
    void registerUser_existingLowercaseEmailSubmittedInUppercase_throwsEmailAlreadyExists() {
        User existing = new User();
        existing.setUserId(UUID.randomUUID());
        existing.setEmail("vanc@gmail.com");
        existing.setDeleted(false);

        when(userRepository.findByEmail("vanc@gmail.com")).thenReturn(Optional.of(existing));

        UserRegisterRequest req = UserRegisterRequest.builder()
                .email("VANC@gmail.com")
                .password("Password@123")
                .fullName("Van C")
                .phoneNumber("0903333333")
                .build();

        assertThatThrownBy(() -> userService.registerUser(req))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);

        verify(userRepository).findByEmail("vanc@gmail.com");
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("login_uppercaseEmail_queriesLowercaseAndReturnsTokens")
    void login_uppercaseEmail_queriesLowercaseAndReturnsTokens() {
        User user = new User();
        user.setUserId(UUID.randomUUID());
        user.setEmail("vanc@gmail.com");
        user.setPasswordHash("encodedPwd");
        user.setStatus(UserStatus.ACTIVE);
        user.setRole(new com.cityfix.backend.model.entity.Role(UUID.randomUUID(), "RESIDENT"));

        when(userRepository.findByEmailAndIsDeletedFalse("vanc@gmail.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password@123", "encodedPwd")).thenReturn(true);
        when(tokenService.generateAccessToken(user)).thenReturn("access-token-vanc");
        when(tokenService.generateRefreshToken(user)).thenReturn("refresh-token-vanc");

        LoginRequest loginReq = LoginRequest.builder()
                .email("Vanc@gmail.com")
                .password("Password@123")
                .build();

        LoginResponse response = userService.login(loginReq);

        verify(userRepository).findByEmailAndIsDeletedFalse("vanc@gmail.com");
        verify(loginAttemptService).resetAttempts("vanc@gmail.com");
        assertThat(response.getAccessToken()).isEqualTo("access-token-vanc");
        assertThat(response.getRefreshToken()).isEqualTo("refresh-token-vanc");
    }

    @Test
    @DisplayName("login_wrongPasswordFirstAttempt_throwsInvalidPasswordWithRemainingAttempts")
    void login_wrongPasswordFirstAttempt_throwsInvalidPasswordWithRemainingAttempts() {
        when(loginAttemptService.getLockRemainingSeconds("vanc@gmail.com")).thenReturn(0L);
        when(userRepository.findByEmailAndIsDeletedFalse("vanc@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("WrongPass@1", mockUser.getPasswordHash())).thenReturn(false);
        when(loginAttemptService.recordFailedAttempt("vanc@gmail.com"))
                .thenReturn(new LoginAttemptService.FailedAttemptResult(false, 4, 5, 2L));

        LoginRequest req = LoginRequest.builder()
                .email("Vanc@gmail.com")
                .password("WrongPass@1")
                .build();

        assertThatThrownBy(() -> userService.login(req))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.INVALID_PASSWORD);
                    assertThat(appEx.getMessage()).isEqualTo("Sai mật khẩu. Bạn còn 4 lần thử.");
                });

        verify(loginAttemptService, times(1)).recordFailedAttempt("vanc@gmail.com");
        verify(loginAttemptService, never()).resetAttempts(any());
    }

    @Test
    @DisplayName("login_wrongPasswordFifthAttempt_throwsAccountTemporarilyLocked429")
    void login_wrongPasswordFifthAttempt_throwsAccountTemporarilyLocked429() {
        when(loginAttemptService.getLockRemainingSeconds("vanc@gmail.com")).thenReturn(0L);
        when(userRepository.findByEmailAndIsDeletedFalse("vanc@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("WrongPass@5", mockUser.getPasswordHash())).thenReturn(false);
        when(loginAttemptService.recordFailedAttempt("vanc@gmail.com"))
                .thenReturn(new LoginAttemptService.FailedAttemptResult(true, 0, 5, 2L));

        LoginRequest req = LoginRequest.builder()
                .email("vanc@gmail.com")
                .password("WrongPass@5")
                .build();

        assertThatThrownBy(() -> userService.login(req))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_TEMPORARILY_LOCKED);
                    assertThat(appEx.getErrorCode().getStatus()).isEqualTo(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(appEx.getMessage()).isEqualTo("Bạn đã nhập sai mật khẩu 5 lần liên tiếp. Tài khoản tạm thời bị khóa trong 2 phút.");
                });

        verify(loginAttemptService, times(1)).recordFailedAttempt("vanc@gmail.com");
        verify(tokenService, never()).generateAccessToken(any());
    }

    @Test
    @DisplayName("login_whileTemporarilyLocked_throws429ImmediatelyWithoutQueryingDatabase")
    void login_whileTemporarilyLocked_throws429ImmediatelyWithoutQueryingDatabase() {
        when(loginAttemptService.getLockRemainingSeconds("vanc@gmail.com")).thenReturn(87L);

        LoginRequest req = LoginRequest.builder()
                .email("  Vanc@Gmail.com ")
                .password("Password@123")
                .build();

        assertThatThrownBy(() -> userService.login(req))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.ACCOUNT_TEMPORARILY_LOCKED);
                    assertThat(appEx.getMessage())
                            .isEqualTo("Tài khoản tạm thời bị khóa do nhập sai mật khẩu quá nhiều lần. Vui lòng thử lại sau 87 giây.");
                });

        verifyNoInteractions(userRepository);
        verifyNoInteractions(tokenService);
    }

    @Test
    @DisplayName("login_staffWithCoordinates_updatesLastLoginLocationPoint4326")
    void login_staffWithCoordinates_updatesLastLoginLocationPoint4326() {
        User staffUser = new User();
        staffUser.setUserId(UUID.randomUUID());
        staffUser.setEmail("staff@cityfix.vn");
        staffUser.setPasswordHash("encodedPass");
        staffUser.setRole(new com.cityfix.backend.model.entity.Role(UUID.randomUUID(), "STAFF"));
        staffUser.setStatus(UserStatus.ACTIVE);

        when(loginAttemptService.getLockRemainingSeconds("staff@cityfix.vn")).thenReturn(0L);
        when(userRepository.findByEmailAndIsDeletedFalse("staff@cityfix.vn")).thenReturn(Optional.of(staffUser));
        when(passwordEncoder.matches("Password@123", "encodedPass")).thenReturn(true);
        when(tokenService.generateAccessToken(staffUser)).thenReturn("access-token");
        when(tokenService.generateRefreshToken(staffUser)).thenReturn("refresh-token");

        LoginRequest req = LoginRequest.builder()
                .email("staff@cityfix.vn")
                .password("Password@123")
                .latitude(10.7769)
                .longitude(106.7009)
                .build();

        LoginResponse res = userService.login(req);

        assertThat(res.getAccessToken()).isEqualTo("access-token");
        assertThat(staffUser.getLastLoginLocation()).isNotNull();
        assertThat(staffUser.getLastLoginLocation().getSRID()).isEqualTo(4326);
        assertThat(staffUser.getLastLoginLocation().getY()).isEqualTo(10.7769);
        assertThat(staffUser.getLastLoginLocation().getX()).isEqualTo(106.7009);
        verify(userRepository).save(staffUser);
    }

    @Test
    @DisplayName("login_staffWithoutCoordinates_doesNotSaveLastLoginLocation")
    void login_staffWithoutCoordinates_doesNotSaveLastLoginLocation() {
        User staffUser = new User();
        staffUser.setUserId(UUID.randomUUID());
        staffUser.setEmail("staff@cityfix.vn");
        staffUser.setPasswordHash("encodedPass");
        staffUser.setRole(new com.cityfix.backend.model.entity.Role(UUID.randomUUID(), "STAFF"));
        staffUser.setStatus(UserStatus.ACTIVE);

        when(loginAttemptService.getLockRemainingSeconds("staff@cityfix.vn")).thenReturn(0L);
        when(userRepository.findByEmailAndIsDeletedFalse("staff@cityfix.vn")).thenReturn(Optional.of(staffUser));
        when(passwordEncoder.matches("Password@123", "encodedPass")).thenReturn(true);
        when(tokenService.generateAccessToken(staffUser)).thenReturn("access-token");
        when(tokenService.generateRefreshToken(staffUser)).thenReturn("refresh-token");

        LoginRequest req = new LoginRequest("staff@cityfix.vn", "Password@123");

        userService.login(req);

        assertThat(staffUser.getLastLoginLocation()).isNull();
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("login_residentWithCoordinates_doesNotSaveLastLoginLocation")
    void login_residentWithCoordinates_doesNotSaveLastLoginLocation() {
        when(loginAttemptService.getLockRemainingSeconds("nguyenvana@gmail.com")).thenReturn(0L);
        when(userRepository.findByEmailAndIsDeletedFalse("nguyenvana@gmail.com")).thenReturn(Optional.of(mockUser));
        when(passwordEncoder.matches("password123", mockUser.getPasswordHash())).thenReturn(true);
        when(tokenService.generateAccessToken(mockUser)).thenReturn("access-token");
        when(tokenService.generateRefreshToken(mockUser)).thenReturn("refresh-token");

        LoginRequest req = LoginRequest.builder()
                .email("nguyenvana@gmail.com")
                .password("password123")
                .latitude(10.7769)
                .longitude(106.7009)
                .build();

        userService.login(req);

        assertThat(mockUser.getLastLoginLocation()).isNull();
        verify(userRepository, never()).save(any());
    }
}
