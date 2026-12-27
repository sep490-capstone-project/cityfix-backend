package com.cityfix.backend.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    EMAIL_ALREADY_EXISTS(
            HttpStatus.CONFLICT,
            "Email đã tồn tại"
    ),

    PHONE_ALREADY_EXISTS(
            HttpStatus.CONFLICT,
            "Số điện thoại đã tồn tại"
    ),

    TICKET_CANNOT_UPVOTE(
            HttpStatus.BAD_REQUEST,
            "Không thể bình chọn vé đã đóng hoặc đã hoàn thành"
    ),

    TICKET_ALREADY_UPVOTED(
            HttpStatus.BAD_REQUEST,
            "Bạn đã bình chọn cho báo cáo này rồi"
    ),

    TICKET_CREATOR_CANNOT_UPVOTE(
            HttpStatus.BAD_REQUEST,
            "Bạn không thể bình chọn cho báo cáo do chính mình tạo"
    ),

    ACCOUNT_REACTIVATION_REQUIRED(
            HttpStatus.CONFLICT,
            "Tài khoản đã tồn tại nhưng đã bị xóa. Vui lòng gửi yêu cầu kích hoạt lại cho quản trị viên."
    ),

    UNAUTHENTICATED(
            HttpStatus.UNAUTHORIZED,
            "Chưa xác thực"
    ),

    VALIDATION_ERROR(
            HttpStatus.BAD_REQUEST,
            "Lỗi xác thực"
    ),

    ROLE_NOT_FOUND(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Role not found"
    ),

    ACCOUNT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy tài khoản"
    ),

    CATEGORY_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy danh mục"
    ),

    SUBCATEGORY_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy sự cố phụ"
    ),

    STEP_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy bước"
    ),

    ACCOUNT_ALREADY_VERIFIED(
            HttpStatus.CONFLICT,
            "Tài khoản đã được xác minh"
    ),

    INVALID_PASSWORD(
            HttpStatus.UNAUTHORIZED,
            "Sai mật khẩu"
    ),

    ACCOUNT_TEMPORARILY_LOCKED(
            HttpStatus.TOO_MANY_REQUESTS,
            "Tài khoản tạm thời bị khóa do nhập sai mật khẩu quá nhiều lần"
    ),

    ACCOUNT_BANNED(
            HttpStatus.FORBIDDEN,
            "Tài khoản đã bị chặn"
    ),

    OTP_EXPIRED(
            HttpStatus.BAD_REQUEST,
            "OTP đã hết hạn hoặc không tìm thấy"
    ),

    OTP_INVALID(
            HttpStatus.BAD_REQUEST,
            "OTP không hợp lệ"
    ),

    OTP_COOLDOWN(
            HttpStatus.TOO_MANY_REQUESTS,
            "Vui lòng chờ trước khi yêu cầu mã OTP mới"
    ),

    INVALID_FILE_FORMAT(
            HttpStatus.BAD_REQUEST,
            "Định dạng tệp không hợp lệ. Chấp nhận các định dạng ảnh (JPG, PNG, WEBP, ...) và video (MP4, MOV, WEBM, ...)."
    ),

    FILE_SIZE_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "Kích thước tệp vượt quá giới hạn cho phép (Ảnh <= 10MB, Video <= 50MB)."
    ),

    FILE_COUNT_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "Số lượng tệp vượt quá giới hạn tối đa cho phép (tối đa 7 tệp)."
    ),

    IMAGE_UPLOAD_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Tải tệp lên thất bại. Vui lòng thử lại sau."
    ),

    DEPARTMENT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy cơ quan phụ trách"
    ),

    DEPARTMENT_NAME_EXISTS(
            HttpStatus.CONFLICT,
            "Tên cơ quan phụ trách đã tồn tại"
    ),

    ROUTING_RULE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy quy tắc định tuyến"
    ),

    ROUTING_RULE_CONFLICT(
            HttpStatus.CONFLICT,
            "Quy tắc định tuyến cho khu vực và loại sự cố này đã tồn tại"
    ),

    ZONE_CATEGORY_JURISDICTION_NOT_FOUND(
            HttpStatus.BAD_REQUEST,
            "Khu vực này chưa được cấu hình phân cấp quản lý cho danh mục sự cố đã chọn"
    ),

    ROUTING_RULE_LEVEL_MISMATCH(
            HttpStatus.FORBIDDEN,
            "Phòng ban không có quyền xử lý: phân cấp của phòng ban không trùng với phân cấp quản lý của khu vực và danh mục này"
    ),

    TICKET_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy vé"
    ),

    TICKET_NOT_INITIATED(
            HttpStatus.BAD_REQUEST,
            "Vé không ở trạng thái khởi tạo"
    ),

    USER_NOT_IN_DEPARTMENT(
            HttpStatus.FORBIDDEN,
            "Người dùng không thuộc cơ quan / phòng ban nào"
    ),

    TICKET_INVALID_STATUS(
            HttpStatus.BAD_REQUEST,
            "Vé ở trạng thái không thể thực hiện thao tác này"
    ),

    FORBIDDEN(
            HttpStatus.FORBIDDEN,
            "Không có quyền thực hiện thao tác này"
    ),

    INVALID_REQUEST(
            HttpStatus.BAD_REQUEST,
            "Yêu cầu không hợp lệ"
    ),

    EVIDENCE_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "Yêu cầu phải có ít nhất 1 bằng chứng xử lý để hoàn tất"
    ),

    INVALID_STATUS_TRANSITION(
            HttpStatus.BAD_REQUEST,
            "Luồng chuyển trạng thái không hợp lệ"
    ),

    STAFF_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy cán bộ phụ trách hợp lệ"
    ),

    DEPARTMENT_NOT_CONFIGURED(
            HttpStatus.BAD_REQUEST,
            "Cơ quan phụ trách chưa có cấu hình cán bộ đại diện hợp lệ"
    ),

    INVALID_ROUTING_CONFIGURATION(
            HttpStatus.BAD_REQUEST,
            "Cấu hình định tuyến không hợp lệ"
    ),

    RATING_ALREADY_EXISTS(
            HttpStatus.CONFLICT,
            "Người dùng đã đánh giá vé này rồi"
    ),

    TICKET_NOT_PERMITTED_TO_RATE(
            HttpStatus.FORBIDDEN,
            "Chỉ người tạo vé hoặc người theo dõi vé mới có quyền đánh giá"
    ),

    TICKET_NOT_COMPLETED(
            HttpStatus.BAD_REQUEST,
            "Chỉ có thể đánh giá vé khi vé đã hoàn tất xử lý"
    ),

    RATING_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy đánh giá"
    ),

    NOTIFICATION_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy thông báo"
    ),

    STEP_CYCLE_DETECTED(
            HttpStatus.BAD_REQUEST,
            "Phát hiện vòng lặp phụ thuộc khép kín giữa các bước xử lý (Dependency Cycle Detected)"
    ),

    ANCHOR_STEP_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "Vé phải có ít nhất 1 bước mở đầu không phụ thuộc vào bước nào khác (Anchor Step Required)"
    ),

    INVALID_STEP_DEPENDENCY(
            HttpStatus.BAD_REQUEST,
            "Phụ thuộc bước xử lý không hợp lệ (không thuộc cùng vé hoặc tự phụ thuộc)"
    ),

    STEP_PREREQUISITES_NOT_MET(
            HttpStatus.BAD_REQUEST,
            "Chưa thể thực hiện bước này do các bước phụ thuộc tiên quyết chưa hoàn thành"
    ),

    STEP_DEADLINE_EXCEEDED(
            HttpStatus.BAD_REQUEST,
            "Bước xử lý đã quá hạn deadline. Bạn không thể tải lên bằng chứng hoặc chuyển trạng thái; vui lòng liên hệ quản lý để gia hạn."
    ),

    DUPLICATE_STEP_ASSIGNMENT(
            HttpStatus.BAD_REQUEST,
            "Không được giao trùng một bước xử lý nhiều lần trong vé."
    ),

    MANAGER_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy người quản lý phụ trách phòng ban của bạn"
    ),

    INVALID_TOKEN(
            HttpStatus.BAD_REQUEST,
            "Token xác thực không hợp lệ"
    ),

    TOKEN_EXPIRED(
            HttpStatus.UNAUTHORIZED,
            "Phiên đăng nhập đã hết hạn, vui lòng làm mới token"
    ),

    INVALID_REFRESH_TOKEN(
            HttpStatus.UNAUTHORIZED,
            "Refresh token không hợp lệ, đã hết hạn hoặc đã bị thu hồi"
    ),

    USER_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy người dùng"
    ),

    AI_PROMPT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Chưa có tệp AI Prompt nào trong hệ thống"
    ),

    AI_PROMPT_INVALID_FILE(
            HttpStatus.BAD_REQUEST,
            "Tệp AI Prompt không hợp lệ. Chỉ chấp nhận tệp .txt (tối đa 2MB) có nội dung."
    ),

    AI_PROMPT_PDF_CONVERSION_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Không thể chuyển đổi nội dung AI Prompt sang tệp PDF."
    ),

    AI_PROMPT_UPLOAD_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Tải tệp AI Prompt PDF lên Cloudinary thất bại."
    ),

    SPECIALTY_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy chuyên môn"
    ),

    SPECIALTY_NAME_EXISTS(
            HttpStatus.CONFLICT,
            "Tên chuyên môn đã tồn tại"
    ),

    THIRD_PARTY_SINGLE_STAFF_LIMIT(
            HttpStatus.CONFLICT,
            "Cơ quan bên thứ 3 (THIRD_PARTY) chỉ được phép có duy nhất 1 tài khoản Staff đang hoạt động"
    ),

    USER_NOT_STAFF(
            HttpStatus.BAD_REQUEST,
            "Tài khoản mục tiêu không có vai trò STAFF"
    ),

    SUB_STEP_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy bước con (checklist mẫu)"
    ),

    WORKFLOW_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy quy trình mẫu"
    ),

    WORKFLOW_NAME_EXISTS(
            HttpStatus.CONFLICT,
            "Tên quy trình mẫu đã tồn tại"
    ),

    WORKFLOW_SIGNATURE_EXISTS(
            HttpStatus.CONFLICT,
            "Đã tồn tại quy trình mẫu đang hoạt động cho tổ hợp sự cố phụ này"
    ),

    WORKFLOW_DUPLICATE_STEP(
            HttpStatus.BAD_REQUEST,
            "Không được chọn trùng cùng một bước xử lý trong một quy trình mẫu"
    ),

    WORKFLOW_STEP_SUBCATEGORY_MISMATCH(
            HttpStatus.BAD_REQUEST,
            "Bước xử lý không thuộc danh sách sự cố phụ của quy trình mẫu"
    ),

    STEP_IN_USE_BY_WORKFLOW(
            HttpStatus.CONFLICT,
            "Bước xử lý đang được sử dụng trong quy trình mẫu, không thể xóa hoặc chuyển sang sự cố phụ không thuộc quy trình"
    ),

    JURISDICTION_ZONE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy phân vùng địa lý xử lý sự cố"
    ),

    JURISDICTION_CSV_INVALID(
            HttpStatus.BAD_REQUEST,
            "Tệp CSV phân vùng địa lý không hợp lệ"
    ),

    JURISDICTION_GEOMETRY_INVALID(
            HttpStatus.BAD_REQUEST,
            "Dữ liệu hình học WKT không hợp lệ"
    ),

    JURISDICTION_OVERLAP_DETECTED(
            HttpStatus.CONFLICT,
            "Phát hiện chồng lấn không gian giữa các phân vùng cùng loại sự cố và cùng mức ưu tiên"
    ),

    ADMINISTRATIVE_BOUNDARY_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy ranh giới địa giới hành chính"
    ),

    TICKET_STEP_SUB_STEP_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy mục checklist của bước xử lý"
    ),

    SUB_STEPS_INCOMPLETE(
            HttpStatus.BAD_REQUEST,
            "Vui lòng hoàn thành tất cả các mục checklist trước khi hoàn tất bước xử lý"
    ),

    ACCEPTANCE_INVALID_PDF_FILE(
            HttpStatus.BAD_REQUEST,
            "Tệp nghiệm thu không hợp lệ (chỉ chấp nhận tệp PDF hợp lệ, dung lượng tối đa 20MB)"
    ),

    ACCEPTANCE_FILE_UPLOAD_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Tải tệp PDF nghiệm thu lên Cloudinary thất bại"
    ),

    ACCEPTANCE_FILE_DOWNLOAD_FAILED(
            HttpStatus.BAD_GATEWAY,
            "Không thể tải xuống tệp PDF nghiệm thu từ kho lưu trữ"
    ),

    STEP_ACCEPTANCE_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy tài liệu nghiệm thu bước xử lý"
    ),

    STEP_ACCEPTANCE_NOT_PENDING(
            HttpStatus.CONFLICT,
            "Chỉ được phép duyệt hoặc từ chối tài liệu nghiệm thu đang ở trạng thái PENDING"
    ),

    STEP_ACCEPTANCE_PDF_REQUIRED(
            HttpStatus.BAD_REQUEST,
            "Cần nộp ít nhất 1 tài liệu nghiệm thu PDF hợp lệ (PENDING hoặc APPROVED) trước khi đánh dấu hoàn thành bước"
    ),

    STEP_ACCEPTANCE_DELETE_FORBIDDEN(
            HttpStatus.CONFLICT,
            "Không thể xóa tài liệu nghiệm thu bước đã được phê duyệt (APPROVED)"
    ),

    ACCEPTANCE_STEPS_INCOMPLETE(
            HttpStatus.BAD_REQUEST,
            "Tất cả các bước xử lý của sự cố phải đạt trạng thái COMPLETED trước khi tạo biên bản nghiệm thu tổng"
    ),

    ACCEPTANCE_REPORT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "Không tìm thấy biên bản nghiệm thu tổng"
    ),

    ACCEPTANCE_REPORT_LOCKED(
            HttpStatus.CONFLICT,
            "Biên bản nghiệm thu tổng này đã bị khóa, không thể xác nhận hoặc tranh chấp"
    ),

    ACCEPTANCE_REPORT_DELETE_FORBIDDEN(
            HttpStatus.CONFLICT,
            "Không thể xóa biên bản nghiệm thu tổng đã hoàn tất (COMPLETED)"
    ),

    ACCEPTANCE_TICKET_ALREADY_COMPLETED(
            HttpStatus.CONFLICT,
            "Sự cố đã hoàn thành nghiệm thu (COMPLETED), không thể tạo thêm biên bản mới"
    ),

    ACCEPTANCE_CONFIRMATION_NOT_FOUND(
            HttpStatus.FORBIDDEN,
            "Bạn không nằm trong danh sách nhân sự xác nhận của biên bản nghiệm thu này"
    ),

    ACCEPTANCE_CONFIRMATION_ALREADY_RESPONDED(
            HttpStatus.CONFLICT,
            "Bạn đã gửi phản hồi cho phiên bản biên bản nghiệm thu này rồi, không thể ghi đè"
    ),

    TICKET_STEP_IMMUTABLE_ADMIN_FLOW(
            HttpStatus.FORBIDDEN,
            "Không thể chỉnh sửa hoặc xóa bước xử lý thuộc quy trình gốc của hệ thống"
    ),

    TICKET_STEP_NOT_OWNER(
            HttpStatus.FORBIDDEN,
            "Chỉ quản lý đã tạo bước bổ sung này mới có quyền chỉnh sửa hoặc xóa"
    ),

    TICKET_STEP_STATUS_LOCKED(
            HttpStatus.CONFLICT,
            "Không thể chỉnh sửa hoặc xóa bước xử lý đã đạt trạng thái RESOLVED, COMPLETED hoặc CANCELLED"
    ),

    TICKET_STEP_ACCEPTANCE_OPEN(
            HttpStatus.CONFLICT,
            "Sự cố đang có biên bản nghiệm thu tổng chưa khóa, không thể thêm hoặc thay đổi bước xử lý"
    ),

    TICKET_STEP_INVALID_TARGET_STATUS(
            HttpStatus.BAD_REQUEST,
            "Trạng thái của bước tiền đề hoặc bước hậu đề không hợp lệ để nối phụ thuộc"
    ),

    TICKET_NOT_AT_QUEUE_HEAD(
            HttpStatus.BAD_REQUEST,
            "Chỉ có thể chuyển sang Đang xử lý (IN_PROGRESS) đối với vé đang ở đầu hàng chờ của bạn"
    );

    private final HttpStatus status;
    private final String message;
}

