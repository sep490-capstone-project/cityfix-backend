package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.JurisdictionZoneImportResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneResponse;
import com.cityfix.backend.model.dto.response.ZoneCategoryJurisdictionResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.JurisdictionZone;
import com.cityfix.backend.model.entity.ZoneCategoryJurisdiction;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.ZoneType;
import com.cityfix.backend.repository.AdministrativeBoundaryRepository;
import com.cityfix.backend.repository.CategoryRepository;
import com.cityfix.backend.repository.JurisdictionZoneRepository;
import com.cityfix.backend.repository.ZoneCategoryJurisdictionRepository;
import com.cityfix.backend.service.JurisdictionZoneService;
import com.cityfix.backend.util.GeoUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKTReader;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class JurisdictionZoneServiceImpl implements JurisdictionZoneService {

    private static final long MAX_CSV_FILE_SIZE_BYTES = 10L * 1024 * 1024; // 10MB
    static final int MAX_CSV_ROWS = 2000;
    static final long JURISDICTION_IMPORT_ADVISORY_LOCK_KEY = 48002026L;
    private static final int SRID_WGS84 = 4326;

    private static final List<String> REQUIRED_HEADERS = List.of(
            "zone_code",
            "zone_name",
            "zone_type",
            "buffer_meters",
            "wkt",
            "category_name",
            "management_level",
            "priority"
    );

    private final JurisdictionZoneRepository jurisdictionZoneRepository;
    private final ZoneCategoryJurisdictionRepository zoneCategoryJurisdictionRepository;
    private final CategoryRepository categoryRepository;
    private final AdministrativeBoundaryRepository administrativeBoundaryRepository;

    @Override
    @Transactional
    public JurisdictionZoneImportResponse importFromCsv(MultipartFile file) {
        String csvContent = validateAndReadCsvContent(file);

        List<Category> activeCategories = categoryRepository.findAllByIsDeletedFalse();
        Map<UUID, Category> categoryById = new HashMap<>();
        Map<String, Category> categoryByNormalizedName = new HashMap<>();
        for (Category cat : activeCategories) {
            if (cat != null && cat.getCategoryId() != null) {
                categoryById.put(cat.getCategoryId(), cat);
                if (cat.getName() != null) {
                    categoryByNormalizedName.put(normalizeKey(cat.getName()), cat);
                }
            }
        }

        // Khởi tạo mới GeometryFactory & WKTReader per-import (WKTReader không thread-safe)
        GeometryFactory geometryFactory = new GeometryFactory(new PrecisionModel(), SRID_WGS84);
        WKTReader wktReader = new WKTReader(geometryFactory);

        List<ParsedCsvRow> parsedRows = parseAndValidateRows(csvContent, wktReader, categoryById, categoryByNormalizedName);
        if (parsedRows.isEmpty()) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Tệp CSV không có dữ liệu phân vùng nào để import.");
        }

        // Nhóm các dòng theo zone_code chuẩn hóa và kiểm tra nhất quán giữa các dòng cùng zone_code
        Map<String, ZoneDraft> zoneDraftsByCode = new LinkedHashMap<>();
        Set<String> seenZoneCategoryPairs = new HashSet<>();

        for (ParsedCsvRow row : parsedRows) {
            String pairKey = row.normalizedZoneCode + "::" + row.category.getCategoryId();
            if (!seenZoneCategoryPairs.add(pairKey)) {
                throw new AppException(
                        ErrorCode.JURISDICTION_CSV_INVALID,
                        "Dòng " + row.rowNumber + ": Trùng lặp cặp (zone_code='" + row.zoneCode
                                + "', category='" + row.category.getName() + "') trong cùng tệp CSV."
                );
            }

            ZoneDraft existingDraft = zoneDraftsByCode.get(row.normalizedZoneCode);
            if (existingDraft == null) {
                zoneDraftsByCode.put(row.normalizedZoneCode, new ZoneDraft(
                        row.zoneCode,
                        row.zoneName,
                        row.zoneType,
                        row.bufferMeters,
                        row.geometry,
                        row.canonicalWkt,
                        row.description
                ));
            } else {
                if (!existingDraft.zoneName.equals(row.zoneName)
                        || !Objects.equals(existingDraft.description, row.description)
                        || existingDraft.zoneType != row.zoneType
                        || !existingDraft.bufferMeters.equals(row.bufferMeters)
                        || !existingDraft.geometry.equalsExact(row.geometry)) {
                    throw new AppException(
                            ErrorCode.JURISDICTION_CSV_INVALID,
                            "Dòng " + row.rowNumber + ": zone_code '" + row.zoneCode
                                    + "' có thông tin zone_name, description, zone_type, buffer_meters hoặc WKT không đồng nhất với dòng khai báo trước đó trong cùng tệp CSV."
                    );
                }
            }
        }

        // 1. Kiểm tra chồng lấn không gian & trùng hình học giống hệt giữa các dòng trong cùng tệp CSV
        validateInCsvOverlaps(parsedRows);

        // 1.5. Khóa transaction-scoped advisory lock trên PostgreSQL để chống race condition khi import CSV đồng thời
        jurisdictionZoneRepository.acquireImportAdvisoryLock(JURISDICTION_IMPORT_ADVISORY_LOCK_KEY);

        // 2. Nạp trước các zone đã tồn tại trong DB theo danh sách zone_code trong CSV
        List<JurisdictionZone> existingZones = jurisdictionZoneRepository.findActiveByNormalizedCodes(zoneDraftsByCode.keySet());
        Map<String, JurisdictionZone> existingZoneByCode = new HashMap<>();
        for (JurisdictionZone z : existingZones) {
            if (z != null && z.getCode() != null) {
                existingZoneByCode.put(normalizeKey(z.getCode()), z);
            }
        }

        // 3. Đối chiếu zone_code đã tồn tại, kiểm tra trùng cặp (zone_id, category_id) & kiểm tra chồng lấn với DB
        for (ParsedCsvRow row : parsedRows) {
            JurisdictionZone existingZone = existingZoneByCode.get(row.normalizedZoneCode);
            UUID excludeZoneId = null;

            if (existingZone != null) {
                excludeZoneId = existingZone.getZoneId();

                // 3a. Nếu zone_code đã có trong DB -> đối chiếu zone_type, buffer_meters, và hình học
                boolean geometryMatches = existingZone.getGeom() != null
                        && (existingZone.getGeom().equalsExact(row.geometry)
                        || existingZone.getGeom().equalsTopo(row.geometry));
                if (existingZone.getZoneType() != row.zoneType
                        || !Objects.equals(existingZone.getBufferMeters(), row.bufferMeters)
                        || !geometryMatches) {
                    throw new AppException(
                            ErrorCode.JURISDICTION_CSV_INVALID,
                            "Dòng " + row.rowNumber + ": zone_code '" + row.zoneCode
                                    + "' đã tồn tại trong hệ thống với loại vùng, bán kính buffer hoặc tọa độ hình học khác."
                    );
                }

                // 3b. Chặn trùng cặp (zone_id, category_id) đang active trong DB trước khi lưu
                boolean mappingAlreadyExists = zoneCategoryJurisdictionRepository
                        .existsByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalse(
                                existingZone.getZoneId(),
                                row.category.getCategoryId()
                        );
                if (mappingAlreadyExists) {
                    throw new AppException(
                            ErrorCode.JURISDICTION_OVERLAP_DETECTED,
                            "Dòng " + row.rowNumber + ": Phân vùng '" + row.zoneCode
                                    + "' đã được gán cho danh mục '" + row.category.getName() + "' trước đó."
                    );
                }
            }

            // 3c. Kiểm tra trùng hình học giống hệt (ST_Equals, kể cả khác priority) & chồng lấn cùng priority trong DB
            Optional<ZoneCategoryJurisdictionRepository.OverlappingZoneProjection> conflictOpt =
                    zoneCategoryJurisdictionRepository.findOverlappingActiveZone(
                            row.category.getCategoryId(),
                            row.priority,
                            row.zoneType.name(),
                            row.canonicalWkt,
                            excludeZoneId
                    );

            if (conflictOpt.isPresent()) {
                ZoneCategoryJurisdictionRepository.OverlappingZoneProjection conflict = conflictOpt.get();
                throw new AppException(
                        ErrorCode.JURISDICTION_OVERLAP_DETECTED,
                        "Dòng " + row.rowNumber + " (zone '" + row.zoneCode + "') bị chồng lấn hoặc trùng tọa độ với phân vùng đã tồn tại '"
                                + conflict.getZoneCode() + "' (" + conflict.getZoneName()
                                + ") cho cùng danh mục '" + row.category.getName()
                                + "' (mức ưu tiên " + row.priority + ")."
                );
            }
        }

        // 4. Lưu mới hoặc tái sử dụng JurisdictionZone và lưu các ZoneCategoryJurisdiction mới
        int zonesCreated = 0;
        int zonesUpdated = 0;
        Map<String, JurisdictionZone> savedZoneByCode = new HashMap<>();

        for (Map.Entry<String, ZoneDraft> entry : zoneDraftsByCode.entrySet()) {
            String normalizedCode = entry.getKey();
            ZoneDraft draft = entry.getValue();
            JurisdictionZone entity = existingZoneByCode.get(normalizedCode);

            if (entity == null) {
                entity = JurisdictionZone.builder()
                        .code(draft.zoneCode)
                        .name(draft.zoneName)
                        .zoneType(draft.zoneType)
                        .geom(draft.geometry)
                        .bufferMeters(draft.bufferMeters)
                        .description(draft.description)
                        .isActive(true)
                        .build();
                JurisdictionZone saved = jurisdictionZoneRepository.save(entity);
                savedZoneByCode.put(normalizedCode, saved);
                zonesCreated++;
            } else {
                // Tái sử dụng JurisdictionZone đã khớp tọa độ/loại vùng trong DB
                savedZoneByCode.put(normalizedCode, entity);
            }
        }

        int mappingsCreated = 0;
        int mappingsUpdated = 0;

        for (ParsedCsvRow row : parsedRows) {
            JurisdictionZone zone = savedZoneByCode.get(row.normalizedZoneCode);
            ZoneCategoryJurisdiction mapping = ZoneCategoryJurisdiction.builder()
                    .zone(zone)
                    .category(row.category)
                    .managementLevel(row.managementLevel)
                    .priority(row.priority)
                    .isActive(true)
                    .build();
            zoneCategoryJurisdictionRepository.save(mapping);
            mappingsCreated++;
        }

        log.info("Imported GIS jurisdiction CSV: rows={}, zonesCreated={}, zonesUpdated={}, mappingsCreated={}, mappingsUpdated={}",
                parsedRows.size(), zonesCreated, zonesUpdated, mappingsCreated, mappingsUpdated);

        return JurisdictionZoneImportResponse.builder()
                .totalRowsProcessed(parsedRows.size())
                .zonesCreated(zonesCreated)
                .zonesUpdated(zonesUpdated)
                .mappingsCreated(mappingsCreated)
                .mappingsUpdated(mappingsUpdated)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<JurisdictionZoneResponse> getAllZones(Pageable pageable) {
        return getAllZones(null, null, null, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<JurisdictionZoneResponse> getAllZones(Long boundaryId, String province, String ward, Pageable pageable) {
        String trimmedProvince = province != null ? province.trim() : null;
        String trimmedWard = ward != null ? ward.trim() : null;
        boolean hasProvince = trimmedProvince != null && !trimmedProvince.isEmpty();
        boolean hasWard = trimmedWard != null && !trimmedWard.isEmpty();

        Page<JurisdictionZone> zonePage;
        if (boundaryId != null) {
            if (!administrativeBoundaryRepository.existsById(boundaryId)) {
                throw new AppException(
                        ErrorCode.ADMINISTRATIVE_BOUNDARY_NOT_FOUND,
                        "Không tìm thấy ranh giới hành chính với boundaryId: " + boundaryId
                );
            }
            Pageable unsortedPageable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
            zonePage = jurisdictionZoneRepository.findActiveZonesByBoundaryId(boundaryId, unsortedPageable);
        } else if (hasProvince || hasWard) {
            String normProvince = hasProvince ? normalizeAdministrativeName(trimmedProvince, "PROVINCE") : "";
            String normWard = hasWard ? normalizeAdministrativeName(trimmedWard, "WARD") : "";
            Pageable unsortedPageable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
            zonePage = jurisdictionZoneRepository.findActiveZonesByProvinceAndWard(
                    hasProvince ? trimmedProvince : "",
                    normProvince,
                    hasWard ? trimmedWard : "",
                    normWard,
                    unsortedPageable
            );
        } else {
            zonePage = jurisdictionZoneRepository.findAllByIsDeletedFalseOrderByCreatedAtDesc(pageable);
        }

        if (zonePage.isEmpty()) {
            return zonePage.map(z -> toZoneResponse(z, Collections.emptyList()));
        }

        List<UUID> zoneIds = zonePage.getContent().stream()
                .map(JurisdictionZone::getZoneId)
                .filter(Objects::nonNull)
                .toList();

        Map<UUID, List<ZoneCategoryJurisdictionResponse>> mappingsByZoneId = zoneCategoryJurisdictionRepository
                .findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(zoneIds)
                .stream()
                .collect(Collectors.groupingBy(
                        m -> m.getZone().getZoneId(),
                        Collectors.mapping(this::toMappingResponse, Collectors.toList())
                ));

        return zonePage.map(zone -> toZoneResponse(
                zone,
                mappingsByZoneId.getOrDefault(zone.getZoneId(), Collections.emptyList())
        ));
    }

    private String normalizeAdministrativeName(String raw, String type) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        if ("PROVINCE".equalsIgnoreCase(type)) {
            return GeoUtils.normalizeProvince(raw);
        }
        String cleaned = raw.trim().replaceAll("\\s+", " ");
        if ("WARD".equalsIgnoreCase(type)) {
            cleaned = cleaned.replaceFirst("(?iu)^(phường\\s+|p\\.\\s*|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*|đặc\\s+khu\\s+)", "").trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    @Override
    @Transactional
    public void deleteZone(UUID zoneId) {
        JurisdictionZone zone = jurisdictionZoneRepository.findByZoneIdAndIsDeletedFalse(zoneId)
                .orElseThrow(() -> new AppException(ErrorCode.JURISDICTION_ZONE_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now();
        zone.setDeleted(true);
        zone.setActive(false);
        zone.setDeletedAt(now);
        jurisdictionZoneRepository.save(zone);

        List<ZoneCategoryJurisdiction> mappings = zoneCategoryJurisdictionRepository.findByZone_ZoneIdAndIsDeletedFalse(zoneId);
        if (mappings != null && !mappings.isEmpty()) {
            for (ZoneCategoryJurisdiction mapping : mappings) {
                mapping.setDeleted(true);
                mapping.setActive(false);
                mapping.setDeletedAt(now);
            }
            zoneCategoryJurisdictionRepository.saveAll(mappings);
        }
    }

    // ─── CSV Validation & Parsing Helpers ────────────────────────────────────

    private String validateAndReadCsvContent(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Tệp CSV không được để trống.");
        }

        if (file.getSize() > MAX_CSV_FILE_SIZE_BYTES) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dung lượng tệp CSV vượt quá giới hạn tối đa 10MB.");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.trim().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Chỉ chấp nhận tệp định dạng .csv.");
        }

        String content;
        try {
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            content = decoder.decode(ByteBuffer.wrap(file.getBytes())).toString();
        } catch (CharacterCodingException e) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Tệp CSV phải sử dụng bảng mã UTF-8 hợp lệ.");
        } catch (IOException e) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Không thể đọc nội dung tệp CSV.");
        }

        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }

        if (content.isBlank()) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Nội dung tệp CSV không được để trống.");
        }

        return content;
    }

    private List<ParsedCsvRow> parseAndValidateRows(
            String csvContent,
            WKTReader wktReader,
            Map<UUID, Category> categoryById,
            Map<String, Category> categoryByNormalizedName
    ) {
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreHeaderCase(true)
                .setTrim(true)
                .setIgnoreEmptyLines(true)
                .get();

        List<ParsedCsvRow> rows = new ArrayList<>();
        try (CSVParser parser = format.parse(new StringReader(csvContent))) {
            Map<String, Integer> headerMap = parser.getHeaderMap();
            if (headerMap == null || headerMap.isEmpty()) {
                throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Tệp CSV thiếu dòng tiêu đề (header).");
            }

            Map<String, String> normalizedHeaderToActual = new HashMap<>();
            for (String h : headerMap.keySet()) {
                if (h != null) {
                    normalizedHeaderToActual.put(h.trim().toLowerCase(Locale.ROOT), h);
                }
            }

            List<String> missingHeaders = REQUIRED_HEADERS.stream()
                    .filter(req -> !normalizedHeaderToActual.containsKey(req))
                    .toList();
            if (!missingHeaders.isEmpty()) {
                throw new AppException(
                        ErrorCode.JURISDICTION_CSV_INVALID,
                        "Tệp CSV thiếu các cột bắt buộc: " + String.join(", ", missingHeaders)
                );
            }

            String descriptionHeader = normalizedHeaderToActual.get("description");

            for (CSVRecord record : parser) {
                int rowNumber = (int) record.getRecordNumber() + 1;
                if (rows.size() >= MAX_CSV_ROWS) {
                    throw new AppException(
                            ErrorCode.JURISDICTION_CSV_INVALID,
                            "Số dòng dữ liệu trong tệp CSV vượt quá giới hạn tối đa " + MAX_CSV_ROWS + " dòng mỗi lần import."
                    );
                }

                String zoneCode = getRequiredField(record, normalizedHeaderToActual.get("zone_code"), "zone_code", rowNumber);
                if (zoneCode.length() > 100) {
                    throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": zone_code vượt quá 100 ký tự.");
                }

                String zoneName = getRequiredField(record, normalizedHeaderToActual.get("zone_name"), "zone_name", rowNumber);
                if (zoneName.length() > 255) {
                    throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": zone_name vượt quá 255 ký tự.");
                }

                String zoneTypeRaw = getRequiredField(record, normalizedHeaderToActual.get("zone_type"), "zone_type", rowNumber);
                ZoneType zoneType = parseZoneType(zoneTypeRaw, rowNumber);

                String bufferRaw = getRequiredField(record, normalizedHeaderToActual.get("buffer_meters"), "buffer_meters", rowNumber);
                int bufferMeters = parseNonNegativeInt(bufferRaw, "buffer_meters", rowNumber);

                String wktRaw = getRequiredField(record, normalizedHeaderToActual.get("wkt"), "wkt", rowNumber);
                Geometry geom = parseAndValidateGeometry(wktRaw, zoneType, wktReader, rowNumber);

                String categoryRaw = getRequiredField(record, normalizedHeaderToActual.get("category_name"), "category_name", rowNumber);
                Category category = resolveCategory(categoryRaw, categoryById, categoryByNormalizedName, rowNumber);

                String levelRaw = getRequiredField(record, normalizedHeaderToActual.get("management_level"), "management_level", rowNumber);
                ManagementLevel managementLevel = parseManagementLevel(levelRaw, rowNumber);

                String priorityRaw = getRequiredField(record, normalizedHeaderToActual.get("priority"), "priority", rowNumber);
                int priority = parsePositiveInt(priorityRaw, "priority", rowNumber);

                String description = null;
                if (descriptionHeader != null && record.isMapped(descriptionHeader)) {
                    String descVal = record.get(descriptionHeader);
                    if (descVal != null && !descVal.isBlank()) {
                        description = descVal.trim();
                    }
                }

                rows.add(new ParsedCsvRow(
                        rowNumber,
                        zoneCode,
                        normalizeKey(zoneCode),
                        zoneName,
                        zoneType,
                        bufferMeters,
                        geom,
                        geom.toText(),
                        description,
                        category,
                        managementLevel,
                        priority
                ));
            }
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Lỗi đọc cấu trúc tệp CSV: " + e.getMessage());
        }

        return rows;
    }

    private String getRequiredField(CSVRecord record, String headerName, String logicalName, int rowNumber) {
        if (!record.isMapped(headerName)) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": Thiếu cột '" + logicalName + "'.");
        }
        String value = record.get(headerName);
        if (value == null || value.isBlank()) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": Trường '" + logicalName + "' không được để trống.");
        }
        return value.trim();
    }

    private ZoneType parseZoneType(String raw, int rowNumber) {
        try {
            return ZoneType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new AppException(
                    ErrorCode.JURISDICTION_CSV_INVALID,
                    "Dòng " + rowNumber + ": zone_type '" + raw + "' không hợp lệ (chỉ chấp nhận ROAD hoặc AREA)."
            );
        }
    }

    private ManagementLevel parseManagementLevel(String raw, int rowNumber) {
        try {
            return ManagementLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new AppException(
                    ErrorCode.JURISDICTION_CSV_INVALID,
                    "Dòng " + rowNumber + ": management_level '" + raw + "' không hợp lệ (chỉ chấp nhận WARD, CITY hoặc THIRD_PARTY)."
            );
        }
    }

    private int parseNonNegativeInt(String raw, String fieldName, int rowNumber) {
        try {
            int val = Integer.parseInt(raw.trim());
            if (val < 0) {
                throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": " + fieldName + " phải >= 0.");
            }
            return val;
        } catch (NumberFormatException e) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": " + fieldName + " phải là số nguyên hợp lệ.");
        }
    }

    private int parsePositiveInt(String raw, String fieldName, int rowNumber) {
        try {
            int val = Integer.parseInt(raw.trim());
            if (val < 1) {
                throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": " + fieldName + " phải >= 1.");
            }
            return val;
        } catch (NumberFormatException e) {
            throw new AppException(ErrorCode.JURISDICTION_CSV_INVALID, "Dòng " + rowNumber + ": " + fieldName + " phải là số nguyên dương.");
        }
    }

    private Category resolveCategory(
            String raw,
            Map<UUID, Category> categoryById,
            Map<String, Category> categoryByNormalizedName,
            int rowNumber
    ) {
        String trimmed = raw.trim();
        try {
            UUID parsedUuid = UUID.fromString(trimmed);
            Category byId = categoryById.get(parsedUuid);
            if (byId != null) {
                return byId;
            }
        } catch (IllegalArgumentException ignored) {
            // Không phải UUID, tra cứu theo tên
        }

        Category byName = categoryByNormalizedName.get(normalizeKey(trimmed));
        if (byName == null) {
            throw new AppException(
                    ErrorCode.JURISDICTION_CSV_INVALID,
                    "Dòng " + rowNumber + ": Không tìm thấy danh mục sự cố '" + trimmed + "' trong hệ thống."
            );
        }
        return byName;
    }

    private Geometry parseAndValidateGeometry(String wkt, ZoneType zoneType, WKTReader wktReader, int rowNumber) {
        Geometry geom;
        try {
            geom = wktReader.read(wkt);
        } catch (ParseException | IllegalArgumentException e) {
            throw new AppException(
                    ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                    "Dòng " + rowNumber + ": Lỗi cú pháp WKT (" + e.getMessage() + ")."
            );
        }

        if (geom == null || geom.isEmpty()) {
            throw new AppException(
                    ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                    "Dòng " + rowNumber + ": Hình học WKT rỗng."
            );
        }

        // Kiểm tra toàn bộ tọa độ nằm trong phạm vi hợp lệ của hệ tọa độ WGS84
        geom.apply((CoordinateFilter) c -> {
            if (!Double.isFinite(c.x) || c.x < -180.0 || c.x > 180.0
                    || !Double.isFinite(c.y) || c.y < -90.0 || c.y > 90.0) {
                throw new AppException(
                        ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                        "Dòng " + rowNumber + ": Tọa độ phải nằm trong phạm vi WGS84 (kinh độ [-180, 180], vĩ độ [-90, 90])."
                );
            }
        });

        geom.setSRID(SRID_WGS84);

        if (!geom.isValid()) {
            throw new AppException(
                    ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                    "Dòng " + rowNumber + ": Hình học WKT không hợp lệ (đa giác tự cắt hoặc lỗi topology)."
            );
        }

        if (zoneType == ZoneType.ROAD) {
            if (!(geom instanceof LineString) && !(geom instanceof MultiLineString)) {
                throw new AppException(
                        ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                        "Dòng " + rowNumber + ": zone_type=ROAD yêu cầu hình học LineString hoặc MultiLineString (nhận được: "
                                + geom.getGeometryType() + ")."
                );
            }
        } else if (zoneType == ZoneType.AREA) {
            if (!(geom instanceof Polygon) && !(geom instanceof MultiPolygon)) {
                throw new AppException(
                        ErrorCode.JURISDICTION_GEOMETRY_INVALID,
                        "Dòng " + rowNumber + ": zone_type=AREA yêu cầu hình học Polygon hoặc MultiPolygon (nhận được: "
                                + geom.getGeometryType() + ")."
                );
            }
        }

        return geom;
    }

    private void validateInCsvOverlaps(List<ParsedCsvRow> rows) {
        Map<UUID, List<ParsedCsvRow>> rowsByCategory = new LinkedHashMap<>();
        for (ParsedCsvRow row : rows) {
            rowsByCategory.computeIfAbsent(row.category.getCategoryId(), k -> new ArrayList<>()).add(row);
        }

        for (List<ParsedCsvRow> categoryRows : rowsByCategory.values()) {
            for (int i = 0; i < categoryRows.size(); i++) {
                ParsedCsvRow a = categoryRows.get(i);
                for (int j = i + 1; j < categoryRows.size(); j++) {
                    ParsedCsvRow b = categoryRows.get(j);
                    if (a.normalizedZoneCode.equals(b.normalizedZoneCode)) {
                        continue;
                    }

                    // Chặn trùng hình học giống hệt (ST_Equals) cho cùng category_id kể cả khi khác priority
                    if (a.geometry.equalsTopo(b.geometry)) {
                        throw new AppException(
                                ErrorCode.JURISDICTION_OVERLAP_DETECTED,
                                "Dòng " + b.rowNumber + " (zone '" + b.zoneCode + "') có tọa độ hình học trùng hệt với dòng "
                                        + a.rowNumber + " (zone '" + a.zoneCode + "') cho cùng danh mục '"
                                        + b.category.getName() + "' (không được phép dù khác mức ưu tiên)."
                        );
                    }

                    if (a.priority != b.priority) {
                        continue;
                    }

                    if (hasSpatialOverlap(a.zoneType, a.geometry, b.zoneType, b.geometry)) {
                        throw new AppException(
                                ErrorCode.JURISDICTION_OVERLAP_DETECTED,
                                "Dòng " + b.rowNumber + " (zone '" + b.zoneCode + "') bị chồng lấn không gian với dòng "
                                        + a.rowNumber + " (zone '" + a.zoneCode + "') cho cùng danh mục '"
                                        + b.category.getName() + "' và mức ưu tiên " + b.priority + "."
                        );
                    }
                }
            }
        }
    }

    static boolean hasSpatialOverlap(ZoneType typeA, Geometry geomA, ZoneType typeB, Geometry geomB) {
        if (!geomA.intersects(geomB)) {
            return false;
        }
        IntersectionMatrix matrix = geomA.relate(geomB);
        if (typeA == ZoneType.AREA && typeB == ZoneType.AREA) {
            return matrix.matches("2********");
        }
        if (typeA == ZoneType.ROAD && typeB == ZoneType.ROAD) {
            return matrix.matches("1********");
        }
        return matrix.matches("1********") || matrix.matches("2********");
    }

    private String normalizeKey(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private JurisdictionZoneResponse toZoneResponse(
            JurisdictionZone zone,
            List<ZoneCategoryJurisdictionResponse> jurisdictions
    ) {
        return JurisdictionZoneResponse.builder()
                .zoneId(zone.getZoneId())
                .code(zone.getCode())
                .name(zone.getName())
                .zoneType(zone.getZoneType())
                .wkt(zone.getGeom() != null ? zone.getGeom().toText() : null)
                .bufferMeters(zone.getBufferMeters())
                .description(zone.getDescription())
                .isActive(zone.isActive())
                .createdAt(zone.getCreatedAt())
                .updatedAt(zone.getUpdatedAt())
                .jurisdictions(jurisdictions)
                .build();
    }

    private ZoneCategoryJurisdictionResponse toMappingResponse(ZoneCategoryJurisdiction mapping) {
        Category cat = mapping.getCategory();
        return ZoneCategoryJurisdictionResponse.builder()
                .id(mapping.getId())
                .categoryId(cat != null ? cat.getCategoryId() : null)
                .categoryName(cat != null ? cat.getName() : null)
                .managementLevel(mapping.getManagementLevel())
                .priority(mapping.getPriority())
                .isActive(mapping.isActive())
                .build();
    }

    private record ParsedCsvRow(
            int rowNumber,
            String zoneCode,
            String normalizedZoneCode,
            String zoneName,
            ZoneType zoneType,
            Integer bufferMeters,
            Geometry geometry,
            String canonicalWkt,
            String description,
            Category category,
            ManagementLevel managementLevel,
            int priority
    ) {}

    private record ZoneDraft(
            String zoneCode,
            String zoneName,
            ZoneType zoneType,
            Integer bufferMeters,
            Geometry geometry,
            String canonicalWkt,
            String description
    ) {}
}

