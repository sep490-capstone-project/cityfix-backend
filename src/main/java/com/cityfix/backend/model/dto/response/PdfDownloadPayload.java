package com.cityfix.backend.model.dto.response;

public record PdfDownloadPayload(
        byte[] content,
        String fileName,
        long fileSize
) {}

