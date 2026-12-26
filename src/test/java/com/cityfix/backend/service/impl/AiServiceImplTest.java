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
import com.cityfix.backend.model.enums.ZoneType;
import com.cityfix.backend.repository.CategoryRepository;
import com.cityfix.backend.repository.SubCategoryRepository;
import com.cityfix.backend.service.JurisdictionResolutionService;
import com.cityfix.backend.service.LocationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiServiceImplTest {

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private SubCategoryRepository subCategoryRepository;

    @Mock
    private LocationService locationService;

    @Mock
    private JurisdictionResolutionService jurisdictionResolutionService;

    @Mock
    private RestTemplate restTemplate;

    private AiServiceImpl aiService;

    private Category catGiaoThong;
    private Category catMoiTruong;
    private Category catKhac;
    private SubCategory subSutLun;
    private SubCategory subRacThai;
    private SubCategory subKhac;

    @BeforeEach
    void setUp() {
        aiService = new AiServiceImpl(
                categoryRepository, subCategoryRepository, locationService, jurisdictionResolutionService
        ) {
            @Override
            MediaData downloadSingleMedia(String mediaUrl) {
                return new MediaData("image/jpeg", "dGVzdA==");
            }
        };
        ReflectionTestUtils.setField(aiService, "restTemplate", restTemplate);
        ReflectionTestUtils.setField(aiService, "apiKey", "test-api-key");
        ReflectionTestUtils.setField(aiService, "geminiModel", "gemini-3.5-flash");

        catGiaoThong = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Hạ tầng giao thông")
                .description("Sự cố đường bộ, vỉa hè, cầu cống")
                .isActive(true)
                .build();

        catMoiTruong = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Vệ sinh môi trường")
                .description("Sự cố rác thải, ô nhiễm đô thị")
                .isActive(true)
                .build();

        catKhac = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Khác")
                .description("Các nhóm sự cố hạ tầng, môi trường đô thị khác")
                .isActive(true)
                .build();

        subSutLun = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .category(catGiaoThong)
                .name("Sụt lún mặt đường / Ổ gà")
                .description("Mặt đường nhựa bị bong tróc, sụt lún, xuất hiện hố ổ gà gây nguy hiểm")
                .priority(Priority.HIGH)
                .sla(24)
                .isActive(true)
                .build();

        subRacThai = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .category(catMoiTruong)
                .name("Điểm tập kết rác tự phát")
                .description("Rác thải sinh hoạt hoặc phế thải ứ đọng thành đống lớn trên vỉa hè, lòng đường")
                .priority(Priority.LOW)
                .sla(48)
                .isActive(true)
                .build();

        subKhac = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .category(catKhac)
                .name("Khác")
                .description("Sự cố đô thị hợp lệ nhưng có đặc điểm tương đồng dưới 70% so với các danh mục hiện có")
                .priority(Priority.LOW)
                .sla(48)
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("Khi độ tương đồng >= 70% (85%), hệ thống giữ nguyên SubCategory cụ thể phù hợp và đưa mô tả đặc điểm vào Prompt")
    void analyze_whenSimilarityAbove70Percent_returnsMatchedSpecificSubCategory() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 6.5, \\"impact\\": 6.0, \\"urgency\\": 6.5, \\"context\\": 5.0, \\"confidenceScore\\": 85.0, \\"description\\": \\"Ổ gà sâu trên mặt đường nhựa\\", \\"priorityReasoning\\": \\"Khớp rõ đặc điểm ổ gà mặt đường\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/pothole.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subSutLun.getSubCategoryId());
        assertThat(response.getSubCategoryNames()).containsExactly("Sụt lún mặt đường / Ổ gà");
        assertThat(response.getConfidenceScore()).isEqualByComparingTo(BigDecimal.valueOf(85.0));

        // Kiểm tra Prompt gửi sang Gemini có chứa Đặc điểm nhận diện và quy tắc 70%
        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), entityCaptor.capture(), eq(String.class));
        String requestPayloadStr = entityCaptor.getValue().getBody().toString();
        assertThat(requestPayloadStr).contains("Đặc điểm nhận diện: Mặt đường nhựa bị bong tróc, sụt lún");
        assertThat(requestPayloadStr).contains("70%");
        assertThat(requestPayloadStr).contains(subKhac.getSubCategoryId().toString());
    }

    @Test
    @DisplayName("Khi độ tương đồng < 70% (55%) dù AI vẫn trả về UUID cụ thể, Backend tự động chuyển sang SubCategory 'Khác'")
    void analyze_whenSimilarityBelow70PercentEvenWithSpecificSubCategory_switchesToOtherSubCategory() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 5.0, \\"impact\\": 4.5, \\"urgency\\": 4.5, \\"context\\": 4.5, \\"confidenceScore\\": 55.0, \\"description\\": \\"Biển báo công cộng bị rỉ sét nhẹ\\", \\"priorityReasoning\\": \\"Đặc điểm chỉ giống một phần nhỏ với hạ tầng giao thông\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/rusty-sign.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subKhac.getSubCategoryId());
        assertThat(response.getSubCategoryNames()).containsExactly("Khác");
        assertThat(response.getConfidenceScore()).isEqualByComparingTo(BigDecimal.valueOf(55.0));
    }

    @Test
    @DisplayName("Khi AI chọn trực tiếp SubCategory 'Khác' nhưng trả về confidenceScore >= 70, hệ thống chuẩn hóa confidenceScore < 70")
    void analyze_whenAiDirectlySelectsOtherSubCategory_normalizesConfidenceBelow70() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subKhac.getSubCategoryId())).thenReturn(Optional.of(subKhac));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 5.5, \\"impact\\": 5.0, \\"urgency\\": 5.0, \\"context\\": 4.5, \\"confidenceScore\\": 80.0, \\"description\\": \\"Ghế đá công viên bị gãy\\", \\"priorityReasoning\\": \\"Sự cố công cộng chưa có trong danh mục cụ thể\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subKhac.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/broken-bench.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subKhac.getSubCategoryId());
        assertThat(response.getSubCategoryNames()).containsExactly("Khác");
        assertThat(response.getConfidenceScore().doubleValue()).isLessThan(70.0);
    }

    @Test
    @DisplayName("Khi DB chưa có SubCategory 'Khác' và độ tương đồng < 70%, hệ thống tự động khởi tạo Category/SubCategory 'Khác' và gán về 'Khác'")
    void analyze_whenOtherSubCategoryMissingInDbAndBelow70_autoCreatesAndAssignsOther() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun));
        when(subCategoryRepository.findByNameAndIsDeletedFalse("Khác")).thenReturn(Optional.empty());
        when(categoryRepository.findByNameAndIsDeletedFalse("Khác")).thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class))).thenReturn(catKhac);
        when(subCategoryRepository.save(any(SubCategory.class))).thenReturn(subKhac);
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 4.5, \\"impact\\": 4.0, \\"urgency\\": 4.0, \\"context\\": 4.0, \\"confidenceScore\\": 40.0, \\"description\\": \\"Hàng rào lan can cầu bị tróc sơn\\", \\"priorityReasoning\\": \\"Độ tương đồng thấp với danh mục ổ gà\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/railing.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        verify(categoryRepository).save(any(Category.class));
        verify(subCategoryRepository).save(any(SubCategory.class));
        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subKhac.getSubCategoryId());
        assertThat(response.getSubCategoryNames()).containsExactly("Khác");
        assertThat(response.getConfidenceScore()).isEqualByComparingTo(BigDecimal.valueOf(40.0));
    }

    @Test
    @DisplayName("Khi ảnh không phải sự cố (isValidIssue = false), trả về danh sách SubCategory rỗng")
    void analyze_whenInvalidIssue_returnsEmptySubCategories() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));

        String geminiJson = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": false, \\"description\\": \\"Ảnh chụp chân dung cá nhân, không phải sự cố cơ sở hạ tầng đô thị.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """;

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/selfie.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isFalse();
        assertThat(response.getSubCategoryIds()).isEmpty();
        assertThat(response.getSubCategoryNames()).isEmpty();
    }

    @Test
    @DisplayName("analyzeMedia_singleValidUrlString_delegatesToAnalyzeAndReturnsResponse")
    void analyzeMedia_singleValidUrlString_delegatesToAnalyzeAndReturnsResponse() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 7.0, \\"impact\\": 6.0, \\"urgency\\": 7.0, \\"context\\": 5.0, \\"confidenceScore\\": 92.0, \\"description\\": \\"Ổ gà lớn\\", \\"priorityReasoning\\": \\"Khớp ổ gà\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeResponse response = aiService.analyzeMedia("https://example.com/single-pothole.jpg");

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subSutLun.getSubCategoryId());
    }

    @Test
    @DisplayName("analyze_whenEmptyOrNullMediaUrls_throwsInvalidRequest")
    void analyze_whenEmptyOrNullMediaUrls_throwsInvalidRequest() {
        AiAnalyzeRequest emptyRequest = new AiAnalyzeRequest();
        emptyRequest.setMediaUrls(List.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiService.analyze(emptyRequest))
                .isInstanceOf(com.cityfix.backend.exception.AppException.class)
                .extracting("errorCode")
                .isEqualTo(com.cityfix.backend.exception.ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("Khi ảnh có nhiều sự cố cụ thể đều >= 70%, trả về đầy đủ tất cả SubCategory, tính BaseScore cao nhất và prompt cấm ghi S/I/U/C trong priorityReasoning")
    void analyze_whenMultipleSpecificSubCategoriesAbove70Percent_returnsAllMatchedSubCategoriesAndMaxBaseScore() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catMoiTruong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subRacThai, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));
        when(subCategoryRepository.findById(subRacThai.getSubCategoryId())).thenReturn(Optional.of(subRacThai));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\", \\"%s\\"], \\"severityScore\\": 7.0, \\"impact\\": 6.5, \\"urgency\\": 6.5, \\"context\\": 5.5, \\"confidenceScore\\": 88.0, \\"description\\": \\"Mặt đường bị sụt lún tạo ổ gà rộng và có đống rác thải lớn ứ đọng sát lề đường\\", \\"priorityReasoning\\": \\"Ổ gà sâu chiếm phần làn xe chạy kèm rác thải ứ đọng cản trở lưu thông và tiềm ẩn nguy cơ trượt ngã cho xe máy.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId(), subRacThai.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/multi-1.jpg", "https://example.com/multi-2.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds())
                .containsExactly(subSutLun.getSubCategoryId(), subRacThai.getSubCategoryId());
        assertThat(response.getSubCategoryNames())
                .containsExactly("Sụt lún mặt đường / Ổ gà", "Điểm tập kết rác tự phát");
        assertThat(response.getBaseScore()).isEqualTo(
                com.cityfix.backend.util.AiPriorityCalculator.convertMaxBaseScore(List.of(Priority.HIGH, Priority.LOW)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), entityCaptor.capture(), eq(String.class));
        String requestPayloadStr = entityCaptor.getValue().getBody().toString();
        assertThat(requestPayloadStr).contains("Chọn TẤT CẢ các mã UUID");
        assertThat(requestPayloadStr).contains("trả về NHIỀU mã UUID");
        assertThat(requestPayloadStr).contains("TUYỆT ĐỐI KHÔNG ghi ký hiệu hay tên biến điểm số");
        assertThat(requestPayloadStr).contains("tối đa 7 tệp");
    }

    @Test
    @DisplayName("Khi Gemini trả về nhiều SubCategory cụ thể lẫn 'Khác' với confidence >= 70%, chỉ giữ lại các SubCategory cụ thể")
    void analyze_whenSpecificSubCategoriesMixedWithOtherAbove70Percent_keepsOnlySpecificSubCategories() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catMoiTruong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subRacThai, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));
        when(subCategoryRepository.findById(subRacThai.getSubCategoryId())).thenReturn(Optional.of(subRacThai));
        when(subCategoryRepository.findById(subKhac.getSubCategoryId())).thenReturn(Optional.of(subKhac));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\", \\"%s\\", \\"%s\\"], \\"severityScore\\": 6.5, \\"impact\\": 6.0, \\"urgency\\": 6.0, \\"context\\": 5.0, \\"confidenceScore\\": 85.0, \\"description\\": \\"Mặt đường sụt lún kèm rác thải tự phát\\", \\"priorityReasoning\\": \\"Mặt đường hư hại ảnh hưởng giao thông kèm rác tồn đọng gây mất vệ sinh.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId(), subRacThai.getSubCategoryId(), subKhac.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of("https://example.com/mixed.jpg"));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds())
                .containsExactly(subSutLun.getSubCategoryId(), subRacThai.getSubCategoryId());
        assertThat(response.getSubCategoryNames())
                .containsExactly("Sụt lún mặt đường / Ổ gà", "Điểm tập kết rác tự phát");
    }

    @Test
    @DisplayName("Khi gửi đúng 7 URL ảnh/video, gửi đủ cả 7 inlineData parts cùng 1 text part sang Gemini")
    void analyze_whenSevenMediaUrlsProvided_sendsAllSevenMediaPartsToGemini() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 6.0, \\"impact\\": 5.5, \\"urgency\\": 6.0, \\"context\\": 5.0, \\"confidenceScore\\": 90.0, \\"description\\": \\"Ổ gà trên đường\\", \\"priorityReasoning\\": \\"Mặt đường bong tróc tạo hố sâu gây cản trở xe lưu thông.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of(
                "https://example.com/1.jpg",
                "https://example.com/2.jpg",
                "https://example.com/3.jpg",
                "https://example.com/4.jpg",
                "https://example.com/5.jpg",
                "https://example.com/6.jpg",
                "https://example.com/7.mp4"
        ));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), entityCaptor.capture(), eq(String.class));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> contents = (List<Map<String, Object>>) entityCaptor.getValue().getBody().get("contents");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> parts = (List<Map<String, Object>>) contents.get(0).get("parts");

        assertThat(parts).hasSize(8); // 7 inlineData parts + 1 text prompt part
        long mediaPartsCount = parts.stream().filter(p -> p.containsKey("inlineData")).count();
        assertThat(mediaPartsCount).isEqualTo(7);
    }

    @Test
    @DisplayName("Khi gửi nhiều hơn 7 URL (9 URL), tự động giới hạn gửi tối đa 7 inlineData parts sang Gemini")
    void analyze_whenMoreThanSevenMediaUrlsProvided_capsAtSevenMediaParts() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catGiaoThong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subSutLun, subKhac));
        when(subCategoryRepository.findById(subSutLun.getSubCategoryId())).thenReturn(Optional.of(subSutLun));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 6.0, \\"impact\\": 5.5, \\"urgency\\": 6.0, \\"context\\": 5.0, \\"confidenceScore\\": 90.0, \\"description\\": \\"Ổ gà trên đường\\", \\"priorityReasoning\\": \\"Mặt đường hư hại ảnh hưởng đến phương tiện qua lại.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subSutLun.getSubCategoryId());

        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = new AiAnalyzeRequest();
        request.setMediaUrls(List.of(
                "https://example.com/1.jpg",
                "https://example.com/2.jpg",
                "https://example.com/3.jpg",
                "https://example.com/4.jpg",
                "https://example.com/5.jpg",
                "https://example.com/6.jpg",
                "https://example.com/7.jpg",
                "https://example.com/8.jpg",
                "https://example.com/9.jpg"
        ));

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), entityCaptor.capture(), eq(String.class));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> contents = (List<Map<String, Object>>) entityCaptor.getValue().getBody().get("contents");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> parts = (List<Map<String, Object>>) contents.get(0).get("parts");

        assertThat(parts).hasSize(8); // capped at 7 inlineData parts + 1 text prompt part
        long mediaPartsCount = parts.stream().filter(p -> p.containsKey("inlineData")).count();
        assertThat(mediaPartsCount).isEqualTo(7);
    }

    @Test
    @DisplayName("Khi request có latitude và longitude thuộc vùng CITY (ví dụ Cây xanh cấp Thành phố), Prompt nạp ngữ cảnh khu vực + phân cấp DB và Response trả kèm thông tin khu vực")
    void analyze_withCoordinatesMatchingCityZone_injectsLocationAndJurisdictionIntoPromptAndResponse() {
        Category catCayXanhTp = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Cây xanh cấp Thành phố")
                .description("Sự cố cây xanh trên các tuyến đường trục chính, công viên do Thành phố quản lý")
                .isActive(true)
                .build();
        Category catCayXanhPhuong = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Cây xanh cấp Phường")
                .description("Sự cố cây xanh trong đường hẻm, khu dân cư do Phường quản lý")
                .isActive(true)
                .build();
        SubCategory subCayNgaTp = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .category(catCayXanhTp)
                .name("Cây ngã đổ (Cấp Thành phố)")
                .description("Cây xanh bật gốc hoặc gãy cành lớn trên tuyến đường trục chính cấp Thành phố")
                .priority(Priority.HIGH)
                .defaultLevel(ManagementLevel.CITY)
                .sla(12)
                .isActive(true)
                .build();
        SubCategory subCayNgaPhuong = SubCategory.builder()
                .subCategoryId(UUID.randomUUID())
                .category(catCayXanhPhuong)
                .name("Cây ngã đổ (Cấp Phường)")
                .description("Cây xanh bật gốc hoặc gãy cành lớn trong khu vực Phường")
                .priority(Priority.MEDIUM)
                .defaultLevel(ManagementLevel.WARD)
                .sla(24)
                .isActive(true)
                .build();

        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catCayXanhTp, catCayXanhPhuong, catKhac));
        when(subCategoryRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(subCayNgaTp, subCayNgaPhuong, subKhac));
        when(subCategoryRepository.findById(subCayNgaTp.getSubCategoryId())).thenReturn(Optional.of(subCayNgaTp));

        when(locationService.getBoundaryFromCoordinates(10.776889, 106.700806)).thenReturn(
                LocationBoundary.builder().province("TP. Hồ Chí Minh").ward("Phường Bến Nghé").build()
        );
        JurisdictionResolutionResponse cityZoneMatch = JurisdictionResolutionResponse.builder()
                .matched(true)
                .zoneId(UUID.randomUUID())
                .zoneCode("ROAD_LE_LOI")
                .zoneName("Đường Lê Lợi (Trục chính)")
                .zoneType(ZoneType.ROAD)
                .bufferMeters(30)
                .categoryId(catCayXanhTp.getCategoryId())
                .categoryName(catCayXanhTp.getName())
                .resolvedManagementLevel(ManagementLevel.CITY)
                .priority(10)
                .distanceMeters(5.2)
                .build();
        when(jurisdictionResolutionService.resolveAllJurisdictions(10.776889, 106.700806))
                .thenReturn(List.of(cityZoneMatch));

        String geminiJson = String.format("""
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"isValidIssue\\": true, \\"subCategoryIds\\": [\\"%s\\"], \\"severityScore\\": 8.0, \\"impact\\": 8.0, \\"urgency\\": 7.5, \\"context\\": 7.0, \\"confidenceScore\\": 92.0, \\"description\\": \\"Cây xanh bật gốc chắn ngang mặt đường trục chính\\", \\"priorityReasoning\\": \\"Cây ngã chắn làn xe gây cản trở lưu thông nghiêm trọng.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """, subCayNgaTp.getSubCategoryId());
        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(geminiJson, HttpStatus.OK));

        AiAnalyzeRequest request = AiAnalyzeRequest.builder()
                .mediaUrls(List.of("https://example.com/fallen-tree.jpg"))
                .latitude(10.776889)
                .longitude(106.700806)
                .build();

        AiAnalyzeResponse response = aiService.analyze(request);

        assertThat(response.getIsValidIssue()).isTrue();
        assertThat(response.getSubCategoryIds()).containsExactly(subCayNgaTp.getSubCategoryId());
        assertThat(response.getSubCategoryNames()).containsExactly("Cây ngã đổ (Cấp Thành phố)");
        assertThat(response.getResolvedProvince()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(response.getResolvedWard()).isEqualTo("Phường Bến Nghé");
        assertThat(response.getMatchedJurisdictions()).hasSize(1);
        assertThat(response.getMatchedJurisdictions().get(0).getResolvedManagementLevel()).isEqualTo(ManagementLevel.CITY);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), entityCaptor.capture(), eq(String.class));
        String promptText = entityCaptor.getValue().getBody().toString();
        assertThat(promptText)
                .contains("THÔNG TIN KHU VỰC & PHÂN CẤP QUẢN LÝ TỪ DATABASE TẠI TỌA ĐỘ HIỆN TRƯỜNG")
                .contains("Phường Bến Nghé")
                .contains("TP. Hồ Chí Minh")
                .contains("Đường Lê Lợi (Trục chính)")
                .contains("CITY (Cấp Thành phố)")
                .contains("Cấp quản lý mặc định: CITY")
                .contains("Cấp quản lý mặc định: WARD")
                .contains("QUY TẮC PHÂN LOẠI THEO KHU VỰC & PHÂN CẤP QUẢN LÝ");
    }

    @Test
    @DisplayName("Khi chỉ truyền latitude mà thiếu longitude hoặc tọa độ ngoài biên, ném AppException INVALID_REQUEST")
    void analyze_withIncompleteOrInvalidCoordinates_throwsInvalidRequest() {
        AiAnalyzeRequest missingLng = AiAnalyzeRequest.builder()
                .mediaUrls(List.of("https://example.com/1.jpg"))
                .latitude(10.77)
                .longitude(null)
                .build();

        assertThatThrownBy(() -> aiService.analyze(missingLng))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        AiAnalyzeRequest outOfRange = AiAnalyzeRequest.builder()
                .mediaUrls(List.of("https://example.com/1.jpg"))
                .latitude(95.0)
                .longitude(106.7)
                .build();

        assertThatThrownBy(() -> aiService.analyze(outOfRange))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        verifyNoInteractions(restTemplate);
    }
}
