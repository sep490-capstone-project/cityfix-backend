package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.SpecialtyRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SpecialtyResponse;
import com.cityfix.backend.service.SpecialtyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/specialties")
@RequiredArgsConstructor
@Tag(name = "ADMIN Specialty API", description = "CRUD danh mục chuyên môn đội thi công (Specialty)")
public class AdminSpecialtyController {

    private final SpecialtyService specialtyService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Tạo mới chuyên môn")
    public ResponseEntity<BaseResponse<SpecialtyResponse>> createSpecialty(
            @Valid @RequestBody SpecialtyRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Tạo chuyên môn thành công", specialtyService.createSpecialty(request)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Cập nhật chuyên môn")
    public ResponseEntity<BaseResponse<SpecialtyResponse>> updateSpecialty(
            @PathVariable UUID id,
            @Valid @RequestBody SpecialtyRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Cập nhật chuyên môn thành công", specialtyService.updateSpecialty(id, request)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Xóa mềm chuyên môn")
    public ResponseEntity<BaseResponse<Void>> deleteSpecialty(@PathVariable UUID id) {
        specialtyService.deleteSpecialty(id);
        return ResponseEntity.ok(BaseResponse.success("Xóa chuyên môn thành công", null));
    }

    @Deprecated(forRemoval = true)
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(
            summary = "Lấy chi tiết chuyên môn theo ID",
            description = "DEPRECATED: Lấy đủ thông tin từ danh sách GET /api/v1/admin/specialties.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<SpecialtyResponse>> getSpecialtyById(@PathVariable UUID id) {
        return ResponseEntity.ok(BaseResponse.success("Lấy thông tin chuyên môn thành công", specialtyService.getSpecialtyById(id)));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Lấy danh sách chuyên môn")
    public ResponseEntity<BaseResponse<List<SpecialtyResponse>>> getAllSpecialties(
            @RequestParam(value = "activeOnly", required = false, defaultValue = "false") boolean activeOnly) {
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách chuyên môn thành công", specialtyService.getAllSpecialties(activeOnly)));
    }
}
