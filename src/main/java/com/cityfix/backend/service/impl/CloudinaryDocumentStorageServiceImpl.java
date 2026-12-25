package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.service.CloudinaryDocumentStorageService;
import com.cloudinary.Cloudinary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CloudinaryDocumentStorageServiceImpl implements CloudinaryDocumentStorageService {

    static final long MAX_PDF_SIZE_BYTES = 20L * 1024 * 1024; // 20MB
    private static final byte[] PDF_MAGIC_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private final Cloudinary cloudinary;

    @Override
    public UploadedPdfDocument uploadPdf(MultipartFile file, String folder) {
        byte[] pdfBytes = validateAndReadPdfBytes(file);
        String originalFilename = sanitizeFileName(file.getOriginalFilename());
        String uniquePublicIdName = UUID.randomUUID() + ".pdf";
        String uploadedPublicId = folder + "/" + uniquePublicIdName;

        try {
            Map<String, Object> uploadParams = Map.of(
                    "resource_type", "raw",
                    "type", "authenticated",
                    "folder", folder,
                    "public_id", uniquePublicIdName
            );
            @SuppressWarnings("unchecked")
            Map<String, Object> uploadResult = cloudinary.uploader().upload(pdfBytes, uploadParams);
            if (uploadResult == null || uploadResult.get("secure_url") == null) {
                throw new AppException(ErrorCode.ACCEPTANCE_FILE_UPLOAD_FAILED);
            }
            String secureUrl = uploadResult.get("secure_url").toString();
            if (uploadResult.get("public_id") != null) {
                uploadedPublicId = uploadResult.get("public_id").toString();
            }
            return new UploadedPdfDocument(secureUrl, uploadedPublicId, originalFilename, pdfBytes.length);
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            log.error("Lỗi khi upload tệp PDF nghiệm thu lên Cloudinary (folder={}): {}", folder, e.getMessage(), e);
            throw new AppException(ErrorCode.ACCEPTANCE_FILE_UPLOAD_FAILED);
        }
    }

    @Override
    public byte[] downloadPdf(String publicId) {
        if (publicId == null || publicId.isBlank()) {
            throw new AppException(ErrorCode.ACCEPTANCE_FILE_DOWNLOAD_FAILED, "Mã tệp PDF (publicId) không hợp lệ");
        }
        try {
            String signedUrl = cloudinary.url()
                    .resourceType("raw")
                    .type("authenticated")
                    .signed(true)
                    .generate(publicId);
            if (signedUrl == null || signedUrl.isBlank()) {
                throw new AppException(ErrorCode.ACCEPTANCE_FILE_DOWNLOAD_FAILED);
            }
            HttpURLConnection connection = openConnection(signedUrl);
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                log.error("Cloudinary trả về mã HTTP {} khi tải PDF authenticated (publicId={})", status, publicId);
                throw new AppException(ErrorCode.ACCEPTANCE_FILE_DOWNLOAD_FAILED);
            }
            try (InputStream is = connection.getInputStream()) {
                return is.readAllBytes();
            }
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            log.error("Lỗi khi tải tệp PDF nghiệm thu (publicId={}): {}", publicId, e.getMessage(), e);
            throw new AppException(ErrorCode.ACCEPTANCE_FILE_DOWNLOAD_FAILED);
        }
    }

    @Override
    public void deleteRawFileQuietly(String publicId) {
        if (publicId == null || publicId.isBlank()) {
            return;
        }
        try {
            cloudinary.uploader().destroy(publicId, Map.of(
                    "resource_type", "raw",
                    "type", "authenticated"
            ));
            log.info("Đã xóa tệp PDF authenticated trên Cloudinary: {}", publicId);
        } catch (Exception e) {
            log.warn("Không thể xóa tệp PDF trên Cloudinary ({}): {}", publicId, e.getMessage());
        }
    }

    protected HttpURLConnection openConnection(String fileUrl) throws IOException {
        return (HttpURLConnection) URI.create(fileUrl).toURL().openConnection();
    }

    private byte[] validateAndReadPdfBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Tệp PDF nghiệm thu không được để trống");
        }
        if (file.getSize() > MAX_PDF_SIZE_BYTES) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Dung lượng tệp PDF vượt quá giới hạn tối đa 20MB");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.trim().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Chỉ chấp nhận tệp có phần mở rộng .pdf");
        }

        String contentType = file.getContentType();
        if (contentType == null || !contentType.trim().toLowerCase(Locale.ROOT).startsWith("application/pdf")) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Định dạng MIME phải là application/pdf");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Không thể đọc nội dung tệp PDF");
        }

        if (bytes.length < PDF_MAGIC_HEADER.length) {
            throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Nội dung tệp không đúng chuẩn định dạng PDF");
        }
        for (int i = 0; i < PDF_MAGIC_HEADER.length; i++) {
            if (bytes[i] != PDF_MAGIC_HEADER[i]) {
                throw new AppException(ErrorCode.ACCEPTANCE_INVALID_PDF_FILE, "Nội dung tệp không đúng chữ ký định dạng PDF (%PDF-)");
            }
        }
        return bytes;
    }

    private String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "acceptance.pdf";
        }
        String baseName = rawName.replace("\\", "/");
        int lastSlash = baseName.lastIndexOf('/');
        if (lastSlash >= 0) {
            baseName = baseName.substring(lastSlash + 1);
        }
        baseName = baseName.replaceAll("[\\r\\n\"]", "_").trim();
        return baseName.isEmpty() ? "acceptance.pdf" : baseName;
    }
}

