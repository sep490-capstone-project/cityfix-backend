package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.UpdateWorkflowStatusRequest;
import com.cityfix.backend.model.dto.request.WorkflowRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.WorkflowResponse;
import com.cityfix.backend.model.dto.response.WorkflowStepSuggestionResponse;
import com.cityfix.backend.service.WorkflowService;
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
@RequestMapping("/api/v1/admin/workflows")
@RequiredArgsConstructor
@Tag(name = "ADMIN Workflow API", description = "CRUD quy trình xử lý mẫu (Workflow) đơn và đa SubCategory với đồ thị phụ thuộc DAG")
public class AdminWorkflowController {

    private final WorkflowService workflowService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Tạo mới quy trình mẫu (đơn hoặc đa SubCategory)")
    public ResponseEntity<BaseResponse<WorkflowResponse>> createWorkflow(
            @Valid @RequestBody WorkflowRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Tạo quy trình mẫu thành công", workflowService.createWorkflow(request)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Cập nhật thông tin quy trình mẫu và cấu trúc DAG các bước")
    public ResponseEntity<BaseResponse<WorkflowResponse>> updateWorkflow(
            @PathVariable UUID id,
            @Valid @RequestBody WorkflowRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Cập nhật quy trình mẫu thành công", workflowService.updateWorkflow(id, request)));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Bật/tắt trạng thái kích hoạt (isActive) của quy trình mẫu")
    public ResponseEntity<BaseResponse<WorkflowResponse>> updateWorkflowStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateWorkflowStatusRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Cập nhật trạng thái quy trình mẫu thành công", workflowService.updateWorkflowStatus(id, request)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Xóa mềm quy trình mẫu")
    public ResponseEntity<BaseResponse<Void>> deleteWorkflow(@PathVariable UUID id) {
        workflowService.deleteWorkflow(id);
        return ResponseEntity.ok(BaseResponse.success("Xóa quy trình mẫu thành công", null));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Lấy danh sách quy trình mẫu")
    public ResponseEntity<BaseResponse<List<WorkflowResponse>>> getAllWorkflows(
            @RequestParam(value = "activeOnly", required = false, defaultValue = "false") boolean activeOnly,
            @RequestParam(value = "search", required = false) String search) {
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách quy trình mẫu thành công", workflowService.getAllWorkflows(activeOnly, search)));
    }

    @GetMapping("/match")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Tra cứu quy trình mẫu đang active khớp với tổ hợp subCategoryIds")
    public ResponseEntity<BaseResponse<WorkflowResponse>> matchActiveWorkflow(
            @RequestParam("subCategoryIds") List<UUID> subCategoryIds) {
        return ResponseEntity.ok(BaseResponse.success("Khớp quy trình mẫu thành công", workflowService.findActiveWorkflowBySubCategoryIds(subCategoryIds)));
    }

    @GetMapping("/suggest-steps")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Gom toàn bộ Step từ danh sách subCategoryIds và đánh dấu bước trùng tên tiềm ẩn")
    public ResponseEntity<BaseResponse<WorkflowStepSuggestionResponse>> suggestSteps(
            @RequestParam("subCategoryIds") List<UUID> subCategoryIds) {
        return ResponseEntity.ok(BaseResponse.success("Gợi ý danh sách bước xử lý thành công", workflowService.suggestStepsForSubCategories(subCategoryIds)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Xem chi tiết quy trình mẫu theo ID")
    public ResponseEntity<BaseResponse<WorkflowResponse>> getWorkflowById(@PathVariable UUID id) {
        return ResponseEntity.ok(BaseResponse.success("Lấy thông tin quy trình mẫu thành công", workflowService.getWorkflowById(id)));
    }
}
