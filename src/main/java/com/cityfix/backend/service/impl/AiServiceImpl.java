package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.request.AiAnalyzeRequest;
import com.cityfix.backend.model.dto.response.AiAnalyzeResponse;
import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;
import com.cityfix.backend.model.dto.response.LocationBoundary;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.Priority;
import com.cityfix.backend.repository.CategoryRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.service.AiService;
import com.cityfix.backend.service.JurisdictionResolutionService;
import com.cityfix.backend.service.LocationService;
import com.cityfix.backend.util.AiPriorityCalculator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.InputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
@Slf4j
public class AiServiceImpl implements AiService {

    public static final int MAX_MEDIA_COUNT = 7;
    public static final double SUBCATEGORY_MATCH_THRESHOLD = 70.0;
    public static final String OTHER_CATEGORY_NAME = "Khác";
    public static final String OTHER_SUBCATEGORY_NAME = "Khác";
    private static final BigDecimal DEFAULT_LOW_CONFIDENCE_SCORE = BigDecimal.valueOf(65.0);

    @Value("${gemini.api.key:GEMINI_API_KEY}")
    private String apiKey;

    @Value("${gemini.model:gemini-3.5-flash}")
    private String geminiModel;

    private RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CategoryRepository categoryRepository;
    private final SubCategoryRepository subCategoryRepository;
    private final LocationService locationService;
    private final JurisdictionResolutionService jurisdictionResolutionService;

    @Autowired
    public AiServiceImpl(
            CategoryRepository categoryRepository,
            SubCategoryRepository subCategoryRepository,
            LocationService locationService,
            JurisdictionResolutionService jurisdictionResolutionService
    ) {
        this.categoryRepository = categoryRepository;
        this.subCategoryRepository = subCategoryRepository;
        this.locationService = locationService;
        this.jurisdictionResolutionService = jurisdictionResolutionService;
    }

    AiServiceImpl(CategoryRepository categoryRepository, SubCategoryRepository subCategoryRepository) {
        this(categoryRepository, subCategoryRepository, null, null);
    }

    record MediaData(String mimeType, String base64) {}

    @Override
    public AiAnalyzeResponse analyzeMedia(String mediaUrl) {
        AiAnalyzeRequest request = new AiAnalyzeRequest();
        if (mediaUrl != null && !mediaUrl.trim().isEmpty()) {
            request.setMediaUrls(List.of(mediaUrl.trim()));
        }
        return analyze(request);
    }

    @Override
    public AiAnalyzeResponse analyzeMedia(List<String> mediaUrls) {
        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(mediaUrls);
        return analyze(request);
    }

    @Override
    public AiAnalyzeResponse analyze(AiAnalyzeRequest request) {
        try {
            List<String> urls = request.extractAllMediaUrls();
            if (urls.isEmpty()) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Ít nhất một Media URL là bắt buộc");
            }

            boolean hasCoordinates = validateAndCheckCoordinates(request.getLatitude(), request.getLongitude());

            // Giới hạn tối đa 7 ảnh/video (đồng bộ với giới hạn upload tối đa 7 tệp của hệ thống)
            if (urls.size() > MAX_MEDIA_COUNT) {
                log.info("Giới hạn số lượng tệp media phân tích từ {} xuống {} tệp đầu tiên", urls.size(), MAX_MEDIA_COUNT);
                urls = urls.subList(0, MAX_MEDIA_COUNT);
            }

            // 1. Tải song song tất cả các hình ảnh / video bất đồng bộ
            List<CompletableFuture<MediaData>> downloadFutures = urls.stream()
                    .map(url -> CompletableFuture.supplyAsync(() -> downloadSingleMedia(url)))
                    .toList();

            List<MediaData> downloadedMediaList = downloadFutures.stream()
                    .map(CompletableFuture::join)
                    .filter(Objects::nonNull)
                    .toList();

            if (downloadedMediaList.isEmpty()) {
                throw new AppException(ErrorCode.INVALID_REQUEST, "Không thể tải được nội dung hình ảnh từ danh sách URL đã cung cấp");
            }
            log.info("Đã tải thành công {}/{} tệp media để gửi tới Gemini", downloadedMediaList.size(), urls.size());

            // 2. Lấy danh sách Categories, SubCategories và thông tin khu vực/phân cấp quản lý (nếu có GPS) từ Database
            List<Category> categories = new ArrayList<>(categoryRepository.findAllByIsDeletedFalse());
            List<SubCategory> subCategories = new ArrayList<>(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse());
            SubCategory otherSubCategory = resolveOrCreateOtherSubCategory(categories, subCategories);

            LocationBoundary locationBoundary = null;
            List<JurisdictionResolutionResponse> matchedJurisdictions = Collections.emptyList();
            Map<UUID, JurisdictionResolutionResponse> jurisdictionByCategoryId = new LinkedHashMap<>();

            if (hasCoordinates) {
                double lat = request.getLatitude();
                double lng = request.getLongitude();
                if (locationService != null) {
                    try {
                        locationBoundary = locationService.getBoundaryFromCoordinates(lat, lng);
                    } catch (Exception ex) {
                        log.warn("Không thể tra cứu địa giới hành chính cho ({}, {}): {}", lat, lng, ex.getMessage());
                    }
                }
                if (jurisdictionResolutionService != null) {
                    try {
                        List<JurisdictionResolutionResponse> resolved =
                                jurisdictionResolutionService.resolveAllJurisdictions(lat, lng);
                        if (resolved != null && !resolved.isEmpty()) {
                            matchedJurisdictions = resolved;
                            for (JurisdictionResolutionResponse j : resolved) {
                                if (j != null && j.getCategoryId() != null) {
                                    jurisdictionByCategoryId.putIfAbsent(j.getCategoryId(), j);
                                }
                            }
                        }
                    } catch (Exception ex) {
                        log.warn("Không thể tra cứu phân vùng quản lý PostGIS cho ({}, {}): {}", lat, lng, ex.getMessage());
                    }
                }
            }

            String locationContextStr = hasCoordinates
                    ? buildLocationContextSection(request.getLatitude(), request.getLongitude(), locationBoundary, matchedJurisdictions)
                    : "";
            String locationClassificationRule = hasCoordinates
                    ? "   - QUY TẮC PHÂN LOẠI THEO KHU VỰC & PHÂN CẤP QUẢN LÝ (BẮT BUỘC KHI CÓ TỌA ĐỘ GPS):\n"
                    + "       + Sau khi nhận diện loại sự cố thực tế từ hình ảnh/video, BẮT BUỘC đối chiếu với mục 'THÔNG TIN KHU VỰC & PHÂN CẤP QUẢN LÝ TỪ DATABASE' và thuộc tính 'Phân cấp tại tọa độ hiện trường' / 'Cấp quản lý mặc định' của từng Category và SubCategory.\n"
                    + "       + Nếu trong danh mục tham chiếu có NHIỀU Category hoặc SubCategory cho cùng một loại sự cố nhưng phân tách theo cấp quản lý (ví dụ: 'Cây xanh cấp Phường' [WARD] và 'Cây xanh cấp Thành phố' [CITY], hoặc hạ tầng cấp Phường vs cấp Thành phố):\n"
                    + "           * Nếu tọa độ hiện trường KHỚP vùng/tuyến cấp CITY (hoặc THIRD_PARTY) trong bảng phân vùng quản lý cho loại sự cố đó -> BẮT BUỘC chọn SubCategory thuộc nhóm/cấp CITY (hoặc THIRD_PARTY) tương ứng, TUYỆT ĐỐI KHÔNG chọn bản cấp WARD.\n"
                    + "           * Nếu tọa độ hiện trường KHÔNG khớp vùng/tuyến cấp CITY nào (hoặc khớp vùng WARD) -> BẮT BUỘC chọn SubCategory thuộc nhóm/cấp WARD tương ứng, TUYỆT ĐỐI KHÔNG chọn bản cấp CITY.\n"
                    + "       + Nếu trong Database chỉ có 1 Category/SubCategory duy nhất cho loại sự cố đó (không phân tách theo cấp Phường/Thành phố) -> vẫn chọn SubCategory đó bình thường khi độ tương đồng >= 70%.\n"
                    : "";

            String categoriesStr = buildCategoriesReferenceString(
                    categories, subCategories, hasCoordinates, jurisdictionByCategoryId
            );
            String otherSubCatIdStr = (otherSubCategory != null && otherSubCategory.getSubCategoryId() != null)
                    ? otherSubCategory.getSubCategoryId().toString()
                    : OTHER_SUBCATEGORY_NAME;

            // 3. Xây dựng Prompt phân tích đa ảnh/video (tối đa 7 tệp), nhận diện đa SubCategory theo ngưỡng 70% + đối chiếu vị trí GPS & phân cấp DB
            String prompt = "Bạn là chuyên gia thẩm định hiện trường và đánh giá rủi ro cơ sở hạ tầng đô thị cho hệ thống CityFix.\n"
                    + "Nhiệm vụ của bạn là rà soát khách quan, toàn diện TẤT CẢ các hình ảnh/video được cung cấp (có thể gồm tối đa " + MAX_MEDIA_COUNT + " tệp với nhiều góc chụp cận cảnh, toàn cảnh hoặc ghi nhận nhiều sự cố khác nhau tại cùng hiện trường) để:\n"
                    + "1. KIỂM TRA TÍNH HỢP LỆ:\n"
                    + "   - Xác định đây có phải sự cố cơ sở hạ tầng/môi trường đô thị hợp lệ không (ổ gà, sụt lún, vỡ ống nước, nắp cống hỏng/mất, ngập úng, cây ngã đổ, sự cố điện/đèn đường, rác thải ứ đọng, hư hỏng công trình công cộng...).\n"
                    + "   - Nếu KHÔNG hợp lệ (ảnh chân dung/selfie, ảnh chụp màn hình văn bản, phong cảnh bình thường không có sự cố, vật nuôi, đồ vật trong nhà...), trả về 'isValidIssue' = false, 'description' giải thích lý do từ chối bằng TIẾNG VIỆT, các trường còn lại để null.\n"
                    + "2. NHẬN DIỆN ĐA DANH MỤC SỰ CỐ & ĐỐI CHIẾU ĐỘ TƯƠNG ĐỒNG ĐẶC ĐIỂM ('isValidIssue' = true):\n"
                    + "   - Rà soát toàn bộ các ảnh/video được gửi lên để phát hiện và tách biệt TẤT CẢ các sự cố hạ tầng/môi trường đô thị đang xuất hiện rõ ràng trên hiện trường.\n"
                    + "   - Với MỖI sự cố quan sát được, đối chiếu các đặc điểm thị giác thực tế với 'Tên' và 'Đặc điểm nhận diện' của từng SubCategory cụ thể (không tính danh mục 'Khác') trong danh mục tham chiếu bên dưới để ước lượng tỷ lệ phần trăm (%) độ tương đồng (0.0 - 100.0):\n"
                    + "       + NẾU CÓ ÍT NHẤT 1 SỰ CỐ KHỚP ĐẶC ĐIỂM >= 70%: Chọn TẤT CẢ các mã UUID của những SubCategory cụ thể đạt độ tương đồng >= 70% đang xuất hiện rõ ràng trong (các) ảnh/video (có thể 1 hoặc nhiều mã UUID, không trùng lặp). Trả về 'confidenceScore' >= 70.0 phản ánh mức độ tương đồng đại diện/trung bình của các SubCategory cụ thể đã chọn (tuyệt đối không để chi tiết phụ kém rõ kéo điểm chung xuống dưới 70.0 khi đã có sự cố khớp rõ >= 70%).\n"
                    + "       + NẾU KHÔNG CÓ SỰ CỐ NÀO KHỚP ĐẶC ĐIỂM >= 70% (tất cả đều < 70%): Tức là đây VẪN LÀ sự cố hạ tầng/môi trường đô thị hợp lệ ('isValidIssue' = true), nhưng các đặc điểm trong ảnh/video giống dưới 70% so với tất cả các SubCategory cụ thể hiện có trong Database (hoặc là loại sự cố đô thị mới/khác chưa được mô tả trong danh sách cụ thể), bạn BẮT BUỘC phải chọn duy nhất mã UUID của SubCategory 'Khác' (ID: " + otherSubCatIdStr + ") và trả về 'confidenceScore' đúng bằng phần trăm tương đồng thực tế cao nhất so với các danh mục cụ thể (nhỏ hơn 70.0, ví dụ: 35.0, 50.0, 65.0).\n"
                    + "   - TUYỆT ĐỐI KHÔNG gán ép sự cố vào một SubCategory cụ thể khi đặc điểm thực tế giống dưới 70%.\n"
                    + locationClassificationRule
                    + "   - QUY TẮC ĐA SỰ CỐ (QUAN TRỌNG):\n"
                    + "       + Khi hiện trường (trong cùng 1 ảnh/video hoặc trải đều trên nhiều ảnh/video) có từ 2 sự cố rõ ràng trở lên — dù thuộc cùng một nhóm hay khác nhóm (VD: ổ gà/sụt lún mặt đường + rác thải ứ đọng; ngập úng diện rộng + nắp cống hư hỏng; cây ngã đổ + gãy trụ đèn/đứt dây điện; vỡ ống nước + sụt lún mặt đường) — PHẢI liệt kê ĐẦY ĐỦ mã UUID của tất cả các SubCategory cụ thể đạt ngưỡng >= 70%, KHÔNG bỏ sót sự cố thứ 2 trở đi.\n"
                    + "       + Chỉ KHÔNG gán dư các hệ quả phụ quá nhỏ nhặt hoặc trùng nghĩa (VD: ổ gà nhỏ có đọng ít nước mưa thì CHỈ chọn danh mục ổ gà/hư hỏng mặt đường, KHÔNG chọn thêm 'Ngập úng' trừ khi mặt đường xung quanh bị ngập).\n"
                    + "       + KHÔNG trộn UUID của 'Khác' chung với các SubCategory cụ thể; chỉ trả về duy nhất UUID của 'Khác' khi không có SubCategory cụ thể nào đạt >= 70%.\n"
                    + "3. NGUYÊN TẮC CHẤM ĐIỂM CHUẨN HÓA (THANG 1.0 - 10.0, CHỐNG THỔI PHỒNG ĐIỂM):\n"
                    + "   Hệ thống phân loại mức ưu tiên cuối cùng theo ngưỡng nghiêm ngặt: Dưới 6.0 = LOW (Thấp), từ 6.0 đến dưới 8.5 = MEDIUM (Trung bình), từ 8.5 trở lên = HIGH (Cao/Khẩn cấp).\n"
                    + "   Vì vậy bạn PHẢI chấm điểm bám sát bằng chứng thị giác thực tế theo 4 dải chuẩn sau, TUYỆT ĐỐI không chấm vọt lên 8-10 cho sự cố thông thường:\n"
                    + "   - 'severityScore' (MỨC ĐỘ HƯ HẠI VẬT LÝ):\n"
                    + "       + 1.0 - 3.5: Rất nhẹ/thẩm mỹ (vết nứt chân chim, bong tróc sơn, vài túi rác nhỏ trên vỉa hè, cỏ mọc).\n"
                    + "       + 4.0 - 5.9: Hư hại nhỏ - vừa, kết cấu xung quanh còn ổn định (ổ gà nông <5cm diện tích nhỏ, đọng vũng nước nhỏ, 1 bóng đèn đường tắt, rác sinh hoạt ứ đọng cục bộ).\n"
                    + "       + 6.0 - 8.4: Hư hại đáng kể (ổ gà rộng hoặc sâu 5-15cm, mặt đường bong tróc mảng lớn, nắp cống nứt/kênh lệch, cành cây lớn gãy, rò rỉ nước chảy tràn mặt đường, bãi rác tự phát lớn).\n"
                    + "       + 8.5 - 10.0: Hư hại nghiêm trọng/phá hủy kết cấu (hố sụt sâu 'hố tử thần', mất hoặc vỡ sập hoàn toàn nắp cống lộ hố sâu, cột điện nghiêng gãy/dây điện đứt rơi/chập cháy, cây cổ thụ bật gốc chắn ngang đường, vỡ ống nước chính phun mạnh gây xói lở, ngập sâu diện rộng).\n"
                    + "   - 'impact' (PHẠM VI ẢNH HƯỞNG LƯU THÔNG & CỘNG ĐỒNG):\n"
                    + "       + 1.0 - 3.5: Góc khuất, vỉa hè rộng, bãi đất trống, hầu như không cản trở người đi bộ hay xe cộ.\n"
                    + "       + 4.0 - 5.9: Đường hẻm nhỏ, đường nội bộ ít xe, hoặc sát lề đường dễ dàng lách tránh.\n"
                    + "       + 6.0 - 8.4: Chiếm một phần làn xe chạy trên đường phố dân sinh, gây cản trở giao thông hoặc ảnh hưởng nhiều hộ dân xung quanh.\n"
                    + "       + 8.5 - 10.0: Chắn ngang làn chính của trục đường lớn/ngã tư đông đúc, gây ùn tắc nghiêm trọng hoặc chia cắt lối đi.\n"
                    + "   - 'urgency' (TÍNH CẤP BÁCH / NGUY CƠ TAI NẠN TỨC THÌ):\n"
                    + "       + 1.0 - 3.5: Không có nguy cơ gây tai nạn, có thể xử lý theo kế hoạch bảo trì định kỳ.\n"
                    + "       + 4.0 - 5.9: Rủi ro va chạm thấp, người đi đường dễ quan sát từ xa, xử lý trong vài ngày là hợp lý.\n"
                    + "       + 6.0 - 8.4: Tiềm ẩn nguy cơ trượt ngã/va quệt xe máy nếu thiếu chú ý (đặc biệt vào ban đêm/trời mưa), cần xử lý sớm trong 24-48 giờ.\n"
                    + "       + 8.5 - 10.0: NGUY HIỂM TỨC THÌ đe dọa tính mạng, thương vong nặng hoặc cháy nổ/điện giật/sập bẫy giao thông bất ngờ, bắt buộc ứng cứu khẩn cấp ngay lập tức.\n"
                    + "   - 'context' (BỐI CẢNH XUNG QUANH LÀM TĂNG RỦI RO):\n"
                    + "       + 1.0 - 3.5: Khu vực vắng vẻ, tầm nhìn thoáng đãng, ban ngày khô ráo, sự cố nằm ngoài phần đường xe chạy.\n"
                    + "       + 4.0 - 5.9: Khu dân cư bình thường, hoặc ẢNH CHỤP CẬN CẢNH không nhìn thấy rõ bối cảnh đặc biệt xung quanh.\n"
                    + "       + 6.0 - 8.4: Khúc cua khuất tầm nhìn, ban đêm thiếu sáng, mặt đường trơn ướt, hoặc khu phố buôn bán đông người qua lại.\n"
                    + "       + 8.5 - 10.0: Nhìn thấy RÕ RÀNG trong ảnh sự cố nằm ngay cổng trường học/bệnh viện/chợ đông đúc, sát trạm biến áp/đường dây điện trần, hoặc nước ngập đục che khuất hoàn toàn hố sâu/chướng ngại vật.\n"
                    + "   - QUY TẮC CHỐNG SUY DIỄN (QUAN TRỌNG): Chỉ chấm điểm dựa trên những gì NHÌN THẤY TRONG ẢNH/VIDEO. Nếu người dùng chụp cận cảnh không thấy toàn cảnh đường phố hay công trình xung quanh, bắt buộc giữ 'impact' và 'context' ở mức trung lập (4.0 - 5.5 tùy bề mặt vỉa hè hay lòng đường nhựa), TUYỆT ĐỐI không tự suy đoán là đại lộ hay gần trường học/bệnh viện.\n"
                    + "4. ĐỊNH DẠNG JSON ĐẦU RA:\n"
                    + "   Trả về DUY NHẤT một đối tượng JSON hợp lệ (không bọc trong markdown ```json) gồm các trường:\n"
                    + "   - 'isValidIssue': boolean (true/false).\n"
                    + "   - 'subCategoryIds': Mảng các mã UUID chuẩn 36 ký tự từ danh mục tham chiếu (ít nhất 1 mã khi isValidIssue = true; trả về NHIỀU mã UUID nếu phát hiện nhiều sự cố rõ ràng cùng đạt độ tương đồng >= 70%; nếu không có SubCategory cụ thể nào đạt >= 70% thì chỉ trả về duy nhất UUID của SubCategory 'Khác': " + otherSubCatIdStr + ").\n"
                    + "   - 'severityScore': Số thực [1.0 - 10.0] (cho phép 1 chữ số thập phân, VD: 4.5, 6.5, 8.5).\n"
                    + "   - 'impact': Số thực [1.0 - 10.0].\n"
                    + "   - 'urgency': Số thực [1.0 - 10.0].\n"
                    + "   - 'context': Số thực [1.0 - 10.0].\n"
                    + "   - 'confidenceScore': Số thực từ 0.0 đến 100.0 thể hiện phần trăm (%) độ tương đồng của (các) SubCategory cụ thể đã chọn (>= 70.0 nếu đã chọn ít nhất 1 SubCategory cụ thể; chỉ < 70.0 khi không khớp SubCategory cụ thể nào và 'subCategoryIds' chỉ chứa UUID của SubCategory 'Khác').\n"
                    + "   - 'description': Mô tả khách quan, chi tiết hiện trạng sự cố bằng TIẾNG VIỆT.\n"
                    + "   - 'priorityReasoning': Giải thích ngắn gọn, tự nhiên bằng TIẾNG VIỆT, ghi thẳng các lý do và căn cứ thị giác thực tế (mức độ hư hại, phạm vi ảnh hưởng giao thông/cộng đồng, nguy cơ gây tai nạn, bối cảnh xung quanh) dẫn tới mức độ ưu tiên. TUYỆT ĐỐI KHÔNG ghi ký hiệu hay tên biến điểm số (như S, I, U, C, severityScore, impact, urgency, context) và KHÔNG ghi điểm số dạng 'S=9', 'I=8', '8.5/10' hay 'điểm 9' trong trường này.\n"
                    + locationContextStr
                    + "Danh mục SubCategory tham chiếu:\n" + categoriesStr;

            // 4. Chuẩn bị payload gửi Gemini (bao gồm nhiều visual parts + 1 text part)
            List<Map<String, Object>> parts = new ArrayList<>();
            for (MediaData md : downloadedMediaList) {
                Map<String, Object> inlineData = new HashMap<>();
                inlineData.put("mimeType", md.mimeType());
                inlineData.put("data", md.base64());

                Map<String, Object> mediaPart = new HashMap<>();
                mediaPart.put("inlineData", inlineData);
                parts.add(mediaPart);
            }

            Map<String, Object> textPart = new HashMap<>();
            textPart.put("text", prompt);
            parts.add(textPart);

            Map<String, Object> content = new HashMap<>();
            content.put("parts", parts);

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("contents", List.of(content));

            Map<String, Object> generationConfig = new HashMap<>();
            generationConfig.put("responseMimeType", "application/json");
            generationConfig.put("temperature", 0.1);
            requestBody.put("generationConfig", generationConfig);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            String geminiUrl = "https://generativelanguage.googleapis.com/v1beta/models/" + geminiModel + ":generateContent?key=" + apiKey;

            // 5. Gửi request sang Gemini
            ResponseEntity<String> response = restTemplate.postForEntity(geminiUrl, entity, String.class);

            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                log.error("Gemini API call returned non-2xx status: {}", response.getStatusCode());
                return AiAnalyzeResponse.builder()
                        .isValidIssue(false)
                        .description("Không thể kết nối tới dịch vụ AI phân tích. Vui lòng thử lại sau.")
                        .build();
            }

            // Kiểm tra cấu trúc phản hồi an toàn, tránh NullPointerException
            JsonNode rootNode = objectMapper.readTree(response.getBody());
            JsonNode candidates = rootNode.path("candidates");
            if (!candidates.isArray() || candidates.isEmpty()) {
                log.warn("Gemini API returned no candidates. Possible block reason: {}", rootNode.path("promptFeedback"));
                return AiAnalyzeResponse.builder()
                        .isValidIssue(false)
                        .description("AI không thể phân tích hình ảnh này do chính sách nội dung hoặc hình ảnh không rõ ràng. Vui lòng thử lại với hình ảnh khác.")
                        .build();
            }

            JsonNode partsNode = candidates.get(0).path("content").path("parts");
            if (!partsNode.isArray() || partsNode.isEmpty() || !partsNode.get(0).hasNonNull("text")) {
                log.warn("Gemini response candidate does not contain text parts: {}", candidates.get(0));
                return AiAnalyzeResponse.builder()
                        .isValidIssue(false)
                        .description("Hệ thống AI không thể đọc được nội dung từ hình ảnh. Vui lòng thử lại.")
                        .build();
            }

            String textResponse = partsNode.get(0).path("text").asText().trim();
            // Dọn dẹp markdown code blocks nếu có
            textResponse = textResponse.replace("```json", "").replace("```", "").trim();

            AiAnalyzeResponse aiResponse;
            try {
                aiResponse = objectMapper.readValue(textResponse, AiAnalyzeResponse.class);
            } catch (Exception parseEx) {
                log.error("Failed to parse Gemini JSON response: {}", textResponse, parseEx);
                return AiAnalyzeResponse.builder()
                        .isValidIssue(false)
                        .description("Phản hồi từ AI không đúng định dạng chuẩn. Vui lòng thử lại với hình ảnh khác.")
                        .build();
            }

            if (Boolean.FALSE.equals(aiResponse.getIsValidIssue())) {
                aiResponse.setSubCategoryIds(Collections.emptyList());
                aiResponse.setSubCategoryNames(Collections.emptyList());
                attachLocationMetadata(aiResponse, hasCoordinates, locationBoundary, matchedJurisdictions);
                return aiResponse;
            }

            // 6. Xác thực danh sách SubCategories từ Database & áp dụng ngưỡng độ tương đồng 70%
            List<UUID> rawSubCatIds = aiResponse.getSubCategoryIds();
            List<SubCategory> matchedSubCats = new ArrayList<>();
            Set<UUID> seenSubCatIds = new LinkedHashSet<>();

            if (rawSubCatIds != null && !rawSubCatIds.isEmpty()) {
                for (UUID subCatId : rawSubCatIds) {
                    if (subCatId != null && seenSubCatIds.add(subCatId)) {
                        Optional<SubCategory> subCatOpt = subCategoryRepository.findById(subCatId);
                        if (subCatOpt.isPresent() && subCatOpt.get().isActive() && !subCatOpt.get().isDeleted()) {
                            matchedSubCats.add(subCatOpt.get());
                        }
                    }
                }
            }

            BigDecimal confidence = aiResponse.getConfidenceScore();
            boolean isBelowThreshold = (confidence == null || confidence.doubleValue() < SUBCATEGORY_MATCH_THRESHOLD);

            List<SubCategory> specificSubCats = matchedSubCats.stream()
                    .filter(sc -> !isOtherSubCategory(sc, otherSubCategory))
                    .toList();

            List<UUID> validSubCatIds = new ArrayList<>();
            List<String> validSubCatNames = new ArrayList<>();
            List<Priority> subCatPriorities = new ArrayList<>();

            if (isBelowThreshold || specificSubCats.isEmpty()) {
                // Nếu độ tương đồng đặc điểm dưới 70%, hoặc AI đã chọn 'Khác', hoặc không khớp SubCategory cụ thể nào -> chuyển về SubCategory 'Khác'
                if (otherSubCategory != null && otherSubCategory.getSubCategoryId() != null) {
                    log.info("AI SubCategory fallback to '{}': confidenceScore={}, rawSubCatIds={}",
                            otherSubCategory.getName(), confidence, rawSubCatIds);
                    validSubCatIds.add(otherSubCategory.getSubCategoryId());
                    validSubCatNames.add(otherSubCategory.getName());
                    subCatPriorities.add(otherSubCategory.getPriority() != null ? otherSubCategory.getPriority() : Priority.LOW);

                    // Đảm bảo confidenceScore < 70.0 khi rơi vào danh mục 'Khác' để đồng bộ với cờ isAiUncertain trong TicketServiceImpl
                    if (confidence == null || confidence.doubleValue() >= SUBCATEGORY_MATCH_THRESHOLD) {
                        aiResponse.setConfidenceScore(DEFAULT_LOW_CONFIDENCE_SCORE);
                    }
                }
            } else {
                for (SubCategory sc : specificSubCats) {
                    validSubCatIds.add(sc.getSubCategoryId());
                    validSubCatNames.add(sc.getName());
                    subCatPriorities.add(sc.getPriority());
                }
            }

            // Phòng ngừa silent failure: Nếu AI nhận định là sự cố (isValidIssue = true)
            // nhưng không tìm thấy SubCategory hợp lệ nào trong Database (kể cả fallback)
            if (validSubCatIds.isEmpty()) {
                log.warn("AI identified valid issue but no matching SubCategory was found in Database. Raw IDs: {}", rawSubCatIds);
                String originalDesc = aiResponse.getDescription() != null ? aiResponse.getDescription() : "Sự cố cơ sở hạ tầng đô thị.";
                return AiAnalyzeResponse.builder()
                        .isValidIssue(false)
                        .subCategoryIds(Collections.emptyList())
                        .subCategoryNames(Collections.emptyList())
                        .description(originalDesc + " (Hệ thống chưa tìm thấy danh mục sự cố phù hợp. Vui lòng chọn hoặc chụp lại ảnh khác rõ ràng và phù hợp với phạm vi hệ thống.)")
                        .priorityReasoning(aiResponse.getPriorityReasoning())
                        .confidenceScore(aiResponse.getConfidenceScore())
                        .severityScore(aiResponse.getSeverityScore())
                        .impact(aiResponse.getImpact())
                        .urgency(aiResponse.getUrgency())
                        .context(aiResponse.getContext())
                        .build();
            }

            aiResponse.setSubCategoryIds(validSubCatIds);
            aiResponse.setSubCategoryNames(validSubCatNames);

            // 7. Thực hiện thuật toán Priority Engine
            // Bước 1: Base Score từ DB (Lấy Base Score cao nhất trong các sự cố để đảm bảo an toàn kỹ thuật)
            double baseScore = AiPriorityCalculator.convertMaxBaseScore(subCatPriorities);

            // Bước 2: Chuẩn hóa 4 điểm số AI (U, I, S, C)
            double S = AiPriorityCalculator.clampScore(aiResponse.getSeverityScore(), 5.0);
            double I = AiPriorityCalculator.clampScore(aiResponse.getImpact(), 5.0);
            double U = AiPriorityCalculator.clampScore(aiResponse.getUrgency(), 5.0);
            double C = AiPriorityCalculator.clampScore(aiResponse.getContext(), 5.0);

            // Bước 3: Tính P = wb*B + ws*S + wi*I + wu*U + wc*C
            double finalScore = AiPriorityCalculator.calculatePriorityScore(baseScore, S, I, U, C);

            // Bước 4: Ánh xạ kết quả (Fuzzy Mapping)
            Priority finalPriority = AiPriorityCalculator.mapScoreToPriority(finalScore);

            // Cập nhật kết quả tính toán vào response
            aiResponse.setBaseScore(baseScore);
            aiResponse.setFinalPriorityScore(finalScore);
            aiResponse.setPriority(finalPriority);
            aiResponse.setSeverityScore(S);
            aiResponse.setImpact(I);
            aiResponse.setUrgency(U);
            aiResponse.setContext(C);
            attachLocationMetadata(aiResponse, hasCoordinates, locationBoundary, matchedJurisdictions);

            log.info("AI Analysis completed: SubCategories={}, BaseScore={}, S={}, I={}, U={}, C={} -> FinalScore={} ({})",
                    validSubCatNames, baseScore, S, I, U, C, finalScore, finalPriority);

            return aiResponse;

        } catch (org.springframework.web.client.HttpStatusCodeException e) {
            log.error("Gemini API Error: {} - {}", e.getStatusCode(), e.getResponseBodyAsString());
            return AiAnalyzeResponse.builder()
                    .description("Hệ thống AI hiện đang quá tải hoặc gặp sự cố kết nối, vui lòng thử lại sau.")
                    .isValidIssue(false)
                    .build();
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to analyze media with AI: {}", e.getMessage(), e);
            return AiAnalyzeResponse.builder()
                    .description("Không thể phân tích hình ảnh vào lúc này. Vui lòng thử lại sau hoặc nhập thông tin thủ công.")
                    .isValidIssue(false)
                    .build();
        }
    }

    SubCategory resolveOrCreateOtherSubCategory(List<Category> categories, List<SubCategory> subCategories) {
        for (SubCategory sc : subCategories) {
            if (sc != null && isOtherSubCategoryName(sc.getName())) {
                ensureCategoryInList(categories, sc.getCategory());
                return sc;
            }
        }

        Optional<SubCategory> existingOtherOpt = subCategoryRepository.findByNameAndIsDeletedFalse(OTHER_SUBCATEGORY_NAME);
        if (existingOtherOpt.isPresent()) {
            SubCategory existingOther = existingOtherOpt.get();
            if (!existingOther.isActive()) {
                existingOther.setActive(true);
                SubCategory savedOther = subCategoryRepository.save(existingOther);
                if (savedOther != null) {
                    existingOther = savedOther;
                }
            }
            subCategories.add(existingOther);
            ensureCategoryInList(categories, existingOther.getCategory());
            return existingOther;
        }

        Category otherCategory = categories.stream()
                .filter(c -> c != null && isOtherCategoryName(c.getName()))
                .findFirst()
                .orElseGet(() -> categoryRepository.findByNameAndIsDeletedFalse(OTHER_CATEGORY_NAME)
                        .orElseGet(() -> {
                            Category newCat = Category.builder()
                                    .name(OTHER_CATEGORY_NAME)
                                    .description("Các nhóm sự cố hạ tầng, môi trường đô thị khác chưa nằm trong danh mục phân loại chuẩn")
                                    .isActive(true)
                                    .build();
                            Category savedCat = categoryRepository.save(newCat);
                            return savedCat != null ? savedCat : newCat;
                        }));
        ensureCategoryInList(categories, otherCategory);

        SubCategory newOtherSub = SubCategory.builder()
                .category(otherCategory)
                .name(OTHER_SUBCATEGORY_NAME)
                .description("Sự cố cơ sở hạ tầng hoặc môi trường đô thị hợp lệ nhưng có đặc điểm tương đồng dưới 70% so với các danh mục sự cố chi tiết hiện có")
                .sla(48)
                .priority(Priority.LOW)
                .isActive(true)
                .build();
        SubCategory savedSub = subCategoryRepository.save(newOtherSub);
        SubCategory resolvedSub = savedSub != null ? savedSub : newOtherSub;
        subCategories.add(resolvedSub);
        return resolvedSub;
    }

    String buildCategoriesReferenceString(List<Category> categories, List<SubCategory> subCategories) {
        return buildCategoriesReferenceString(categories, subCategories, false, Collections.emptyMap());
    }

    String buildCategoriesReferenceString(
            List<Category> categories,
            List<SubCategory> subCategories,
            boolean hasCoordinates,
            Map<UUID, JurisdictionResolutionResponse> jurisdictionByCategoryId
    ) {
        Map<UUID, JurisdictionResolutionResponse> safeJurisdictionMap =
                jurisdictionByCategoryId != null ? jurisdictionByCategoryId : Collections.emptyMap();
        StringBuilder categoriesStr = new StringBuilder();
        for (Category c : categories) {
            if (c == null) continue;
            List<SubCategory> childSubs = subCategories.stream()
                    .filter(sc -> sc != null && sc.getCategory() != null
                            && Objects.equals(sc.getCategory().getCategoryId(), c.getCategoryId()))
                    .toList();
            if (childSubs.isEmpty()) {
                continue;
            }
            categoriesStr.append("Nhóm sự cố: ").append(c.getName());
            if (c.getDescription() != null && !c.getDescription().isBlank()) {
                categoriesStr.append(" (Mô tả nhóm: ").append(c.getDescription().trim()).append(")");
            }
            if (hasCoordinates) {
                JurisdictionResolutionResponse jMatch = c.getCategoryId() != null
                        ? safeJurisdictionMap.get(c.getCategoryId())
                        : null;
                if (jMatch != null && jMatch.isMatched()) {
                    ManagementLevel level = jMatch.getResolvedManagementLevel() != null
                            ? jMatch.getResolvedManagementLevel()
                            : ManagementLevel.WARD;
                    categoriesStr.append(" [Phân cấp tại tọa độ hiện trường từ DB: ")
                            .append(level.name())
                            .append(" (").append(describeManagementLevel(level)).append(")")
                            .append(" — khớp vùng/tuyến '").append(jMatch.getZoneName()).append("'");
                    if (jMatch.getZoneType() != null) {
                        categoriesStr.append(" (").append(jMatch.getZoneType().name()).append(")");
                    }
                    categoriesStr.append("]");
                } else {
                    boolean allThirdParty = childSubs.stream()
                            .allMatch(sc -> sc.getDefaultLevel() == ManagementLevel.THIRD_PARTY);
                    if (allThirdParty) {
                        categoriesStr.append(" [Phân cấp tại tọa độ hiện trường từ DB: THIRD_PARTY (Đơn vị bên thứ ba mặc định)]");
                    } else {
                        categoriesStr.append(" [Phân cấp tại tọa độ hiện trường từ DB: WARD (Cấp Phường mặc định — không nằm trong vùng/tuyến phân cấp đặc thù)]");
                    }
                }
            }
            categoriesStr.append("\nDanh mục sự cố chi tiết (SubCategories):\n");
            for (SubCategory sc : childSubs) {
                Priority scPriority = sc.getPriority() != null ? sc.getPriority() : Priority.LOW;
                ManagementLevel scLevel = sc.getDefaultLevel() != null ? sc.getDefaultLevel() : ManagementLevel.WARD;
                categoriesStr.append(" - Tên: ").append(sc.getName())
                        .append(" (ID: ").append(sc.getSubCategoryId())
                        .append(", Cấp quản lý mặc định: ").append(scLevel.name())
                        .append(" - ").append(describeManagementLevel(scLevel))
                        .append(", Priority mặc định: ").append(scPriority.name());
                if (sc.getDescription() != null && !sc.getDescription().isBlank()) {
                    categoriesStr.append(", Đặc điểm nhận diện: ").append(sc.getDescription().trim());
                }
                categoriesStr.append(")\n");
            }
        }
        return categoriesStr.toString();
    }

    private String buildLocationContextSection(
            double latitude,
            double longitude,
            LocationBoundary boundary,
            List<JurisdictionResolutionResponse> matchedJurisdictions
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("THÔNG TIN KHU VỰC & PHÂN CẤP QUẢN LÝ TỪ DATABASE TẠI TỌA ĐỘ HIỆN TRƯỜNG:\n");
        sb.append("- Tọa độ GPS: latitude=").append(latitude).append(", longitude=").append(longitude).append("\n");
        if (boundary != null && ((boundary.getWard() != null && !boundary.getWard().isBlank())
                || (boundary.getProvince() != null && !boundary.getProvince().isBlank()))) {
            sb.append("- Khu vực hành chính (bảng administrative_boundary): ");
            if (boundary.getWard() != null && !boundary.getWard().isBlank()) {
                sb.append("Phường/Xã = ").append(boundary.getWard().trim());
            }
            if (boundary.getProvince() != null && !boundary.getProvince().isBlank()) {
                if (boundary.getWard() != null && !boundary.getWard().isBlank()) {
                    sb.append(", ");
                }
                sb.append("Tỉnh/Thành phố = ").append(boundary.getProvince().trim());
            }
            sb.append("\n");
        } else {
            sb.append("- Khu vực hành chính (bảng administrative_boundary): Không xác định được ranh giới phường/tỉnh\n");
        }

        if (matchedJurisdictions != null && !matchedJurisdictions.isEmpty()) {
            sb.append("- Các vùng/tuyến phân cấp quản lý KHỚP tại tọa độ này (bảng jurisdiction_zone & zone_category_jurisdiction):\n");
            for (JurisdictionResolutionResponse j : matchedJurisdictions) {
                if (j == null) continue;
                ManagementLevel level = j.getResolvedManagementLevel() != null
                        ? j.getResolvedManagementLevel()
                        : ManagementLevel.WARD;
                sb.append("  * Nhóm sự cố '").append(j.getCategoryName())
                        .append("' (Category ID: ").append(j.getCategoryId())
                        .append(") -> Cấp quản lý: ").append(level.name())
                        .append(" (").append(describeManagementLevel(level)).append(")")
                        .append(" | Vùng/tuyến: '").append(j.getZoneName()).append("'");
                if (j.getZoneCode() != null && !j.getZoneCode().isBlank()) {
                    sb.append(" [Mã: ").append(j.getZoneCode());
                    if (j.getZoneType() != null) {
                        sb.append(", Loại: ").append(j.getZoneType().name());
                    }
                    sb.append("]");
                }
                sb.append("\n");
            }
            sb.append("- Với các nhóm sự cố KHÔNG có trong danh sách khớp ở trên: mặc định tại tọa độ này thuộc cấp quản lý WARD (Cấp Phường), trừ nhóm vốn thuộc THIRD_PARTY.\n");
        } else {
            sb.append("- Các vùng/tuyến phân cấp quản lý (bảng jurisdiction_zone & zone_category_jurisdiction): KHÔNG nằm trong vùng/tuyến đặc thù cấp Thành phố nào -> Mặc định tại tọa độ này thuộc cấp quản lý WARD (Cấp Phường), trừ sự cố vốn thuộc THIRD_PARTY.\n");
        }
        return sb.toString();
    }

    private void attachLocationMetadata(
            AiAnalyzeResponse response,
            boolean hasCoordinates,
            LocationBoundary boundary,
            List<JurisdictionResolutionResponse> matchedJurisdictions
    ) {
        if (response == null || !hasCoordinates) {
            return;
        }
        if (boundary != null) {
            response.setResolvedProvince(boundary.getProvince());
            response.setResolvedWard(boundary.getWard());
        }
        response.setMatchedJurisdictions(matchedJurisdictions != null ? matchedJurisdictions : Collections.emptyList());
    }

    private boolean validateAndCheckCoordinates(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) {
            return false;
        }
        if (latitude == null || longitude == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Phải truyền đồng thời cả latitude và longitude");
        }
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || latitude < -90.0 || latitude > 90.0
                || longitude < -180.0 || longitude > 180.0) {
            throw new AppException(ErrorCode.INVALID_REQUEST, "Tọa độ không hợp lệ (latitude trong [-90, 90], longitude trong [-180, 180])");
        }
        return true;
    }

    private String describeManagementLevel(ManagementLevel level) {
        if (level == null) {
            return "Cấp Phường";
        }
        return switch (level) {
            case WARD -> "Cấp Phường";
            case CITY -> "Cấp Thành phố";
            case THIRD_PARTY -> "Đơn vị bên thứ ba";
        };
    }

    private void ensureCategoryInList(List<Category> categories, Category category) {
        if (category == null) {
            return;
        }
        boolean exists = categories.stream()
                .anyMatch(c -> c != null && (Objects.equals(c.getCategoryId(), category.getCategoryId())
                        || (c.getName() != null && c.getName().equalsIgnoreCase(category.getName()))));
        if (!exists) {
            categories.add(category);
        }
    }

    private boolean isOtherSubCategory(SubCategory candidate, SubCategory otherSubCategory) {
        if (candidate == null) {
            return false;
        }
        if (otherSubCategory != null && otherSubCategory.getSubCategoryId() != null
                && otherSubCategory.getSubCategoryId().equals(candidate.getSubCategoryId())) {
            return true;
        }
        return isOtherSubCategoryName(candidate.getName());
    }

    private boolean isOtherSubCategoryName(String name) {
        if (name == null) {
            return false;
        }
        String trimmed = name.trim();
        return OTHER_SUBCATEGORY_NAME.equalsIgnoreCase(trimmed)
                || "Sự cố khác".equalsIgnoreCase(trimmed)
                || "Khac".equalsIgnoreCase(trimmed)
                || "Other".equalsIgnoreCase(trimmed);
    }

    private boolean isOtherCategoryName(String name) {
        if (name == null) {
            return false;
        }
        String trimmed = name.trim();
        return OTHER_CATEGORY_NAME.equalsIgnoreCase(trimmed)
                || "Sự cố khác".equalsIgnoreCase(trimmed)
                || "Khac".equalsIgnoreCase(trimmed)
                || "Other".equalsIgnoreCase(trimmed);
    }

    MediaData downloadSingleMedia(String mediaUrl) {
        try {
            URL url = new URL(mediaUrl);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);

            try (InputStream is = connection.getInputStream()) {
                byte[] mediaBytes = is.readAllBytes();
                String base64Media = Base64.getEncoder().encodeToString(mediaBytes).replaceAll("\\s+", "");

                String mimeType = connection.getContentType();
                if (mimeType == null || !mimeType.contains("/")) {
                    String pathOnly = mediaUrl.split("[?#]", 2)[0].toLowerCase(Locale.ROOT);
                    if (pathOnly.endsWith(".png")) mimeType = "image/png";
                    else if (pathOnly.endsWith(".webp")) mimeType = "image/webp";
                    else if (pathOnly.endsWith(".mp4")) mimeType = "video/mp4";
                    else if (pathOnly.endsWith(".mov")) mimeType = "video/quicktime";
                    else if (pathOnly.endsWith(".webm")) mimeType = "video/webm";
                    else if (pathOnly.endsWith(".3gp")) mimeType = "video/3gpp";
                    else if (pathOnly.endsWith(".avi")) mimeType = "video/x-msvideo";
                    else mimeType = "image/jpeg";
                } else if (mimeType.contains(";")) {
                    mimeType = mimeType.split(";")[0].trim();
                }

                log.debug("Downloaded media: {} bytes, mimeType: {} from {}", mediaBytes.length, mimeType, mediaUrl);
                return new MediaData(mimeType, base64Media);
            }
        } catch (Exception e) {
            log.warn("Failed to download media from URL '{}': {}", mediaUrl, e.getMessage());
            return null;
        }
    }
}
