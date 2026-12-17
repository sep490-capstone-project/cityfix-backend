package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.service.SpecialtyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminSpecialtyControllerTest {

    @Mock
    private SpecialtyService specialtyService;

    @InjectMocks
    private AdminSpecialtyController controller;

    private UUID specialtyId;
    private SpecialtyRequest request;
    private SpecialtyResponse response;

    @BeforeEach
    void setUp() {
        specialtyId = UUID.randomUUID();
        request = SpecialtyRequest.builder().name("Điện lực").description("Xử lý sự cố điện").isActive(true).build();
        response = SpecialtyResponse.builder().specialtyId(specialtyId).name("Điện lực").description("Xử lý sự cố điện").isActive(true).build();
    }

    @Test
    @DisplayName("createSpecialty_returns200OK")
    void createSpecialty_returns200OK() {
        when(specialtyService.createSpecialty(request)).thenReturn(response);

        ResponseEntity<BaseResponse<SpecialtyResponse>> res = controller.createSpecialty(request);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().isSuccess()).isTrue();
        assertThat(res.getBody().getData().getName()).isEqualTo("Điện lực");
    }

    @Test
    @DisplayName("updateSpecialty_returns200OK")
    void updateSpecialty_returns200OK() {
        when(specialtyService.updateSpecialty(specialtyId, request)).thenReturn(response);

        ResponseEntity<BaseResponse<SpecialtyResponse>> res = controller.updateSpecialty(specialtyId, request);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData().getSpecialtyId()).isEqualTo(specialtyId);
    }

    @Test
    @DisplayName("deleteSpecialty_returns200OK")
    void deleteSpecialty_returns200OK() {
        ResponseEntity<BaseResponse<Void>> res = controller.deleteSpecialty(specialtyId);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(specialtyService).deleteSpecialty(specialtyId);
    }

    @Test
    @DisplayName("getAllSpecialties_returns200OK")
    void getAllSpecialties_returns200OK() {
        when(specialtyService.getAllSpecialties(true)).thenReturn(List.of(response));

        ResponseEntity<BaseResponse<List<SpecialtyResponse>>> res = controller.getAllSpecialties(true);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().getData()).hasSize(1);
    }
}
