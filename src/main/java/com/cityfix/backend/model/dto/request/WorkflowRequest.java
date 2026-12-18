package com.cityfix.backend.model.dto.request;

import com.cityfix.backend.model.enums.ManagementLevel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowRequest {

    @NotBlank(message = "Tên quy trình mẫu không được để trống")
    @Size(max = 200, message = "Tên quy trình mẫu không được vượt quá 200 ký tự")
    private String name;

    @Size(max = 1000, message = "Mô tả quy trình mẫu không được vượt quá 1000 ký tự")
    private String description;

    private Boolean isActive;

    @NotEmpty(message = "Danh sách sự cố phụ (subCategoryIds) không được để trống")
    @Size(max = 27, message = "Một quy trình mẫu chỉ hỗ trợ tối đa 27 sự cố phụ")
    private List<@NotNull(message = "Mã sự cố phụ không được null") UUID> subCategoryIds;

    @NotEmpty(message = "Danh sách bước xử lý (steps) không được để trống")
    private List<@Valid @NotNull(message = "Thông tin bước xử lý không được null") WorkflowStepItemRequest> steps;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WorkflowStepItemRequest {

        @NotNull(message = "Mã bước xử lý (stepId) không được để trống")
        private UUID stepId;

        @Min(value = 1, message = "Thứ tự hiển thị (orderIndex) phải từ 1 trở lên")
        private Integer orderIndex;

        private ManagementLevel managementLevel;

        private List<@NotNull(message = "Mã bước tiên quyết (dependsOnStepIds) không được null") UUID> dependsOnStepIds;
    }
}
