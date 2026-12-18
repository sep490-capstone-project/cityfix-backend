package com.cityfix.backend.util;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class WorkflowSignatureUtils {

    public static final int MAX_SUB_CATEGORIES_PER_WORKFLOW = 27;
    public static final int MAX_SIGNATURE_LENGTH = 1000;

    private WorkflowSignatureUtils() {
        // Utility class
    }

    /**
     * Sinh khóa chuẩn hóa subcategory_signature từ tập subCategoryIds:
     * từ chối null -> lọc trùng -> chữ thường -> sắp xếp tăng dần -> nối bằng dấu ",".
     */
    public static String buildSignature(Collection<UUID> subCategoryIds) {
        if (subCategoryIds == null || subCategoryIds.isEmpty()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Danh sách sự cố phụ không được để trống");
        }
        List<String> rawIds = new ArrayList<>(subCategoryIds.size());
        for (UUID id : subCategoryIds) {
            if (id == null) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "Mã sự cố phụ không được null");
            }
            rawIds.add(id.toString().toLowerCase(Locale.ROOT));
        }
        List<String> normalizedIds = rawIds.stream()
                .distinct()
                .sorted()
                .toList();
        if (normalizedIds.size() > MAX_SUB_CATEGORIES_PER_WORKFLOW) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Một quy trình mẫu chỉ hỗ trợ tối đa " + MAX_SUB_CATEGORIES_PER_WORKFLOW + " sự cố phụ"
            );
        }
        String signature = String.join(",", normalizedIds);
        if (signature.length() > MAX_SIGNATURE_LENGTH) {
            throw new AppException(
                    ErrorCode.VALIDATION_ERROR,
                    "Chữ ký tổ hợp sự cố phụ vượt quá độ dài tối đa " + MAX_SIGNATURE_LENGTH + " ký tự"
            );
        }
        return signature;
    }
}
