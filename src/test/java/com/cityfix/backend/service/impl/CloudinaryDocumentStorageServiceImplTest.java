package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.service.CloudinaryDocumentStorageService;
import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudinaryDocumentStorageServiceImplTest {

    @Mock
    private Cloudinary cloudinary;
    @Mock
    private Uploader uploader;

    private CloudinaryDocumentStorageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new CloudinaryDocumentStorageServiceImpl(cloudinary);
    }

    @Test
    @DisplayName("uploadPdf_validStepPdf_uploadsRawToStepFolder")
    @SuppressWarnings("unchecked")
    void uploadPdf_validStepPdf_uploadsRawToStepFolder() throws Exception {
        byte[] validPdf = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile file = new MockMultipartFile(
                "file", "bien-ban-buoc-1.pdf", "application/pdf", validPdf
        );

        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "secure_url", "https://res.cloudinary.com/demo/raw/upload/v1/cityfix/acceptance-steps/uuid.pdf",
                "public_id", "cityfix/acceptance-steps/uuid.pdf"
        ));

        CloudinaryDocumentStorageService.UploadedPdfDocument result =
                service.uploadPdf(file, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS);

        assertThat(result.fileUrl()).isEqualTo("https://res.cloudinary.com/demo/raw/upload/v1/cityfix/acceptance-steps/uuid.pdf");
        assertThat(result.publicId()).isEqualTo("cityfix/acceptance-steps/uuid.pdf");
        assertThat(result.fileName()).isEqualTo("bien-ban-buoc-1.pdf");
        assertThat(result.fileSize()).isEqualTo(validPdf.length);

        ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(uploader).upload(any(byte[].class), paramsCaptor.capture());
        assertThat(paramsCaptor.getValue().get("resource_type")).isEqualTo("raw");
        assertThat(paramsCaptor.getValue().get("type")).isEqualTo("authenticated");
        assertThat(paramsCaptor.getValue().get("folder")).isEqualTo("cityfix/acceptance-steps");
    }

    @Test
    @DisplayName("uploadPdf_emptyFile_throwsInvalidPdf")
    void uploadPdf_emptyFile_throwsInvalidPdf() {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

        assertThatThrownBy(() -> service.uploadPdf(emptyFile, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_REPORTS))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE);
    }

    @Test
    @DisplayName("uploadPdf_exceedsMaxSize_throwsInvalidPdf")
    void uploadPdf_exceedsMaxSize_throwsInvalidPdf() {
        MultipartFile oversized = mock(MultipartFile.class);
        when(oversized.isEmpty()).thenReturn(false);
        when(oversized.getSize()).thenReturn(CloudinaryDocumentStorageServiceImpl.MAX_PDF_SIZE_BYTES + 1);

        assertThatThrownBy(() -> service.uploadPdf(oversized, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_REPORTS))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE);
    }

    @Test
    @DisplayName("uploadPdf_wrongExtensionOrMimeOrMagicBytes_throwsInvalidPdf")
    void uploadPdf_wrongExtensionOrMimeOrMagicBytes_throwsInvalidPdf() {
        byte[] validPdf = "%PDF-1.4\nhello".getBytes(StandardCharsets.US_ASCII);

        MockMultipartFile wrongExt = new MockMultipartFile("file", "doc.txt", "application/pdf", validPdf);
        assertThatThrownBy(() -> service.uploadPdf(wrongExt, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE);

        MockMultipartFile wrongMime = new MockMultipartFile("file", "doc.pdf", "image/png", validPdf);
        assertThatThrownBy(() -> service.uploadPdf(wrongMime, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE);

        MockMultipartFile fakePdfBytes = new MockMultipartFile(
                "file", "fake.pdf", "application/pdf", "NOT_A_PDF_HEADER".getBytes(StandardCharsets.US_ASCII)
        );
        assertThatThrownBy(() -> service.uploadPdf(fakePdfBytes, CloudinaryDocumentStorageService.FOLDER_ACCEPTANCE_STEPS))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE);
    }

    @Test
    @DisplayName("downloadPdf_http200_generatesSignedAuthenticatedUrlAndReturnsPdfBytes")
    void downloadPdf_http200_generatesSignedAuthenticatedUrlAndReturnsPdfBytes() throws Exception {
        byte[] expected = "%PDF-1.7\ncontent".getBytes(StandardCharsets.US_ASCII);
        com.cloudinary.Url mockUrl = mock(com.cloudinary.Url.class);
        when(cloudinary.url()).thenReturn(mockUrl);
        when(mockUrl.resourceType("raw")).thenReturn(mockUrl);
        when(mockUrl.type("authenticated")).thenReturn(mockUrl);
        when(mockUrl.signed(true)).thenReturn(mockUrl);
        when(mockUrl.generate("cityfix/acceptance-reports/report.pdf"))
                .thenReturn("https://res.cloudinary.com/demo/raw/authenticated/s--sig--/v1/cityfix/acceptance-reports/report.pdf");

        HttpURLConnection mockConn = mock(HttpURLConnection.class);
        when(mockConn.getResponseCode()).thenReturn(200);
        when(mockConn.getInputStream()).thenReturn(new ByteArrayInputStream(expected));

        CloudinaryDocumentStorageServiceImpl spyService = new CloudinaryDocumentStorageServiceImpl(cloudinary) {
            @Override
            protected HttpURLConnection openConnection(String fileUrl) {
                assertThat(fileUrl).contains("/authenticated/s--sig--/");
                return mockConn;
            }
        };

        byte[] downloaded = spyService.downloadPdf("cityfix/acceptance-reports/report.pdf");
        assertThat(downloaded).isEqualTo(expected);
        verify(mockUrl).resourceType("raw");
        verify(mockUrl).type("authenticated");
        verify(mockUrl).signed(true);
    }

    @Test
    @DisplayName("downloadPdf_non2xxStatus_throwsDownloadFailed")
    void downloadPdf_non2xxStatus_throwsDownloadFailed() throws Exception {
        com.cloudinary.Url mockUrl = mock(com.cloudinary.Url.class);
        when(cloudinary.url()).thenReturn(mockUrl);
        when(mockUrl.resourceType("raw")).thenReturn(mockUrl);
        when(mockUrl.type("authenticated")).thenReturn(mockUrl);
        when(mockUrl.signed(true)).thenReturn(mockUrl);
        when(mockUrl.generate("cityfix/acceptance-reports/missing.pdf"))
                .thenReturn("https://res.cloudinary.com/demo/raw/authenticated/s--sig--/v1/missing.pdf");

        HttpURLConnection mockConn = mock(HttpURLConnection.class);
        when(mockConn.getResponseCode()).thenReturn(404);

        CloudinaryDocumentStorageServiceImpl spyService = new CloudinaryDocumentStorageServiceImpl(cloudinary) {
            @Override
            protected HttpURLConnection openConnection(String fileUrl) {
                return mockConn;
            }
        };

        assertThatThrownBy(() -> spyService.downloadPdf("cityfix/acceptance-reports/missing.pdf"))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ACCEPTANCE_FILE_DOWNLOAD_FAILED);
    }

    @Test
    @DisplayName("deleteRawFileQuietly_callsDestroyWithRawAndAuthenticatedAndSwallowsException")
    void deleteRawFileQuietly_callsDestroyWithRawAndAuthenticatedAndSwallowsException() throws Exception {
        Map<String, Object> expectedParams = Map.of("resource_type", "raw", "type", "authenticated");
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.destroy("cityfix/acceptance-reports/doc.pdf", expectedParams))
                .thenReturn(Map.of("result", "ok"));

        service.deleteRawFileQuietly("cityfix/acceptance-reports/doc.pdf");
        verify(uploader).destroy("cityfix/acceptance-reports/doc.pdf", expectedParams);

        when(uploader.destroy("cityfix/acceptance-reports/broken.pdf", expectedParams))
                .thenThrow(new IOException("network error"));
        service.deleteRawFileQuietly("cityfix/acceptance-reports/broken.pdf");
    }
}

