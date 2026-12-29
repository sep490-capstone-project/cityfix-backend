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

    @PatchMapping("/{stepId}/status")
    @PreAuthorize("hasRole('STAFF')")
    @Operation(summary = "Cập nhật trạng thái bước xử lý (Ticket Step)", description = "Chỉ cho phép STAFF được phân công trực tiếp (assignee) chuyển trạng thái theo luồng ASSIGNED -> IN_PROGRESS -> RESOLVED. Khi chuyển sang RESOLVED bắt buộc hoàn thành 100% checklist; nếu bước có isPDF = true bắt buộc nộp PDF nghiệm thu, nếu isImage = true bắt buộc nộp bằng chứng xử lý (ResolutionEvidence), nếu cả hai đều false có thể chuyển sang RESOLVED ngay sau khi hoàn thành checklist. Không cho phép chuyển sang COMPLETED/CANCELLED.")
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
            summary = "Cập nhật bước xử lý bổ sung (Additional Ticket Step)",
            description = "Chỉ cho phép đúng Manager đã tạo bước bổ sung cập nhật khi bước chưa đạt RESOLVED/COMPLETED/CANCELLED. Chặn sửa bước gốc từ workflow của Admin."
    )
    public ResponseEntity<BaseResponse<TicketStepResponse>> updateAdditionalTicketStep(
            @PathVariable UUID ticketStepId,
            @Valid @RequestBody UpdateTicketStepRequest request) {
        TicketStepResponse response = ticketStepService.updateAdditionalTicketStep(ticketStepId, request);
        return ResponseEntity.ok(BaseResponse.success("Cập nhật bước xử lý bổ sung thành công", response));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('MANAGER')")
    @Operation(summary = "Xóa mềm bước xử lý (Soft delete)", description = "Chỉ cho phép vai trò MANAGER. Chặn STAFF, ADMIN và các vai trò khác.")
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

    @GetMapping("/{stepId}/sub-steps")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(
            summary = "Lấy danh sách checklist (sub-steps) của một bước xử lý",
            description = "Trả về danh sách các mục checklist đã sao chép vào bước xử lý, sắp xếp theo orderIndex tăng dần."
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
