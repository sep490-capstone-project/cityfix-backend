package com.cityfix.backend.service;

import org.springframework.web.multipart.MultipartFile;

public interface CloudinaryDocumentStorageService {

    String FOLDER_ACCEPTANCE_STEPS = "cityfix/acceptance-steps";
    String FOLDER_ACCEPTANCE_REPORTS = "cityfix/acceptance-reports";

    UploadedPdfDocument uploadPdf(MultipartFile file, String folder);

    byte[] downloadPdf(String publicId);

    void deleteRawFileQuietly(String publicId);

    record UploadedPdfDocument(
            String fileUrl,
            String publicId,
            String fileName,
            long fileSize
    ) {}
}

