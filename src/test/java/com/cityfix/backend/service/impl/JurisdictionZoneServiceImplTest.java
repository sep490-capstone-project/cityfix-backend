package com.cityfix.backend.service.impl;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.JurisdictionZoneImportResponse;
import com.cityfix.backend.model.dto.response.JurisdictionZoneResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.JurisdictionZone;
import com.cityfix.backend.model.entity.ZoneCategoryJurisdiction;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.ZoneType;
import com.cityfix.backend.repository.AdministrativeBoundaryRepository;
import com.cityfix.backend.repository.CategoryRepository;
import com.cityfix.backend.repository.JurisdictionZoneRepository;
import com.cityfix.backend.repository.ZoneCategoryJurisdictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKTReader;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JurisdictionZoneServiceImplTest {

    private static final String HEADER = "zone_code,zone_name,zone_type,buffer_meters,wkt,category_name,management_level,priority\n";

    @Mock
    private JurisdictionZoneRepository jurisdictionZoneRepository;

    @Mock
    private ZoneCategoryJurisdictionRepository zoneCategoryJurisdictionRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private AdministrativeBoundaryRepository administrativeBoundaryRepository;

    @InjectMocks
    private JurisdictionZoneServiceImpl service;

    private Category catTree;
    private Category catLight;

    @BeforeEach
    void setUp() {
        catTree = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Cây xanh")
                .isActive(true)
                .build();
        catLight = Category.builder()
                .categoryId(UUID.randomUUID())
                .name("Đèn đường")
                .isActive(true)
                .build();
    }

    private MockMultipartFile csvFile(String content) {
        return new MockMultipartFile(
                "file",
                "zones.csv",
                "text/csv",
                content.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void stubCleanDbForImport() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree, catLight));
        when(jurisdictionZoneRepository.findActiveByNormalizedCodes(anyCollection())).thenReturn(Collections.emptyList());
        when(zoneCategoryJurisdictionRepository.findOverlappingActiveZone(any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty());
        when(jurisdictionZoneRepository.save(any(JurisdictionZone.class))).thenAnswer(inv -> {
            JurisdictionZone z = inv.getArgument(0);
            if (z.getZoneId() == null) {
                z.setZoneId(UUID.randomUUID());
            }
            return z;
        });
        when(zoneCategoryJurisdictionRepository.save(any(ZoneCategoryJurisdiction.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("importFromCsv_withUtf8BomAndCommasInWktAndSharedZoneCode_succeeds")
    void importFromCsv_withUtf8BomAndCommasInWktAndSharedZoneCode_succeeds() {
        stubCleanDbForImport();

        String csv = "\uFEFF" + HEADER
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((106.770 10.840, 106.790 10.840, 106.790 10.860, 106.770 10.860, 106.770 10.840))\",Cây xanh,WARD,10\n"
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((106.770 10.840, 106.790 10.840, 106.790 10.860, 106.770 10.860, 106.770 10.840))\"," + catLight.getCategoryId() + ",WARD,10\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));

        assertThat(result.getTotalRowsProcessed()).isEqualTo(2);
        assertThat(result.getZonesCreated()).isEqualTo(1);
        assertThat(result.getZonesUpdated()).isZero();
        assertThat(result.getMappingsCreated()).isEqualTo(2);
        assertThat(result.getMappingsUpdated()).isZero();
        verify(jurisdictionZoneRepository, times(1))
                .acquireImportAdvisoryLock(JurisdictionZoneServiceImpl.JURISDICTION_IMPORT_ADVISORY_LOCK_KEY);
        verify(jurisdictionZoneRepository, times(1)).save(any(JurisdictionZone.class));
        verify(zoneCategoryJurisdictionRepository, times(2)).save(any(ZoneCategoryJurisdiction.class));
    }

    @Test
    @DisplayName("importFromCsv_invalidWktSyntax_throwsGeometryInvalid")
    void importFromCsv_invalidWktSyntax_throwsGeometryInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        String csv = HEADER
                + "Z1,Zone 1,AREA,0,\"POLYGON((106.770 10.840, INVALID))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_GEOMETRY_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 2");
                });
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_selfIntersectingPolygon_throwsGeometryInvalid")
    void importFromCsv_selfIntersectingPolygon_throwsGeometryInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        // Bowtie self-intersecting polygon
        String csv = HEADER
                + "Z1,Bowtie,AREA,0,\"POLYGON((0 0, 10 10, 10 0, 0 10, 0 0))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_GEOMETRY_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 2");
                });
    }

    @Test
    @DisplayName("importFromCsv_zoneTypeMismatchGeometry_throwsGeometryInvalid")
    void importFromCsv_zoneTypeMismatchGeometry_throwsGeometryInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        // ROAD with Polygon WKT
        String csv = HEADER
                + "R1,Road 1,ROAD,15,\"POLYGON((0 0, 1 0, 1 1, 0 1, 0 0))\",Cây xanh,CITY,20\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_GEOMETRY_INVALID));
    }

    @Test
    @DisplayName("importFromCsv_invalidManagementLevel_throwsCsvInvalid")
    void importFromCsv_invalidManagementLevel_throwsCsvInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        String csv = HEADER
                + "Z1,KCNC,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Cây xanh,KCNC,30\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID));
    }

    @Test
    @DisplayName("importFromCsv_unknownCategory_throwsCsvInvalid")
    void importFromCsv_unknownCategory_throwsCsvInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        String csv = HEADER
                + "Z1,Zone 1,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Danh mục không tồn tại,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 2");
                });
    }

    @Test
    @DisplayName("importFromCsv_overlappingPolygonsSameCategorySamePriorityInCsv_throwsOverlapDetected")
    void importFromCsv_overlappingPolygonsSameCategorySamePriorityInCsv_throwsOverlapDetected() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        String csv = HEADER
                + "A1,Area 1,AREA,0,\"POLYGON((0 0, 4 0, 4 4, 0 4, 0 0))\",Cây xanh,WARD,10\n"
                + "A2,Area 2,AREA,0,\"POLYGON((2 2, 6 2, 6 6, 2 6, 2 2))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_OVERLAP_DETECTED);
                    assertThat(appEx.getMessage()).contains("Dòng 3").contains("A2").contains("A1");
                });
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_overlappingRoadsSameSegmentSameCategorySamePriority_throwsOverlapDetected")
    void importFromCsv_overlappingRoadsSameSegmentSameCategorySamePriority_throwsOverlapDetected() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catLight));

        String csv = HEADER
                + "R1,Road 1,ROAD,15,\"LINESTRING(0 0, 10 0)\",Đèn đường,CITY,20\n"
                + "R2,Road 2,ROAD,15,\"LINESTRING(5 0, 15 0)\",Đèn đường,CITY,20\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_OVERLAP_DETECTED));
    }

    @Test
    @DisplayName("importFromCsv_overlapWithExistingDbZone_throwsOverlapDetected")
    void importFromCsv_overlapWithExistingDbZone_throwsOverlapDetected() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));
        when(jurisdictionZoneRepository.findActiveByNormalizedCodes(anyCollection())).thenReturn(Collections.emptyList());

        ZoneCategoryJurisdictionRepository.OverlappingZoneProjection conflict =
                mock(ZoneCategoryJurisdictionRepository.OverlappingZoneProjection.class);
        when(conflict.getZoneCode()).thenReturn("EXISTING_ZONE");
        when(conflict.getZoneName()).thenReturn("Vùng đã tồn tại");

        when(zoneCategoryJurisdictionRepository.findOverlappingActiveZone(
                eq(catTree.getCategoryId()), eq(10), eq("AREA"), anyString(), isNull()))
                .thenReturn(Optional.of(conflict));

        String csv = HEADER
                + "NEW_ZONE,Vùng mới,AREA,0,\"POLYGON((0 0, 4 0, 4 4, 0 4, 0 0))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_OVERLAP_DETECTED);
                    assertThat(appEx.getMessage()).contains("EXISTING_ZONE").contains("Dòng 2");
                });
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_layeredDifferentPriorities_allowed")
    void importFromCsv_layeredDifferentPriorities_allowed() {
        stubCleanDbForImport();

        // Road priority 20 inside Area priority 10, plus KCNC area priority 30 inside Area priority 10
        String csv = HEADER
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((0 0, 10 0, 10 10, 0 10, 0 0))\",Cây xanh,WARD,10\n"
                + "LE_VAN_VIET,Đường Lê Văn Việt,ROAD,20,\"LINESTRING(1 5, 9 5)\",Cây xanh,CITY,20\n"
                + "KCNC,Khu Công nghệ cao,AREA,0,\"POLYGON((5 5, 9 5, 9 9, 5 9, 5 5))\",Cây xanh,THIRD_PARTY,30\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));

        assertThat(result.getZonesCreated()).isEqualTo(3);
        assertThat(result.getMappingsCreated()).isEqualTo(3);
    }

    @Test
    @DisplayName("importFromCsv_touchingPolygonsSharingOnlyBoundary_allowed")
    void importFromCsv_touchingPolygonsSharingOnlyBoundary_allowed() {
        stubCleanDbForImport();

        // Adjacent polygons sharing only edge x=4
        String csv = HEADER
                + "A1,Area 1,AREA,0,\"POLYGON((0 0, 4 0, 4 4, 0 4, 0 0))\",Cây xanh,WARD,10\n"
                + "A2,Area 2,AREA,0,\"POLYGON((4 0, 8 0, 8 4, 4 4, 4 0))\",Cây xanh,WARD,10\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));
        assertThat(result.getZonesCreated()).isEqualTo(2);
    }

    @Test
    @DisplayName("importFromCsv_crossingRoadsAtSingleIntersectionPoint_allowed")
    void importFromCsv_crossingRoadsAtSingleIntersectionPoint_allowed() {
        stubCleanDbForImport();

        // Perpendicular roads crossing only at (5,5)
        String csv = HEADER
                + "R1,Đường Ngang,ROAD,15,\"LINESTRING(0 5, 10 5)\",Đèn đường,CITY,20\n"
                + "R2,Đường Dọc,ROAD,15,\"LINESTRING(5 0, 5 10)\",Đèn đường,CITY,20\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));
        assertThat(result.getZonesCreated()).isEqualTo(2);
    }

    @Test
    @DisplayName("importFromCsv_overlappingPolygonsDifferentCategoriesSamePriority_allowed")
    void importFromCsv_overlappingPolygonsDifferentCategoriesSamePriority_allowed() {
        stubCleanDbForImport();

        String csv = HEADER
                + "A1,Area 1,AREA,0,\"POLYGON((0 0, 4 0, 4 4, 0 4, 0 0))\",Cây xanh,WARD,10\n"
                + "A2,Area 2,AREA,0,\"POLYGON((2 2, 6 2, 6 6, 2 6, 2 2))\",Đèn đường,WARD,10\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));
        assertThat(result.getZonesCreated()).isEqualTo(2);
        assertThat(result.getMappingsCreated()).isEqualTo(2);
    }

    @Test
    @DisplayName("getAllZones_returnsPaginatedWktWithoutNPlus1")
    void getAllZones_returnsPaginatedWktWithoutNPlus1() throws Exception {
        Geometry geom = new WKTReader(new GeometryFactory(new PrecisionModel(), 4326))
                .read("POLYGON ((0 0, 1 0, 1 1, 0 1, 0 0))");
        UUID zoneId = UUID.randomUUID();
        JurisdictionZone zone = JurisdictionZone.builder()
                .zoneId(zoneId)
                .code("TNP")
                .name("Tăng Nhơn Phú")
                .zoneType(ZoneType.AREA)
                .geom(geom)
                .bufferMeters(0)
                .isActive(true)
                .build();

        ZoneCategoryJurisdiction mapping = ZoneCategoryJurisdiction.builder()
                .id(UUID.randomUUID())
                .zone(zone)
                .category(catTree)
                .managementLevel(ManagementLevel.WARD)
                .priority(10)
                .isActive(true)
                .build();

        PageRequest pageable = PageRequest.of(0, 20);
        when(jurisdictionZoneRepository.findAllByIsDeletedFalseOrderByCreatedAtDesc(pageable))
                .thenReturn(new PageImpl<>(List.of(zone), pageable, 1));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(List.of(zoneId)))
                .thenReturn(List.of(mapping));

        Page<JurisdictionZoneResponse> page = service.getAllZones(pageable);

        assertThat(page.getContent()).hasSize(1);
        JurisdictionZoneResponse dto = page.getContent().get(0);
        assertThat(dto.getWkt()).startsWith("POLYGON");
        assertThat(dto.getJurisdictions()).hasSize(1);
        assertThat(dto.getJurisdictions().get(0).getManagementLevel()).isEqualTo(ManagementLevel.WARD);
        verify(zoneCategoryJurisdictionRepository, times(1))
                .findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(List.of(zoneId));
    }

    @Test
    @DisplayName("deleteZone_softDeletesZoneAndMappings")
    void deleteZone_softDeletesZoneAndMappings() {
        UUID zoneId = UUID.randomUUID();
        JurisdictionZone zone = JurisdictionZone.builder()
                .zoneId(zoneId)
                .code("Z1")
                .name("Zone 1")
                .zoneType(ZoneType.AREA)
                .isActive(true)
                .build();
        ZoneCategoryJurisdiction mapping = ZoneCategoryJurisdiction.builder()
                .id(UUID.randomUUID())
                .zone(zone)
                .category(catTree)
                .managementLevel(ManagementLevel.WARD)
                .priority(10)
                .isActive(true)
                .build();

        when(jurisdictionZoneRepository.findByZoneIdAndIsDeletedFalse(zoneId)).thenReturn(Optional.of(zone));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdAndIsDeletedFalse(zoneId)).thenReturn(List.of(mapping));

        service.deleteZone(zoneId);

        assertThat(zone.isDeleted()).isTrue();
        assertThat(zone.isActive()).isFalse();
        assertThat(zone.getDeletedAt()).isNotNull();
        assertThat(mapping.isDeleted()).isTrue();
        assertThat(mapping.isActive()).isFalse();
        verify(jurisdictionZoneRepository).save(zone);
        verify(zoneCategoryJurisdictionRepository).saveAll(List.of(mapping));
    }

    @Test
    @DisplayName("importFromCsv_existingZoneCodeWithMatchingGeometry_reusesZoneAndAddsNewCategory")
    void importFromCsv_existingZoneCodeWithMatchingGeometry_reusesZoneAndAddsNewCategory() throws Exception {
        Geometry existingGeom = new WKTReader(new GeometryFactory(new PrecisionModel(), 4326))
                .read("POLYGON ((106.770 10.840, 106.790 10.840, 106.790 10.860, 106.770 10.860, 106.770 10.840))");
        UUID existingZoneId = UUID.randomUUID();
        JurisdictionZone existingZone = JurisdictionZone.builder()
                .zoneId(existingZoneId)
                .code("TNP_WARD")
                .name("Phường Tăng Nhơn Phú")
                .zoneType(ZoneType.AREA)
                .geom(existingGeom)
                .bufferMeters(0)
                .isActive(true)
                .build();

        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree, catLight));
        when(jurisdictionZoneRepository.findActiveByNormalizedCodes(anyCollection())).thenReturn(List.of(existingZone));
        when(zoneCategoryJurisdictionRepository.existsByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalse(
                existingZoneId, catLight.getCategoryId())).thenReturn(false);
        when(zoneCategoryJurisdictionRepository.findOverlappingActiveZone(
                eq(catLight.getCategoryId()), eq(10), eq("AREA"), anyString(), eq(existingZoneId)))
                .thenReturn(Optional.empty());
        when(zoneCategoryJurisdictionRepository.save(any(ZoneCategoryJurisdiction.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        String csv = HEADER
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((106.770 10.840, 106.790 10.840, 106.790 10.860, 106.770 10.860, 106.770 10.840))\",Đèn đường,WARD,10\n";

        JurisdictionZoneImportResponse result = service.importFromCsv(csvFile(csv));

        assertThat(result.getZonesCreated()).isZero();
        assertThat(result.getZonesUpdated()).isZero();
        assertThat(result.getMappingsCreated()).isEqualTo(1);
        verify(jurisdictionZoneRepository, never()).save(any());
        verify(zoneCategoryJurisdictionRepository, times(1)).save(any(ZoneCategoryJurisdiction.class));
    }

    @Test
    @DisplayName("importFromCsv_existingZoneCodeWithDifferentGeometry_throwsCsvInvalid")
    void importFromCsv_existingZoneCodeWithDifferentGeometry_throwsCsvInvalid() throws Exception {
        Geometry existingGeom = new WKTReader(new GeometryFactory(new PrecisionModel(), 4326))
                .read("POLYGON ((0 0, 4 0, 4 4, 0 4, 0 0))");
        JurisdictionZone existingZone = JurisdictionZone.builder()
                .zoneId(UUID.randomUUID())
                .code("TNP_WARD")
                .name("Phường Tăng Nhơn Phú")
                .zoneType(ZoneType.AREA)
                .geom(existingGeom)
                .bufferMeters(0)
                .isActive(true)
                .build();

        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));
        when(jurisdictionZoneRepository.findActiveByNormalizedCodes(anyCollection())).thenReturn(List.of(existingZone));

        String csv = HEADER
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((10 10, 14 10, 14 14, 10 14, 10 10))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 2").contains("TNP_WARD");
                });
        verify(jurisdictionZoneRepository, never()).save(any());
        verify(zoneCategoryJurisdictionRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_duplicateActiveZoneCategoryInDb_throwsOverlapDetected")
    void importFromCsv_duplicateActiveZoneCategoryInDb_throwsOverlapDetected() throws Exception {
        Geometry existingGeom = new WKTReader(new GeometryFactory(new PrecisionModel(), 4326))
                .read("POLYGON ((0 0, 4 0, 4 4, 0 4, 0 0))");
        UUID existingZoneId = UUID.randomUUID();
        JurisdictionZone existingZone = JurisdictionZone.builder()
                .zoneId(existingZoneId)
                .code("TNP_WARD")
                .name("Phường Tăng Nhơn Phú")
                .zoneType(ZoneType.AREA)
                .geom(existingGeom)
                .bufferMeters(0)
                .isActive(true)
                .build();

        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));
        when(jurisdictionZoneRepository.findActiveByNormalizedCodes(anyCollection())).thenReturn(List.of(existingZone));
        when(zoneCategoryJurisdictionRepository.existsByZone_ZoneIdAndCategory_CategoryIdAndIsDeletedFalse(
                existingZoneId, catTree.getCategoryId())).thenReturn(true);

        String csv = HEADER
                + "TNP_WARD,Phường Tăng Nhơn Phú,AREA,0,\"POLYGON((0 0, 4 0, 4 4, 0 4, 0 0))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_OVERLAP_DETECTED);
                    assertThat(appEx.getMessage()).contains("Dòng 2").contains("TNP_WARD").contains("Cây xanh");
                });
        verify(zoneCategoryJurisdictionRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_identicalGeometryDifferentPrioritySameCategoryInCsv_throwsOverlapDetected")
    void importFromCsv_identicalGeometryDifferentPrioritySameCategoryInCsv_throwsOverlapDetected() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        // Exact same coordinates under two different zone_codes and different priorities for the same category
        String csv = HEADER
                + "R1,Đường Lê Văn Việt,ROAD,15,\"LINESTRING(0 0, 10 0)\",Cây xanh,CITY,20\n"
                + "R1_DUP,Đường Lê Văn Việt bản 2,ROAD,15,\"LINESTRING(10 0, 0 0)\",Cây xanh,THIRD_PARTY,30\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_OVERLAP_DETECTED);
                    assertThat(appEx.getMessage()).contains("Dòng 3").contains("R1_DUP").contains("R1");
                });
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("getAllZones_withProvinceAndWard_usesSpatialWardFilterAndBatchLoadsMappings")
    void getAllZones_withProvinceAndWard_usesSpatialWardFilterAndBatchLoadsMappings() throws Exception {
        Geometry geom = new WKTReader(new GeometryFactory(new PrecisionModel(), 4326))
                .read("LINESTRING (106.77 10.84, 106.79 10.85)");
        UUID zoneId = UUID.randomUUID();
        JurisdictionZone zone = JurisdictionZone.builder()
                .zoneId(zoneId)
                .code("XLHN")
                .name("Xa lộ Hà Nội")
                .zoneType(ZoneType.ROAD)
                .geom(geom)
                .bufferMeters(30)
                .isActive(true)
                .build();
        ZoneCategoryJurisdiction mapping = ZoneCategoryJurisdiction.builder()
                .id(UUID.randomUUID())
                .zone(zone)
                .category(catLight)
                .managementLevel(ManagementLevel.CITY)
                .priority(20)
                .isActive(true)
                .build();

        PageRequest pageable = PageRequest.of(0, 20);
        when(jurisdictionZoneRepository.findActiveZonesByProvinceAndWard(
                eq("TP. Hồ Chí Minh"), eq("Hồ Chí Minh"),
                eq("Phường Tăng Nhơn Phú"), eq("Tăng Nhơn Phú"),
                any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(zone), pageable, 1));
        when(zoneCategoryJurisdictionRepository.findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(List.of(zoneId)))
                .thenReturn(List.of(mapping));

        Page<JurisdictionZoneResponse> page = service.getAllZones(null, "TP. Hồ Chí Minh", "Phường Tăng Nhơn Phú", pageable);

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getCode()).isEqualTo("XLHN");
        assertThat(page.getContent().get(0).getJurisdictions()).hasSize(1);
        verify(jurisdictionZoneRepository, never()).findAllByIsDeletedFalseOrderByCreatedAtDesc(any());
        verify(zoneCategoryJurisdictionRepository, times(1))
                .findByZone_ZoneIdInAndIsDeletedFalseOrderByPriorityDesc(List.of(zoneId));
    }

    @Test
    @DisplayName("getAllZones_withValidBoundaryId_usesSpatialBoundaryFilter")
    void getAllZones_withValidBoundaryId_usesSpatialBoundaryFilter() {
        PageRequest pageable = PageRequest.of(0, 20);
        when(administrativeBoundaryRepository.existsById(99L)).thenReturn(true);
        when(jurisdictionZoneRepository.findActiveZonesByBoundaryId(eq(99L), any(PageRequest.class)))
                .thenReturn(Page.empty(pageable));

        Page<JurisdictionZoneResponse> page = service.getAllZones(99L, null, null, pageable);

        assertThat(page.getContent()).isEmpty();
        verify(jurisdictionZoneRepository).findActiveZonesByBoundaryId(eq(99L), any(PageRequest.class));
        verify(jurisdictionZoneRepository, never()).findAllByIsDeletedFalseOrderByCreatedAtDesc(any());
    }

    @Test
    @DisplayName("getAllZones_withNonExistentBoundaryId_throwsNotFound")
    void getAllZones_withNonExistentBoundaryId_throwsNotFound() {
        PageRequest pageable = PageRequest.of(0, 20);
        when(administrativeBoundaryRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> service.getAllZones(999L, null, null, pageable))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.ADMINISTRATIVE_BOUNDARY_NOT_FOUND));
        verifyNoInteractions(jurisdictionZoneRepository);
    }

    @Test
    @DisplayName("importFromCsv_coordinatesOutOfWgs84Range_throwsGeometryInvalid")
    void importFromCsv_coordinatesOutOfWgs84Range_throwsGeometryInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        // Swapped lat/lng: Y = 106.78 (> 90)
        String csv = HEADER
                + "Z1,Swapped Coords,AREA,0,\"POLYGON((10.84 106.77, 10.85 106.77, 10.85 106.78, 10.84 106.78, 10.84 106.77))\",Cây xanh,WARD,10\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(csv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_GEOMETRY_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 2").contains("WGS84");
                });
        verify(jurisdictionZoneRepository, never()).acquireImportAdvisoryLock(anyLong());
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("importFromCsv_inconsistentZoneNameOrDescriptionForSameZoneCode_throwsCsvInvalid")
    void importFromCsv_inconsistentZoneNameOrDescriptionForSameZoneCode_throwsCsvInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree, catLight));

        String headerWithDesc = "zone_code,zone_name,zone_type,buffer_meters,wkt,category_name,management_level,priority,description\n";

        // Same zone_code, different zone_name
        String diffNameCsv = headerWithDesc
                + "Z1,Phường A,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Cây xanh,WARD,10,Mô tả 1\n"
                + "Z1,Phường B,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Đèn đường,WARD,10,Mô tả 1\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(diffNameCsv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 3").contains("zone_name");
                });

        // Same zone_code and zone_name, different description
        String diffDescCsv = headerWithDesc
                + "Z1,Phường A,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Cây xanh,WARD,10,Mô tả 1\n"
                + "Z1,Phường A,AREA,0,\"POLYGON((0 0, 2 0, 2 2, 0 2, 0 0))\",Đèn đường,WARD,10,Mô tả 2\n";

        assertThatThrownBy(() -> service.importFromCsv(csvFile(diffDescCsv)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID);
                    assertThat(appEx.getMessage()).contains("Dòng 3").contains("description");
                });
    }

    @Test
    @DisplayName("importFromCsv_exceedingMaxCsvRows_throwsCsvInvalid")
    void importFromCsv_exceedingMaxCsvRows_throwsCsvInvalid() {
        when(categoryRepository.findAllByIsDeletedFalse()).thenReturn(List.of(catTree));

        StringBuilder sb = new StringBuilder(HEADER);
        for (int i = 0; i <= JurisdictionZoneServiceImpl.MAX_CSV_ROWS; i++) {
            double x = (i % 100) * 0.01;
            double y = (i / 100) * 0.01;
            sb.append("Z_").append(i).append(",Zone ").append(i)
                    .append(",ROAD,10,\"LINESTRING(").append(x).append(" ").append(y)
                    .append(", ").append(x + 0.005).append(" ").append(y)
                    .append(")\",Cây xanh,WARD,10\n");
        }

        assertThatThrownBy(() -> service.importFromCsv(csvFile(sb.toString())))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getErrorCode()).isEqualTo(ErrorCode.JURISDICTION_CSV_INVALID);
                    assertThat(appEx.getMessage()).contains(String.valueOf(JurisdictionZoneServiceImpl.MAX_CSV_ROWS));
                });
        verify(jurisdictionZoneRepository, never()).save(any());
    }

    @Test
    @DisplayName("getAllZones_withHcmAndTphcmAliases_normalizesToHoChiMinhViaGeoUtils")
    void getAllZones_withHcmAndTphcmAliases_normalizesToHoChiMinhViaGeoUtils() {
        PageRequest pageable = PageRequest.of(0, 20);
        when(jurisdictionZoneRepository.findActiveZonesByProvinceAndWard(
                eq("HCM"), eq("Hồ Chí Minh"),
                eq("Tăng Nhơn Phú"), eq("Tăng Nhơn Phú"),
                any(PageRequest.class)))
                .thenReturn(Page.empty(pageable));
        when(jurisdictionZoneRepository.findActiveZonesByProvinceAndWard(
                eq("TPHCM"), eq("Hồ Chí Minh"),
                eq("Phường Tăng Nhơn Phú"), eq("Tăng Nhơn Phú"),
                any(PageRequest.class)))
                .thenReturn(Page.empty(pageable));

        service.getAllZones(null, "HCM", "Tăng Nhơn Phú", pageable);
        service.getAllZones(null, "TPHCM", "Phường Tăng Nhơn Phú", pageable);

        verify(jurisdictionZoneRepository).findActiveZonesByProvinceAndWard(
                eq("HCM"), eq("Hồ Chí Minh"), eq("Tăng Nhơn Phú"), eq("Tăng Nhơn Phú"), any(PageRequest.class));
        verify(jurisdictionZoneRepository).findActiveZonesByProvinceAndWard(
                eq("TPHCM"), eq("Hồ Chí Minh"), eq("Phường Tăng Nhơn Phú"), eq("Tăng Nhơn Phú"), any(PageRequest.class));
    }
}

