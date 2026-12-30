package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.AiAnalyzeRequest;
import com.cityfix.backend.model.dto.request.CreateTicketRequest;
import com.cityfix.backend.model.dto.request.CreateTicketStepRequest;
import com.cityfix.backend.model.dto.response.AiAnalyzeResponse;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.DuplicateTicketResponse;
import com.cityfix.backend.model.dto.response.ImageUploadResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketUpvotesResponse;
import com.cityfix.backend.service.AiService;
import com.cityfix.backend.service.ManagerTicketService;
import com.cityfix.backend.service.TicketService;
import com.cityfix.backend.service.TicketStepService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKTReader;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tickets")
@RequiredArgsConstructor
public class TicketController {

    private final TicketService ticketService;
    private final TicketStepService ticketStepService;
    private final AiService aiService;

    @GetMapping("/my-reports")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lấy danh sách các vé do người dùng hiện tại đã báo cáo", description = "Trích xuất thông tin người dùng từ SecurityContext, trả về danh sách phân trang các phản ánh đã tạo.")
    public ResponseEntity<BaseResponse<Page<TicketResponse>>> getMyReportedTickets(
            @PageableDefault(size = 10) Pageable pageable) {
        Page<TicketResponse> response = ticketService.getMyReportedTickets(pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách phản ánh thành công.", response));
    }

    @GetMapping("/my-upvoted")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lấy danh sách các vé mà người dùng hiện tại đã upvote", description = "Trích xuất thông tin người dùng từ SecurityContext, trả về danh sách phân trang các vé đã upvote.")
    public ResponseEntity<BaseResponse<Page<TicketResponse>>> getMyUpvotedTickets(
            @PageableDefault(size = 10) Pageable pageable) {
        Page<TicketResponse> response = ticketService.getMyUpvotedTickets(pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách vé đã upvote thành công.", response));
    }

    @GetMapping("/in-progress")
    @PreAuthorize("hasRole('RESIDENT')")
    @Operation(summary = "Lấy danh sách toàn bộ vé đang xử lý (IN_PROGRESS)", description = "Dành cho Resident, trả về danh sách phân trang toàn bộ các vé có trạng thái IN_PROGRESS không giới hạn chủ sở hữu.")
    public ResponseEntity<BaseResponse<Page<TicketResponse>>> getInProgressTickets(
            @PageableDefault(size = 10) Pageable pageable) {
        Page<TicketResponse> response = ticketService.getInProgressTickets(pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách vé đang xử lý thành công.", response));
    }

    @GetMapping("/life-threatening")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lấy danh sách vé sự cố nguy hiểm đến tính mạng cùng khu vực / bán kính 1km", description = "Trả về danh sách phân trang các vé có isLifeThreatening = true, trạng thái ASSIGNED, IN_PROGRESS, RESOLVED thuộc cùng Phường nhà, cùng Phường vị trí tạm thời còn hạn hoặc trong bán kính 1km quanh vị trí tạm thời.")
    public ResponseEntity<BaseResponse<Page<TicketResponse>>> getLifeThreateningTicketsInSameWard(
            @PageableDefault(size = 10) Pageable pageable) {
        Page<TicketResponse> response = ticketService.getLifeThreateningTicketsInSameWard(pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách sự cố khẩn cấp cùng khu vực thành công.", response));
    }

    @GetMapping("/top-upvoted")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lấy Top 3 vé có lượt Upvote cao nhất cùng Phường", description = "Trả về tối đa 3 vé có trạng thái ASSIGNED hoặc IN_PROGRESS trong cùng Phường với người dùng hiện tại, sắp xếp giảm dần theo số lượt upvote và thời gian tạo.")
    public ResponseEntity<BaseResponse<List<TicketResponse>>> getTopUpvotedTicketsInSameWard() {
        List<TicketResponse> response = ticketService.getTopUpvotedTicketsInSameWard();
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách top 3 vé được bình chọn nhiều nhất trong khu vực thành công.", response));
    }

    @GetMapping("/{ticketId}/steps")
    @PreAuthorize("hasAnyRole('STAFF', 'MANAGER')")
    @Operation(summary = "Lấy danh sách các bước xử lý của vé", description = "Chỉ cho phép vai trò STAFF và MANAGER. Chặn ADMIN và các vai trò khác.")
    public ResponseEntity<BaseResponse<List<TicketStepResponse>>> getTicketSteps(@PathVariable UUID ticketId) {
        List<TicketStepResponse> response = ticketStepService.getTicketStepsByTicketId(ticketId);
        return ResponseEntity.ok(BaseResponse.success("Success", response));
    }

    @PostMapping
    @PreAuthorize("hasRole('RESIDENT')")
    public ResponseEntity<BaseResponse<TicketResponse>> createTicket(
            @Valid @RequestBody CreateTicketRequest request) {
        
        TicketResponse response = ticketService.createTicket(request);
        return ResponseEntity.ok(BaseResponse.success("Success", response));
    }

    @PostMapping("/{id}/upvote")
    @PreAuthorize("hasRole('RESIDENT')")
    public ResponseEntity<BaseResponse<String>> upvoteTicket(
            @PathVariable UUID id) {
        
        ticketService.upvoteTicket(id);
        return ResponseEntity.ok(BaseResponse.success("Upvoted successfully", null));
    }

    @Deprecated(forRemoval = true)
    @GetMapping("/{id}/upvotes")
    @PreAuthorize("isAuthenticated()")
    @Operation(
            summary = "Lấy danh sách người upvote và số lượng upvote của vé theo ticketId",
            description = "DEPRECATED: Mobile dùng POST /api/v1/tickets/{id}/upvote, GET /api/v1/tickets/my-upvoted, GET /api/v1/tickets/top-upvoted và đọc upvoteCount trên ticket.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<TicketUpvotesResponse>> getTicketUpvotes(
            @PathVariable UUID id) {
        TicketUpvotesResponse response = ticketService.getTicketUpvotes(id);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách người upvote vé thành công.", response));
    }

    @PostMapping("/analyze")
    // @PreAuthorize("hasRole('RESIDENT')") // Tạm tắt JWT
    @Operation(
            summary = "Phân tích hình ảnh/video sự cố bằng AI (hỗ trợ đối chiếu vị trí GPS & phân cấp quản lý)",
            description = "Phân tích tối đa 7 ảnh/video để nhận diện đa SubCategory, chấm điểm ưu tiên và mô tả hiện trạng. Nếu truyền kèm latitude và longitude, hệ thống sẽ đối chiếu địa giới hành chính và bảng phân vùng quản lý (jurisdiction_zone / zone_category_jurisdiction) trong DB để AI phân loại chính xác danh mục theo khu vực và cấp quản lý (WARD / CITY / THIRD_PARTY)."
    )
    public ResponseEntity<BaseResponse<AiAnalyzeResponse>> analyzeMedia(
            @Valid @RequestBody AiAnalyzeRequest request) {
        
        AiAnalyzeResponse response = aiService.analyze(request);
        return ResponseEntity.ok(BaseResponse.success("Success", response));
    }

    @PostMapping(value = "/upload-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Tải tệp (ảnh/video) báo cáo sự cố lên Cloudinary", description = "Upload danh sách tệp ảnh/video từ mobile app và nhận về danh sách URL công khai và publicId trên Cloudinary.")
    public ResponseEntity<BaseResponse<List<ImageUploadResponse>>> uploadImage(
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(value = "folder", required = false, defaultValue = "cityfix/reports") String folder) {
        
        List<ImageUploadResponse> response = ticketService.uploadImage(files, folder);
        return ResponseEntity.ok(BaseResponse.success("Tải tệp lên thành công.", response));
    }

    @GetMapping("/check-duplicates")
    @Operation(summary = "Kiểm tra vé trùng lặp theo bán kính không gian (PostGIS ST_DWithin)", description = "Tìm các vé đang mở trong bán kính R mét (mặc định 50m) cùng subCategoryId.")
    public ResponseEntity<BaseResponse<List<DuplicateTicketResponse>>> checkDuplicates(
            @RequestParam(value = "location", required = false) String location,
            @RequestParam(value = "latitude", required = false) Double latitude,
            @RequestParam(value = "longitude", required = false) Double longitude,
            @RequestParam("subCategoryId") UUID subCategoryId) {
        
        LocationCoords coords = parseLocation(location, latitude, longitude);

        List<DuplicateTicketResponse> duplicates = ticketService.findDuplicateTickets(coords.latitude(), coords.longitude(), subCategoryId);
        return ResponseEntity.ok(BaseResponse.success("Kiểm tra vé trùng lặp thành công.", duplicates));
    }

    @PutMapping("/{id}/cancel")
    @PreAuthorize("hasRole('RESIDENT')")
    @Operation(summary = "Hủy vé (Resident)", description = "Người dân hủy vé do chính mình tạo (chỉ hủy được khi vé ở trạng thái INITIATED)")
    public ResponseEntity<BaseResponse<TicketResponse>> cancelTicket(
            @PathVariable UUID id) {
        TicketResponse response = ticketService.cancelTicket(id);
        return ResponseEntity.ok(BaseResponse.success("Hủy vé thành công", response));
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Lấy lịch sử thao tác của vé", description = "Trả về danh sách các sự kiện (timeline) đã xảy ra với vé, bao gồm lý do luân chuyển hoặc từ chối.")
    public ResponseEntity<BaseResponse<List<com.cityfix.backend.model.dto.response.TicketHistoryResponse>>> getTicketHistory(
            @PathVariable UUID id) {
        List<com.cityfix.backend.model.dto.response.TicketHistoryResponse> response = ticketService.getTicketHistory(id);
        return ResponseEntity.ok(BaseResponse.success("Lấy lịch sử vé thành công", response));
    }

    @PostMapping("/{ticketId}/steps")
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(
            summary = "Manager thêm bước xử lý bổ sung cho sự cố từ bảng step",
            description = "Chọn stepId từ bảng step sẵn có của Admin, gán Staff thuộc phòng ban quản lý và nối vị trí trong đồ thị DAG (độc lập, phụ thuộc bước khác hoặc làm tiền đề cho bước đang ASSIGNED)."
    )
    public ResponseEntity<BaseResponse<TicketStepResponse>> createAdditionalTicketStep(
            @PathVariable UUID ticketId,
            @Valid @RequestBody CreateTicketStepRequest request) {
        TicketStepResponse response = ticketStepService.createAdditionalTicketStep(ticketId, request);
        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
                .body(BaseResponse.success("Thêm bước xử lý bổ sung thành công", response));
    }

    private LocationCoords parseLocation(String locationStr, Double fallbackLat, Double fallbackLng) {
        if (locationStr != null && !locationStr.isBlank()) {
            String trimmed = locationStr.trim();
            // 1. Try PostGIS HexEWKB format (e.g. 0101000020E61000000D71AC8BDBAC5A40598638D6C58D2540)
            if (trimmed.matches("^[0-9a-fA-F]+$")) {
                try {
                    byte[] bytes = WKBReader.hexToBytes(trimmed);
                    Geometry geom = new WKBReader().read(bytes);
                    if (geom != null && geom.getCoordinate() != null) {
                        return new LocationCoords(geom.getCoordinate().y, geom.getCoordinate().x);
                    }
                } catch (Exception ignored) {
                }
            }

            // 2. Try WKT format (e.g. POINT(106.700806 10.776889))
            if (trimmed.toUpperCase().startsWith("POINT")) {
                try {
                    Geometry geom = new WKTReader().read(trimmed);
                    if (geom != null && geom.getCoordinate() != null) {
                        return new LocationCoords(geom.getCoordinate().y, geom.getCoordinate().x);
                    }
                } catch (Exception ignored) {
                }
            }

            // 3. Try comma-separated format (e.g. "10.776889,106.700806")
            if (trimmed.contains(",")) {
                String[] parts = trimmed.split(",");
                if (parts.length == 2) {
                    try {
                        double lat = Double.parseDouble(parts[0].trim());
                        double lng = Double.parseDouble(parts[1].trim());
                        return new LocationCoords(lat, lng);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        return new LocationCoords(fallbackLat, fallbackLng);
    }

    private record LocationCoords(Double latitude, Double longitude) {}
}


