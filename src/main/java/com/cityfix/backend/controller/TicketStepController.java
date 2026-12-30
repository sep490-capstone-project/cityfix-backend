package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdateTicketStepRequest;
import com.cityfix.backend.model.dto.request.UpdateTicketStepSubStepRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.dto.response.TicketStepSubStepResponse;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.service.StaffTicketService;
import com.cityfix.backend.service.TicketStepService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ticket-steps")
@RequiredArgsConstructor
@Tag(name = "Ticket Step Management", description = "APIs for managing individual ticket steps")
public class TicketStepController {

    private final TicketStepService ticketStepService;

    @Deprecated(forRemoval = true)
    @PatchMapping("/{stepId}/status")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(
            summary = "Cập nhật trạng thái bước xử lý (Ticket Step)",
            description = "DEPRECATED: Staff cập nhật trạng thái bước qua PUT /api/v1/staff/tickets/{id}/status (kèm stepId). Chỉ cho phép STAFF được phân công trực tiếp (assignee) chuyển trạng thái theo luồng ASSIGNED -> IN_PROGRESS -> RESOLVED.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<TicketStepResponse>> updateTicketStepStatus(
            @PathVariable UUID stepId,
            @RequestParam("status") AssignmentStatus status) {
        TicketStepResponse response = ticketStepService.updateTicketStepStatus(stepId, status);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật trạng thái bước xử lý thành công", response));
    }

    @GetMapping("/ticket/{ticketId}")
    @PreAuthorize("hasAnyRole('STAFF', 'MANAGER')")
    @Operation(summary = "Lấy danh sách các bước xử lý theo ticketId", description = "Chỉ cho phép vai trò STAFF và MANAGER. Chặn ADMIN và các vai trò khác.")
    public ResponseEntity<BaseResponse<List<TicketStepResponse>>> getTicketStepsByTicketId(@PathVariable UUID ticketId) {
        List<TicketStepResponse> response = ticketStepService.getTicketStepsByTicketId(ticketId);
        return ResponseEntity.ok(BaseResponse.success("Success", response));
    }

    @PutMapping("/{ticketStepId}")
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(
            summary = "Cập nhật bước xử lý trong flow (Ticket Step)",
            description = "Cho phép Manager có quyền quản lý sự cố cập nhật mọi bước xử lý trong flow (bao gồm cả bước gốc từ workflow của Admin và bước bổ sung) khi bước chưa đạt RESOLVED/COMPLETED/CANCELLED và chưa có tài liệu nghiệm thu APPROVED."
    )
    public ResponseEntity<BaseResponse<TicketStepResponse>> updateAdditionalTicketStep(
            @PathVariable UUID ticketStepId,
            @Valid @RequestBody UpdateTicketStepRequest request) {
        TicketStepResponse response = ticketStepService.updateAdditionalTicketStep(ticketStepId, request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật bước xử lý bổ sung thành công", response));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(summary = "Xóa mềm bước xử lý (Soft delete)", description = "Cho phép Manager có quyền quản lý sự cố xóa bước xử lý chưa đạt RESOLVED/COMPLETED/CANCELLED (tự nối bắc cầu DAG, chặn xóa bước active cuối cùng còn lại của sự cố).")
    public ResponseEntity<BaseResponse<Void>> deleteTicketStep(@PathVariable UUID id) {
        ticketStepService.deleteTicketStep(id);
        return ResponseEntity.ok(BaseResponse.success("Xóa bước xử lý thành công", null));
    }

    @PostMapping(value = "/{stepId}/evidences", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('STAFF')")
    @Operation(summary = "Đính kèm bằng chứng xử lý cho bước", description = "Upload nhiều files bằng chứng và kèm ghi chú cho một bước cụ thể. Bước sẽ tự động chuyển sang RESOLVED khi upload thành công.")
    public ResponseEntity<BaseResponse<List<com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse>>> submitEvidence(
            @PathVariable UUID stepId,
            @RequestPart("files") List<MultipartFile> files,
            @RequestParam(value = "resolutionNote", required = false) String resolutionNote) {
        List<com.cityfix.backend.model.dto.response.ResolutionEvidenceResponse> response = ticketStepService.submitEvidence(stepId, files, resolutionNote);
        return ResponseEntity.ok(BaseResponse.success("Nộp bằng chứng xử lý cho bước thành công", response));
    }

    @Deprecated(forRemoval = true)
    @GetMapping("/{stepId}/sub-steps")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(
            summary = "Lấy danh sách checklist (sub-steps) của một bước xử lý",
            description = "DEPRECATED: FE nhận sẵn subSteps batch-load trong GET /api/v1/ticket-steps/ticket/{ticketId} và GET /api/v1/admin/tickets/{id}.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<List<TicketStepSubStepResponse>>> getSubStepsByTicketStepId(
            @PathVariable UUID stepId) {
        List<TicketStepSubStepResponse> response = ticketStepService.getSubStepsByTicketStepId(stepId);
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách checklist thành công", response));
    }

    @PatchMapping("/{stepId}/sub-steps/{subStepId}")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(
            summary = "Tick / bỏ tick hoàn thành mục checklist của bước xử lý",
            description = "Chỉ cho phép STAFF được phân công trực tiếp (assignee) của bước xử lý thao tác khi bước đang ở trạng thái IN_PROGRESS."
    )
    public ResponseEntity<BaseResponse<TicketStepSubStepResponse>> updateSubStepCompletion(
            @PathVariable UUID stepId,
            @PathVariable UUID subStepId,
            @Valid @RequestBody UpdateTicketStepSubStepRequest request) {
        TicketStepSubStepResponse response = ticketStepService.updateSubStepCompletion(stepId, subStepId, request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật trạng thái mục checklist thành công", response));
    }
}
