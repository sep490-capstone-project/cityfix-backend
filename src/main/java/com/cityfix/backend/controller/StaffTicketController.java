package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.StaffQueuedTicketResponse;
import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.service.StaffTicketService;
import com.cityfix.backend.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/staff/tickets")
@RequiredArgsConstructor
public class StaffTicketController {

    private final TicketService ticketService;
    private final StaffTicketService staffTicketService;

    @GetMapping("/assigned")
    @PreAuthorize("hasAnyRole('ADMIN', 'STAFF')")
    @Operation(summary = "Lấy danh sách vé được phân công cho phòng ban của cán bộ", description = "Trích xuất phòng ban từ thông tin xác thực cán bộ đang đăng nhập, hỗ trợ phân trang và lọc theo trạng thái phân công.")
    public ResponseEntity<BaseResponse<Page<TicketResponse>>> getAssignedTicketsForStaff(
            @RequestParam(value = "status", required = false) AssignmentStatus status,
            @PageableDefault(size = 20) Pageable pageable) {
        Page<TicketResponse> response = ticketService.getAssignedTicketsForStaff(status, pageable);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách vé phân công thành công.", response));
    }

    @Deprecated(forRemoval = true)
    @PutMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('STAFF', 'ADMIN')")
    @Operation(
            summary = "Tiếp nhận & Phân công vé",
            description = "DEPRECATED: Phân công do Manager thực hiện qua review/dispatch (PUT /api/v1/manager/tickets/{id}/review).",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<TicketResponse>> assignTicket(
            @PathVariable java.util.UUID id,
            @jakarta.validation.Valid @RequestBody com.cityfix.backend.model.dto.request.AssignTicketRequest request) {
        TicketResponse response = ticketService.assignTicket(id, request);
        return ResponseEntity.ok(BaseResponse.success("Phân công vé thành công", response));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('STAFF', 'ADMIN')")
    @Operation(summary = "Cập nhật trạng thái vé", description = "Cán bộ thay đổi trạng thái vé. Hỗ trợ các trạng thái INITIATED, OPEN, ASSIGNED, IN_PROGRESS, RESOLVED, COMPLETED. Khi STAFF chuyển sang IN_PROGRESS bắt buộc phải là vé đầu hàng chờ (ưu tiên SOS trước, sau đó FIFO).")
    public ResponseEntity<BaseResponse<TicketResponse>> updateTicketStatus(
            @PathVariable java.util.UUID id,
            @RequestParam com.cityfix.backend.model.enums.TicketStatus targetStatus,
            @RequestBody(required = false) @jakarta.validation.Valid com.cityfix.backend.model.dto.request.UpdateStaffTicketStatusRequest request) {
        TicketResponse response = staffTicketService.updateTicketStatus(id, targetStatus, request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật trạng thái vé thành công", response));
    }

    @GetMapping("/queue")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(
            summary = "Lấy hàng chờ vé (Priority FIFO) của cán bộ hiện tại",
            description = "Trả về danh sách các vé đang ở trạng thái ASSIGNED (đủ điều kiện tiên quyết) của cán bộ theo thứ tự ưu tiên: vé SOS đứng đầu (FIFO theo thời điểm vào hàng chờ), tiếp theo là vé thường (FIFO). Chỉ vé có queuePosition = 1 (canStart = true) mới được phép chuyển sang IN_PROGRESS."
    )
    public ResponseEntity<BaseResponse<java.util.List<StaffQueuedTicketResponse>>> getMyQueuedTickets() {
        java.util.List<StaffQueuedTicketResponse> response = staffTicketService.getMyQueuedTickets();
        return ResponseEntity.ok(BaseResponse.success("Lấy hàng chờ vé của cán bộ thành công", response));
    }

    @PatchMapping("/{id}/start")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(
            summary = "Bắt đầu xử lý vé ở đầu hàng chờ (ASSIGNED -> IN_PROGRESS)",
            description = "Chuyển vé ở vị trí đầu hàng chờ (queuePosition = 1, ưu tiên vé SOS trước) của cán bộ từ ASSIGNED sang IN_PROGRESS, tự động tính lại deadline theo SLA bước xử lý và đôn các vé phía sau lên đầu hàng chờ. Không giới hạn số lượng vé IN_PROGRESS của cán bộ."
    )
    public ResponseEntity<BaseResponse<TicketResponse>> startQueuedTicket(
            @PathVariable java.util.UUID id,
            @RequestBody(required = false) @jakarta.validation.Valid com.cityfix.backend.model.dto.request.UpdateStaffTicketStatusRequest request) {
        TicketResponse response = staffTicketService.startQueuedTicket(id, request);
        return ResponseEntity.ok(BaseResponse.success("Bắt đầu xử lý vé từ hàng chờ thành công", response));
    }
}
