package com.cityfix.backend.controller;

import com.cityfix.backend.model.dto.request.ReorderSubStepsRequest;
import com.cityfix.backend.model.dto.request.SubStepRequest;
import com.cityfix.backend.model.dto.response.BaseResponse;
import com.cityfix.backend.model.dto.response.SubStepResponse;
import com.cityfix.backend.service.SubStepService;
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
@RequestMapping("/api/v1/admin/sub-steps")
@RequiredArgsConstructor
@Tag(name = "ADMIN SubStep API", description = "CRUD danh sách checklist mẫu (Sub-step) cho từng Step")
public class AdminSubStepController {

    private final SubStepService subStepService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Tạo mới sub-step checklist mẫu")
    public ResponseEntity<BaseResponse<SubStepResponse>> createSubStep(
            @Valid @RequestBody SubStepRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Tạo bước con thành công", subStepService.createSubStep(request)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Cập nhật sub-step checklist mẫu")
    public ResponseEntity<BaseResponse<SubStepResponse>> updateSubStep(
            @PathVariable UUID id,
            @Valid @RequestBody SubStepRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Cập nhật bước con thành công", subStepService.updateSubStep(id, request)));
    }

    @PutMapping("/step/{stepId}/reorder")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Sắp xếp lại thứ tự thực hiện của toàn bộ sub-step thuộc một Step")
    public ResponseEntity<BaseResponse<List<SubStepResponse>>> reorderSubSteps(
            @PathVariable UUID stepId,
            @Valid @RequestBody ReorderSubStepsRequest request) {
        return ResponseEntity.ok(BaseResponse.success("Sắp xếp thứ tự bước con thành công", subStepService.reorderSubSteps(stepId, request)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Xóa mềm sub-step checklist mẫu")
    public ResponseEntity<BaseResponse<Void>> deleteSubStep(@PathVariable UUID id) {
        subStepService.deleteSubStep(id);
        return ResponseEntity.ok(BaseResponse.success("Xóa bước con thành công", null));
    }

    @Deprecated(forRemoval = true)
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(
            summary = "Xem chi tiết một sub-step mẫu",
            description = "DEPRECATED: Lấy theo từng Step qua GET /api/v1/admin/sub-steps/step/{stepId}.",
            deprecated = true
    )
    public ResponseEntity<BaseResponse<SubStepResponse>> getSubStepById(@PathVariable UUID id) {
        return ResponseEntity.ok(BaseResponse.success("Lấy thông tin bước con thành công", subStepService.getSubStepById(id)));
    }

    @GetMapping("/step/{stepId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Lấy danh sách checklist mẫu của một Step theo thứ tự")
    public ResponseEntity<BaseResponse<List<SubStepResponse>>> getSubStepsByStepId(@PathVariable UUID stepId) {
        return ResponseEntity.ok(BaseResponse.success("Lấy danh sách bước con thành công", subStepService.getSubStepsByStepId(stepId)));
    }
}
