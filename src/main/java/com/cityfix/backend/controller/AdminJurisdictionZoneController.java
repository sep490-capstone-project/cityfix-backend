package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneImportResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneResponse;
import com.cityfix.backend.service.JurisdictionResolutionService;
import com.cityfix.backend.service.JurisdictionZoneService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/jurisdiction-zones")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "ADMIN Jurisdiction Zone GIS API", description = "Quản lý phân vùng địa lý PostGIS và import CSV cho Admin")
public class AdminJurisdictionZoneController {

    private final JurisdictionZoneService jurisdictionZoneService;
    private final JurisdictionResolutionService jurisdictionResolutionService;

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
            summary = "Import phân vùng địa lý GIS từ tệp CSV",
            description = "Chỉ dành cho ADMIN. Nhận tệp .csv UTF-8 chứa WKT và cấu hình category/management_level/priority; tự động kiểm tra hình học và chống chồng lấn."
    )
    public ResponseEntity<BaseResponse<JurisdictionZoneImportResponse>> importZonesFromCsv(
            @RequestParam("file") MultipartFile file) {
        JurisdictionZoneImportResponse response = jurisdictionZoneService.importFromCsv(file);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(BaseResponse.success("Import phân vùng địa lý GIS thành công.", response));
    }

    @GetMapping
    @Operation(
            summary = "Danh sách phân trang các phân vùng địa lý GIS",
            description = "Trả về danh sách vùng/tuyến kèm cấu hình danh mục và chuỗi WKT. Hỗ trợ lọc tùy chọn theo boundaryId hoặc province/ward (PostGIS ST_DWithin 30m quanh ranh giới phường)."
    )
    public ResponseEntity<BaseResponse<Page<JurisdictionZoneResponse>>> getAllZones(
            @RequestParam(value = "boundaryId", required = false) Long boundaryId,
            @RequestParam(value = "province", required = false) String province,
            @RequestParam(value = "ward", required = false) String ward,
            @PageableDefault(size = 20) Pageable pageable) {
        Page<JurisdictionZoneResponse> response = jurisdictionZoneService.getAllZones(boundaryId, province, ward, pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách phân vùng địa lý thành công.", response));
    }

    @DeleteMapping("/{zoneId}")
    @Operation(
            summary = "Xóa mềm phân vùng địa lý GIS",
            description = "Soft-delete phân vùng và toàn bộ cấu hình ánh xạ danh mục liên quan."
    )
    public ResponseEntity<BaseResponse<Void>> deleteZone(@PathVariable UUID zoneId) {
        jurisdictionZoneService.deleteZone(zoneId);
        return ResponseEntity.ok(BaseResponse.success("Xóa phân vùng địa lý thành công.", null));
    }

    @GetMapping("/resolve")
    @Operation(
            summary = "Tra cứu phân vùng xử lý theo tọa độ GPS và loại sự cố",
            description = "Giúp Admin kiểm thử tọa độ thực tế trả về phân vùng, cấp quản lý và mức ưu tiên tương ứng (mặc định WARD nếu ngoài vùng)."
    )
    public ResponseEntity<BaseResponse<JurisdictionResolutionResponse>> resolveJurisdiction(
            @RequestParam("latitude") double latitude,
            @RequestParam("longitude") double longitude,
            @RequestParam("categoryId") UUID categoryId) {
        JurisdictionResolutionResponse response = jurisdictionResolutionService.resolveJurisdiction(latitude, longitude, categoryId);
        return ResponseEntity.ok(BaseResponse.success("Tra cứu phân vùng xử lý thành công.", response));
    }
}

