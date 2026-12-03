package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdatePhoneRequest;
import com.cityfix.backend.model.dto.request.UpdateProfileRequest;
import com.cityfix.backend.model.dto.request.UpdateTemporaryLocationRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.TemporaryLocationResponse;
import com.cityfix.backend.model.dto.response.UserProfileResponse;
import com.cityfix.backend.service.UserService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProfileControllerTest {

    @Mock
    private UserService userService;

    @InjectMocks
    private ProfileController profileController;

    private static Validator validator;

    private UserProfileResponse mockProfileResponse;
    private UpdateProfileRequest mockUpdateRequest;

    @BeforeAll
    static void initValidator() {
        ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @BeforeEach
    void setUp() {
        mockProfileResponse = UserProfileResponse.builder()
                .userId(java.util.UUID.randomUUID())
                .email("nguyenvana@gmail.com")
                .roleName("USER")
                .departmentId(java.util.UUID.randomUUID())
                .status(com.cityfix.backend.model.enums.UserStatus.ACTIVE)
                .fullName("Nguyen Van A")
                .phoneNumber("0912345678")
                .address("123 Nguyen Hue")
                .province("TP.HCM")
                .ward("Phuong Ben Nghe")
                .build();

        mockUpdateRequest = UpdateProfileRequest.builder()
                .email("nguyenvana@gmail.com")
                .fullName("Nguyen Van B")
                .address("456 Le Loi")
                .province("TP.HCM")
                .ward("Phuong Ben Thanh")
                .build();
    }

    @Test
    @DisplayName("getMyProfile_returns200OKWithProfileResponse")
    void getMyProfile_returns200OKWithProfileResponse() {
        when(userService.getMyProfile()).thenReturn(mockProfileResponse);

        ResponseEntity<BaseResponse<UserProfileResponse>> response = profileController.getMyProfile();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getMessage()).isEqualTo("Lấy thông tin profile thành công.");
        assertThat(response.getBody().getData().getFullName()).isEqualTo("Nguyen Van A");
        assertThat(response.getBody().getData().getEmail()).isEqualTo("nguyenvana@gmail.com");
        assertThat(response.getBody().getData().getRoleName()).isEqualTo("USER");

        verify(userService, times(1)).getMyProfile();
    }

    @Test
    @DisplayName("updateMyProfile_validRequest_returns200OKWithUpdatedProfile")
    void updateMyProfile_validRequest_returns200OKWithUpdatedProfile() {
        UserProfileResponse updatedResponse = UserProfileResponse.builder()
                .userId(java.util.UUID.randomUUID())
                .email("nguyenvana@gmail.com")
                .roleName("USER")
                .fullName("Nguyen Van B")
                .phoneNumber("0987654321")
                .address("456 Le Loi")
                .province("TP.HCM")
                .ward("Phuong Ben Thanh")
                .build();

        when(userService.updateMyProfile(mockUpdateRequest)).thenReturn(updatedResponse);

        ResponseEntity<BaseResponse<UserProfileResponse>> response = profileController.updateMyProfile(mockUpdateRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getMessage()).isEqualTo("Cập nhật profile thành công.");
        assertThat(response.getBody().getData().getFullName()).isEqualTo("Nguyen Van B");

        verify(userService, times(1)).updateMyProfile(mockUpdateRequest);
    }

    @Test
    @DisplayName("updateMyPhoneNumber_validRequest_returns200OKWithUpdatedProfile")
    void updateMyPhoneNumber_validRequest_returns200OKWithUpdatedProfile() {
        UpdatePhoneRequest phoneRequest = UpdatePhoneRequest.builder()
                .firebaseIdToken("valid-firebase-token")
                .build();

        UserProfileResponse updatedResponse = UserProfileResponse.builder()
                .userId(java.util.UUID.randomUUID())
                .email("nguyenvana@gmail.com")
                .roleName("USER")
                .fullName("Nguyen Van A")
                .phoneNumber("0987654321")
                .address("123 Nguyen Hue")
                .province("TP.HCM")
                .ward("Phuong Ben Nghe")
                .build();

        when(userService.updateMyPhoneNumber(phoneRequest)).thenReturn(updatedResponse);

        ResponseEntity<BaseResponse<UserProfileResponse>> response = profileController.updateMyPhoneNumber(phoneRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getMessage()).isEqualTo("Cập nhật số điện thoại thành công.");
        assertThat(response.getBody().getData().getPhoneNumber()).isEqualTo("0987654321");

        verify(userService, times(1)).updateMyPhoneNumber(phoneRequest);
    }

    @Test
    @DisplayName("validation_blankFirebaseIdTokenInUpdatePhoneRequest_producesConstraintViolation")
    void validation_blankFirebaseIdTokenInUpdatePhoneRequest_producesConstraintViolation() {
        UpdatePhoneRequest invalidPhoneRequest = UpdatePhoneRequest.builder()
                .firebaseIdToken("   ")
                .build();

        Set<ConstraintViolation<UpdatePhoneRequest>> violations = validator.validate(invalidPhoneRequest);

        assertThat(violations).isNotEmpty();
        assertThat(violations).anyMatch(v -> v.getMessage().contains("Firebase ID Token không được để trống"));
    }

    @Test
    @DisplayName("validation_blankFullName_producesConstraintViolation")
    void validation_blankFullName_producesConstraintViolation() {
        mockUpdateRequest.setFullName("");

        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(mockUpdateRequest);

        assertThat(violations).isNotEmpty();
        assertThat(violations).anyMatch(v -> v.getMessage().contains("Tên không được để trống"));
    }

    @Test
    @DisplayName("validation_blankOrInvalidEmail_producesConstraintViolation")
    void validation_blankOrInvalidEmail_producesConstraintViolation() {
        mockUpdateRequest.setEmail("   ");
        Set<ConstraintViolation<UpdateProfileRequest>> blankViolations = validator.validate(mockUpdateRequest);
        assertThat(blankViolations).anyMatch(v -> v.getMessage().contains("Email không được để trống"));

        mockUpdateRequest.setEmail("not-an-email");
        Set<ConstraintViolation<UpdateProfileRequest>> formatViolations = validator.validate(mockUpdateRequest);
        assertThat(formatViolations).anyMatch(v -> v.getMessage().contains("Định dạng email không hợp lệ"));
    }

    @Test
    @DisplayName("updateTemporaryLocation_validRequest_returns200OK")
    void updateTemporaryLocation_validRequest_returns200OK() {
        UpdateTemporaryLocationRequest req = UpdateTemporaryLocationRequest.builder()
                .latitude(10.7769)
                .longitude(106.7009)
                .build();
        TemporaryLocationResponse resp = TemporaryLocationResponse.builder()
                .latitude(10.7769)
                .longitude(106.7009)
                .province("Thành phố Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .updatedAt(java.time.LocalDateTime.now())
                .updated(true)
                .build();

        when(userService.updateTemporaryLocation(req)).thenReturn(resp);

        ResponseEntity<BaseResponse<TemporaryLocationResponse>> response = profileController.updateTemporaryLocation(req);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isTrue();
        assertThat(response.getBody().getData().isUpdated()).isTrue();
        assertThat(response.getBody().getData().getWard()).isEqualTo("Phường Bến Nghé");
        verify(userService, times(1)).updateTemporaryLocation(req);
    }

    @Test
    @DisplayName("validation_outOfRangeCoordinates_producesConstraintViolations")
    void validation_outOfRangeCoordinates_producesConstraintViolations() {
        UpdateTemporaryLocationRequest invalidReq = UpdateTemporaryLocationRequest.builder()
                .latitude(95.0)
                .longitude(-190.0)
                .build();

        Set<ConstraintViolation<UpdateTemporaryLocationRequest>> violations = validator.validate(invalidReq);

        assertThat(violations).hasSize(2);
    }
}
