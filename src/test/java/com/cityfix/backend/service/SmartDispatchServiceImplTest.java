package com.cityfix.backend.service;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import com.cityfix.backend.model.dto.response.SmartDispatchRecommendationResponse;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.Specialty;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.model.enums.ManagementLevel;
import com.cityfix.backend.model.enums.SmartDispatchStrategy;
import com.cityfix.backend.model.enums.TicketStatus;
import com.cityfix.backend.repository.DepartmentRepository;
import com.cityfix.backend.repository.StepRepository;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.repository.projection.SmartDispatchCandidateProjection;
import com.cityfix.backend.service.impl.ManagerDepartmentAccessValidator;
import com.cityfix.backend.service.impl.SmartDispatchServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SmartDispatchServiceImplTest {

    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

    @Mock
    private UserRepository userRepository;

    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    private StepRepository stepRepository;

    @Mock
    private TicketStepRepository ticketStepRepository;

    @Mock
    private ManagerDepartmentAccessValidator managerDepartmentAccessValidator;

    @InjectMocks
    private SmartDispatchServiceImpl smartDispatchService;

    private UUID wardDeptId;
    private UUID thirdPartyDeptId;
    private UUID specialtyId;
    private UUID stepId;

    private Department wardDepartment;
    private Department thirdPartyDepartment;
    private Specialty activeSpecialty;
    private Step stepWithSpecialty;
    private Point ticketPoint;

    private User adminUser;
    private User managerUser;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();

        wardDeptId = UUID.randomUUID();
        thirdPartyDeptId = UUID.randomUUID();
        specialtyId = UUID.randomUUID();
        stepId = UUID.randomUUID();

        wardDepartment = Department.builder()
                .departmentId(wardDeptId)
                .name("UBND Phường Bến Nghé")
                .managementLevel(ManagementLevel.WARD)
                .build();

        thirdPartyDepartment = Department.builder()
                .departmentId(thirdPartyDeptId)
                .name("Tổng Công ty Điện lực TP.HCM")
                .managementLevel(ManagementLevel.THIRD_PARTY)
                .build();

        activeSpecialty = Specialty.builder()
                .specialtyId(specialtyId)
                .name("Cưa cắt cây xanh")
                .isActive(true)
                .build();

        stepWithSpecialty = Step.builder()
                .stepId(stepId)
                .stepName("Cưa cắt thân cây ngã")
                .requiredSpecialty(activeSpecialty)
                .build();

        ticketPoint = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7009, 10.7769));
        ticketPoint.setSRID(4326);

        adminUser = User.builder()
                .userId(UUID.randomUUID())
                .email("admin@cityfix.vn")
                .fullName("Admin")
                .role(new Role(UUID.randomUUID(), "ADMIN"))
                .build();

        managerUser = User.builder()
                .userId(UUID.randomUUID())
                .email("manager@cityfix.vn")
                .fullName("Manager Phường")
                .role(new Role(UUID.randomUUID(), "MANAGER"))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockAuthenticatedEmail(String email) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList())
        );
        SecurityContextHolder.setContext(context);
    }

    private SmartDispatchCandidateProjection candidate(
            UUID userId,
            String fullName,
            boolean isAvailable,
            int activeStepsCount,
            int monthlyCompletedStepsCount,
            int completedTasksCount,
            Double distanceMeters
    ) {
        return new SmartDispatchCandidateProjection() {
            @Override public UUID getUserId() { return userId; }
            @Override public String getFullName() { return fullName; }
            @Override public String getEmail() { return fullName.toLowerCase().replace(" ", "") + "@cityfix.vn"; }
            @Override public Boolean getIsAvailable() { return isAvailable; }
            @Override public Integer getActiveStepsCount() { return activeStepsCount; }
            @Override public Integer getMonthlyCompletedStepsCount() { return monthlyCompletedStepsCount; }
            @Override public Integer getCompletedTasksCount() { return completedTasksCount; }
            @Override public Double getLastLoginLatitude() { return distanceMeters != null ? 10.77 : null; }
            @Override public Double getLastLoginLongitude() { return distanceMeters != null ? 106.70 : null; }
            @Override public Double getDistanceMeters() { return distanceMeters; }
        };
    }

    // ─── THIRD_PARTY Direct Assignment ───────────────────────────────────────

    @Test
    @DisplayName("selectBestStaff_thirdPartyDepartment_returnsSingleRepresentativeDirectlyWithoutScoring")
    void selectBestStaff_thirdPartyDepartment_returnsSingleRepresentativeDirectlyWithoutScoring() {
        User evnStaff = User.builder()
                .userId(UUID.randomUUID())
                .email("evn@cityfix.vn")
                .fullName("Đầu mối Điện lực")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .isAvailable(false) // THIRD_PARTY bỏ qua is_available
                .build();

        when(userRepository.findRepresentativeStaffByDepartmentId(thirdPartyDeptId))
                .thenReturn(Optional.of(evnStaff));

        Optional<User> result = smartDispatchService.selectBestStaff(thirdPartyDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(evnStaff);
        verify(userRepository).findRepresentativeStaffByDepartmentId(thirdPartyDeptId);
        verify(userRepository, never()).findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        );
    }

    @Test
    @DisplayName("selectBestStaff_thirdPartyDepartmentWithoutActiveStaff_returnsEmpty")
    void selectBestStaff_thirdPartyDepartmentWithoutActiveStaff_returnsEmpty() {
        when(userRepository.findRepresentativeStaffByDepartmentId(thirdPartyDeptId))
                .thenReturn(Optional.empty());

        Optional<User> result = smartDispatchService.selectBestStaff(thirdPartyDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).isEmpty();
        verify(userRepository, never()).findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        );
    }

    // ─── WARD / CITY 3-Tier Scoring & Filters ────────────────────────────────

    @Test
    @DisplayName("selectBestStaff_wardWithActiveSpecialty_passesSpecialtyLocationAndCurrentMonthWindow")
    void selectBestStaff_wardWithActiveSpecialty_passesSpecialtyLocationAndCurrentMonthWindow() {
        UUID winnerId = UUID.randomUUID();
        User winner = User.builder().userId(winnerId).fullName("Đội Cây Xanh 1").build();

        when(userRepository.findSmartDispatchCandidates(
                eq(wardDeptId), eq(true), eq(specialtyId), eq(false), anyCollection(),
                eq(true), eq(10.7769), eq(106.7009), any(LocalDateTime.class), any(LocalDateTime.class), eq(1)
        )).thenReturn(List.of(candidate(winnerId, "Đội Cây Xanh 1", true, 0, 2, 15, 250.0)));
        when(userRepository.findByUserIdAndIsDeletedFalse(winnerId)).thenReturn(Optional.of(winner));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(winner);

        ArgumentCaptor<LocalDateTime> monthStartCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> nextMonthStartCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(userRepository).findSmartDispatchCandidates(
                eq(wardDeptId), eq(true), eq(specialtyId), eq(false), anyCollection(),
                eq(true), eq(10.7769), eq(106.7009), monthStartCaptor.capture(), nextMonthStartCaptor.capture(), eq(1)
        );
        YearMonth currentMonth = YearMonth.now();
        assertThat(monthStartCaptor.getValue()).isEqualTo(currentMonth.atDay(1).atStartOfDay());
        assertThat(nextMonthStartCaptor.getValue()).isEqualTo(currentMonth.plusMonths(1).atDay(1).atStartOfDay());
    }

    @Test
    @DisplayName("selectBestStaff_stepWithoutSpecialtyOrInactiveSpecialty_disablesSpecialtyFilter")
    void selectBestStaff_stepWithoutSpecialtyOrInactiveSpecialty_disablesSpecialtyFilter() {
        Specialty inactiveSpecialty = Specialty.builder()
                .specialtyId(UUID.randomUUID())
                .name("Chuyên môn cũ")
                .isActive(false)
                .build();
        Step stepWithInactiveSpecialty = Step.builder()
                .stepId(UUID.randomUUID())
                .stepName("Khảo sát hiện trường")
                .requiredSpecialty(inactiveSpecialty)
                .build();

        UUID staffId = UUID.randomUUID();
        User staff = User.builder().userId(staffId).fullName("Đội Tổng Hợp").build();

        when(userRepository.findSmartDispatchCandidates(
                eq(wardDeptId), eq(false), any(UUID.class), eq(false), anyCollection(),
                eq(true), eq(10.7769), eq(106.7009), any(), any(), eq(1)
        )).thenReturn(List.of(candidate(staffId, "Đội Tổng Hợp", true, 0, 0, 0, 120.0)));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staff));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithInactiveSpecialty, ticketPoint);

        assertThat(result).contains(staff);
        verify(userRepository).findSmartDispatchCandidates(
                eq(wardDeptId), eq(false), any(UUID.class), eq(false), anyCollection(),
                eq(true), eq(10.7769), eq(106.7009), any(), any(), eq(1)
        );
    }

    @Test
    @DisplayName("selectBestStaff_tier1Filter_excludesUnavailableCandidates")
    void selectBestStaff_tier1Filter_excludesUnavailableCandidates() {
        UUID busyId = UUID.randomUUID();
        UUID freeId = UUID.randomUUID();
        User freeStaff = User.builder().userId(freeId).fullName("Đội Rảnh").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(List.of(
                candidate(busyId, "Đội Bận Gần Hơn", false, 0, 0, 0, 50.0),
                candidate(freeId, "Đội Rảnh Xa Hơn", true, 0, 2, 10, 800.0)
        ));
        when(userRepository.findByUserIdAndIsDeletedFalse(freeId)).thenReturn(Optional.of(freeStaff));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(freeStaff);
    }

    @Test
    @DisplayName("selectBestStaff_tier2Workload_prefersFewerActiveStepsThenFewerMonthlyCompletedStepsOverCloserDistance")
    void selectBestStaff_tier2Workload_prefersFewerActiveStepsThenFewerMonthlyCompletedStepsOverCloserDistance() {
        UUID hasActiveStepId = UUID.randomUUID();
        UUID highMonthlyId = UUID.randomUUID();
        UUID lowMonthlyOldTimerId = UUID.randomUUID();

        User winner = User.builder().userId(lowMonthlyOldTimerId).fullName("Đội Ít Việc Tháng Này").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(List.of(
                // Gần nhất (50m) nhưng đang còn 1 bước mở -> thua
                candidate(hasActiveStepId, "Đội Đang Kẹt Việc", true, 1, 0, 0, 50.0),
                // 0 bước mở, gần hơn (100m), all-time ít hơn (5) nhưng tháng này đã làm 4 bước -> thua
                candidate(highMonthlyId, "Đội Nhiều Việc Tháng Này", true, 0, 4, 5, 100.0),
                // 0 bước mở, tháng này mới làm 1 bước (dù all-time = 100 và xa hơn 900m) -> THẮNG theo Phương án A
                candidate(lowMonthlyOldTimerId, "Đội Ít Việc Tháng Này", true, 0, 1, 100, 900.0)
        ));
        when(userRepository.findByUserIdAndIsDeletedFalse(lowMonthlyOldTimerId)).thenReturn(Optional.of(winner));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(winner);
    }

    @Test
    @DisplayName("selectBestStaff_tier3DistanceTieBreaker_prefersClosestStaffAndPlacesNullDistanceLast")
    void selectBestStaff_tier3DistanceTieBreaker_prefersClosestStaffAndPlacesNullDistanceLast() {
        UUID noLocationId = UUID.randomUUID();
        UUID farStaffId = UUID.randomUUID();
        UUID nearStaffId = UUID.randomUUID();

        User nearStaff = User.builder().userId(nearStaffId).fullName("Đội Gần Nhất").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(List.of(
                candidate(noLocationId, "Đội Chưa Có GPS", true, 0, 2, 10, null),
                candidate(farStaffId, "Đội Cách 1200m", true, 0, 2, 5, 1200.0),
                candidate(nearStaffId, "Đội Cách 180m", true, 0, 2, 20, 180.0)
        ));
        when(userRepository.findByUserIdAndIsDeletedFalse(nearStaffId)).thenReturn(Optional.of(nearStaff));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(nearStaff);
    }

    @Test
    @DisplayName("selectBestStaff_nullTicketLocation_disablesDistanceFilterAndSelectsByWorkload")
    void selectBestStaff_nullTicketLocation_disablesDistanceFilterAndSelectsByWorkload() {
        UUID staffId = UUID.randomUUID();
        User staff = User.builder().userId(staffId).fullName("Đội 1").build();

        when(userRepository.findSmartDispatchCandidates(
                eq(wardDeptId), eq(true), eq(specialtyId), eq(false), anyCollection(),
                eq(false), eq(0.0), eq(0.0), any(), any(), eq(1)
        )).thenReturn(List.of(candidate(staffId, "Đội 1", true, 0, 1, 3, null)));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staff));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, null);

        assertThat(result).contains(staff);
    }

    @Test
    @DisplayName("selectBestStaff_withExcludedStaffIds_passesExcludedFilterAndExcludesThem")
    void selectBestStaff_withExcludedStaffIds_passesExcludedFilterAndExcludesThem() {
        UUID excludedId = UUID.randomUUID();
        UUID secondStaffId = UUID.randomUUID();
        User secondStaff = User.builder().userId(secondStaffId).fullName("Đội 2").build();

        when(userRepository.findSmartDispatchCandidates(
                eq(wardDeptId), eq(true), eq(specialtyId), eq(true), eq(Set.of(excludedId)),
                eq(true), eq(10.7769), eq(106.7009), any(), any(), eq(1)
        )).thenReturn(List.of(
                candidate(excludedId, "Đội 1 Bị Loại", true, 0, 0, 0, 50.0),
                candidate(secondStaffId, "Đội 2", true, 0, 1, 5, 300.0)
        ));
        when(userRepository.findByUserIdAndIsDeletedFalse(secondStaffId)).thenReturn(Optional.of(secondStaff));

        Optional<User> result = smartDispatchService.selectBestStaff(
                wardDepartment, stepWithSpecialty, ticketPoint, List.of(excludedId)
        );

        assertThat(result).contains(secondStaff);
    }

    @Test
    @DisplayName("selectBestStaff_noMatchingCandidateOrDeletedDepartment_returnsEmpty")
    void selectBestStaff_noMatchingCandidateOrDeletedDepartment_returnsEmpty() {
        Department deletedDept = Department.builder().departmentId(UUID.randomUUID()).name("Đã xóa").build();
        deletedDept.setDeleted(true);

        assertThat(smartDispatchService.selectBestStaff(null, stepWithSpecialty, ticketPoint)).isEmpty();
        assertThat(smartDispatchService.selectBestStaff(deletedDept, stepWithSpecialty, ticketPoint)).isEmpty();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(Collections.emptyList());

        assertThat(smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint)).isEmpty();
    }

    // ─── recommendStaff API Service Logic ────────────────────────────────────

    @Test
    @DisplayName("recommendStaff_asAdminForCityDepartment_returnsRankedCandidatesWithCorrectOrder")
    void recommendStaff_asAdminForCityDepartment_returnsRankedCandidatesWithCorrectOrder() {
        Department cityDept = Department.builder()
                .departmentId(wardDeptId)
                .name("Công ty Cây xanh TP")
                .managementLevel(ManagementLevel.CITY)
                .build();

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID id3 = UUID.randomUUID();

        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(wardDeptId)).thenReturn(Optional.of(cityDept));
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(stepWithSpecialty));
        when(userRepository.findSmartDispatchCandidates(
                eq(wardDeptId), eq(true), eq(specialtyId), eq(false), anyCollection(),
                eq(true), eq(10.7769), eq(106.7009), any(), any(), eq(5)
        )).thenReturn(List.of(
                candidate(id3, "Đội 3", true, 0, 3, 20, 100.0),
                candidate(id2, "Đội 2", true, 0, 1, 10, 500.0),
                candidate(id1, "Đội 1", true, 0, 1, 50, 150.0)
        ));

        SmartDispatchRecommendationResponse res = smartDispatchService.recommendStaff(
                wardDeptId, stepId, 10.7769, 106.7009, null, null
        );

        assertThat(res.isMatched()).isTrue();
        assertThat(res.getDispatchStrategy()).isEqualTo(SmartDispatchStrategy.SMART_SCORING_3_TIER);
        assertThat(res.getWorkloadMonth()).isEqualTo(YearMonth.now().toString());
        assertThat(res.getSelectedCandidate()).isNotNull();
        assertThat(res.getSelectedCandidate().getUserId()).isEqualTo(id1);
        assertThat(res.getCandidates()).hasSize(3);
        assertThat(res.getCandidates())
                .extracting(SmartDispatchRecommendationResponse.SmartDispatchCandidateResponse::getUserId)
                .containsExactly(id1, id2, id3);
        assertThat(res.getCandidates())
                .extracting(SmartDispatchRecommendationResponse.SmartDispatchCandidateResponse::getRank)
                .containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("recommendStaff_asAdminForThirdParty_returnsDirectRepresentativeWithMetrics")
    void recommendStaff_asAdminForThirdParty_returnsDirectRepresentativeWithMetrics() {
        UUID evnId = UUID.randomUUID();
        Point evnPoint = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7009, 10.7769));
        evnPoint.setSRID(4326);
        User evnStaff = User.builder()
                .userId(evnId)
                .email("evn@cityfix.vn")
                .fullName("Đầu mối Điện lực")
                .isAvailable(false)
                .completedTasksCount(42)
                .lastLoginLocation(evnPoint)
                .build();

        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(thirdPartyDeptId))
                .thenReturn(Optional.of(thirdPartyDepartment));
        when(userRepository.findRepresentativeStaffByDepartmentId(thirdPartyDeptId))
                .thenReturn(Optional.of(evnStaff));
        when(ticketStepRepository.countActiveStepsByAssignee(
                eq(evnId),
                eq(List.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_PROGRESS)),
                eq(List.of(TicketStatus.CANCELLED, TicketStatus.REJECTED, TicketStatus.COMPLETED))
        )).thenReturn(2L);
        when(ticketStepRepository.countCompletedStepsInRange(
                eq(evnId),
                eq(List.of(AssignmentStatus.RESOLVED, AssignmentStatus.COMPLETED)),
                any(), any()
        )).thenReturn(7L);

        SmartDispatchRecommendationResponse res = smartDispatchService.recommendStaff(
                thirdPartyDeptId, null, 10.7769, 106.7009, null, 5
        );

        assertThat(res.isMatched()).isTrue();
        assertThat(res.getDispatchStrategy()).isEqualTo(SmartDispatchStrategy.THIRD_PARTY_DIRECT);
        assertThat(res.getSelectedCandidate()).isNotNull();
        assertThat(res.getSelectedCandidate().getUserId()).isEqualTo(evnId);
        assertThat(res.getSelectedCandidate().getActiveStepsCount()).isEqualTo(2);
        assertThat(res.getSelectedCandidate().getMonthlyCompletedStepsCount()).isEqualTo(7);
        assertThat(res.getSelectedCandidate().getCompletedTasksCount()).isEqualTo(42);
        assertThat(res.getSelectedCandidate().getDistanceMeters()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("recommendStaff_asManagerDifferentDepartment_throwsForbidden")
    void recommendStaff_asManagerDifferentDepartment_throwsForbidden() {
        mockAuthenticatedEmail(managerUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(managerUser.getEmail())).thenReturn(Optional.of(managerUser));
        when(managerDepartmentAccessValidator.requireManagedDepartmentIds(managerUser))
                .thenReturn(Set.of(UUID.randomUUID()));

        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, null, null, null, null, 5))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    @DisplayName("recommendStaff_invalidCoordinatesOrLimit_throwsInvalidRequest")
    void recommendStaff_invalidCoordinatesOrLimit_throwsInvalidRequest() {
        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, null, 10.77, null, null, 5))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, null, 95.0, 106.7, null, 5))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, null, null, null, null, 0))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("recommendStaff_missingDepartmentOrStep_throwsNotFound")
    void recommendStaff_missingDepartmentOrStep_throwsNotFound() {
        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(wardDeptId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, null, null, null, null, 5))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DEPARTMENT_NOT_FOUND);

        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(wardDeptId)).thenReturn(Optional.of(wardDepartment));
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> smartDispatchService.recommendStaff(wardDeptId, stepId, null, null, null, 5))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.STEP_NOT_FOUND);
    }

    // ─── PostGIS Native SQL Contract Verification ────────────────────────────

    @Test
    @DisplayName("userRepositorySmartDispatchQuery_containsRequiredPostgisFiltersAnd3TierOrdering")
    void userRepositorySmartDispatchQuery_containsRequiredPostgisFiltersAnd3TierOrdering() throws Exception {
        Method method = UserRepository.class.getMethod(
                "findSmartDispatchCandidates",
                UUID.class, boolean.class, UUID.class,
                boolean.class, Collection.class,
                boolean.class, double.class, double.class,
                LocalDateTime.class, LocalDateTime.class, int.class
        );
        Query query = method.getAnnotation(Query.class);

        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();
        assertThat(query.value())
                .contains("up.is_available = true")
                .contains("user_department")
                .contains("staff_specialty")
                .contains("monthly_completed_steps_count")
                .contains("active_steps_count")
                .contains("ST_Distance(")
                .contains("::geography")
                .contains("ST_SetSRID(ST_MakePoint(:ticketLng, :ticketLat), 4326)::geography")
                .contains("ASC NULLS LAST");
    }

    // ─── Queue Wait Fallback (Normal Ticket: isLifeThreatening = false) ─────

    @Test
    @DisplayName("selectBestStaff_allBusyNormal_prefersFewestQueuedTicketsFirst")
    void selectBestStaff_allBusyNormal_prefersFewestQueuedTicketsFirst() {
        UUID staffAId = UUID.randomUUID();
        UUID staffBId = UUID.randomUUID();
        User staffA = User.builder().userId(staffAId).fullName("Đội A (0 hàng chờ)").build();
        User staffB = User.builder().userId(staffBId).fullName("Đội B (1 hàng chờ)").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(Collections.emptyList());

        when(userRepository.findBusySmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any()
        )).thenReturn(List.of(
                candidate(staffBId, "Đội B", false, 2, 0, 0, 50.0),
                candidate(staffAId, "Đội A", false, 1, 5, 10, 5000.0)
        ));

        LocalDateTime now = LocalDateTime.now();
        Ticket tA1 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).build();
        Ticket tB1 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).build();
        Ticket tB2 = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(false).build();

        TicketStep tsA1 = TicketStep.builder().id(UUID.randomUUID()).ticket(tA1).assignee(staffA)
                .status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(5)).step(Step.builder().duration(5).build()).build();
        TicketStep tsB1 = TicketStep.builder().id(UUID.randomUUID()).ticket(tB1).assignee(staffB)
                .status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).step(Step.builder().duration(1).build()).build();
        TicketStep tsB2 = TicketStep.builder().id(UUID.randomUUID()).ticket(tB2).assignee(staffB)
                .status(AssignmentStatus.ASSIGNED).queuedAt(now.minusMinutes(5)).step(Step.builder().duration(1).build()).build();

        when(ticketStepRepository.findActiveStepsByAssigneeIds(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(tsA1, tsB1, tsB2));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffAId)).thenReturn(Optional.of(staffA));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(staffA);
    }

    @Test
    @DisplayName("selectBestStaff_allBusyNormalZeroQueue_comparesInProgressDeadlinePlusOtherStepSla")
    void selectBestStaff_allBusyNormalZeroQueue_comparesInProgressDeadlinePlusOtherStepSla() {
        UUID staffAId = UUID.randomUUID();
        UUID staffBId = UUID.randomUUID();
        User staffA = User.builder().userId(staffAId).fullName("Đội A").build();
        User staffB = User.builder().userId(staffBId).fullName("Đội B").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(Collections.emptyList());

        when(userRepository.findBusySmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any()
        )).thenReturn(List.of(
                candidate(staffAId, "Đội A", false, 2, 0, 0, 100.0),
                candidate(staffBId, "Đội B", false, 1, 5, 10, 800.0)
        ));

        LocalDateTime now = LocalDateTime.now();
        // Staff A: 1 ticket IN_PROGRESS -> step1 còn 1h + step2 cùng ticket (SLA 4h) = 5h
        Ticket tA = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).build();
        TicketStep tsA1 = TicketStep.builder().id(UUID.randomUUID()).ticket(tA).assignee(staffA)
                .status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).step(Step.builder().duration(2).build()).build();
        TicketStep tsA2 = TicketStep.builder().id(UUID.randomUUID()).ticket(tA).assignee(staffA)
                .status(AssignmentStatus.ASSIGNED).step(Step.builder().duration(4).build()).build();

        // Staff B: 1 ticket IN_PROGRESS -> step1 còn 3h (không có step phụ) = 3h -> THẮNG
        Ticket tB = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).build();
        TicketStep tsB1 = TicketStep.builder().id(UUID.randomUUID()).ticket(tB).assignee(staffB)
                .status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(3)).step(Step.builder().duration(3).build()).build();

        when(ticketStepRepository.findActiveStepsByAssigneeIds(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(tsA1, tsA2, tsB1));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffBId)).thenReturn(Optional.of(staffB));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(staffB);
    }

    @Test
    @DisplayName("selectBestStaff_allBusyNormalPositiveQueueTied_comparesInProgressPlusQueuedThenTailTicketLocation")
    void selectBestStaff_allBusyNormalPositiveQueueTied_comparesInProgressPlusQueuedThenTailTicketLocation() {
        UUID staffFarId = UUID.randomUUID();
        UUID staffNearId = UUID.randomUUID();
        User staffFar = User.builder().userId(staffFarId).fullName("Đội Xa Cuối Hàng Chờ").build();
        User staffNear = User.builder().userId(staffNearId).fullName("Đội Gần Cuối Hàng Chờ").build();

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(Collections.emptyList());

        when(userRepository.findBusySmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any()
        )).thenReturn(List.of(
                candidate(staffFarId, "Đội Xa", false, 2, 0, 0, 10.0),
                candidate(staffNearId, "Đội Gần", false, 2, 99, 99, 9000.0)
        ));

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime sameDeadline = now.plusHours(2);
        Point nearPoint = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7010, 10.7770)); // ~15m từ ticketPoint
        Point farPoint = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7500, 10.8200));  // ~7km từ ticketPoint

        // Cả 2 Staff đều có: 1 ticket IN_PROGRESS (còn 2h) + 1 ticket hàng chờ (SLA 3h) -> tổng đều 5h
        Ticket ipFar = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).location(nearPoint).build();
        Ticket qFar = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).location(farPoint).build();

        Ticket ipNear = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).location(farPoint).build();
        Ticket qNear = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).location(nearPoint).build();

        TicketStep sFarIp = TicketStep.builder().id(UUID.randomUUID()).ticket(ipFar).assignee(staffFar)
                .status(AssignmentStatus.IN_PROGRESS).deadline(sameDeadline).step(Step.builder().duration(2).build()).build();
        TicketStep sFarQ = TicketStep.builder().id(UUID.randomUUID()).ticket(qFar).assignee(staffFar)
                .status(AssignmentStatus.ASSIGNED).queuedAt(now.minusMinutes(10)).step(Step.builder().duration(3).build()).build();

        TicketStep sNearIp = TicketStep.builder().id(UUID.randomUUID()).ticket(ipNear).assignee(staffNear)
                .status(AssignmentStatus.IN_PROGRESS).deadline(sameDeadline).step(Step.builder().duration(2).build()).build();
        TicketStep sNearQ = TicketStep.builder().id(UUID.randomUUID()).ticket(qNear).assignee(staffNear)
                .status(AssignmentStatus.ASSIGNED).queuedAt(now.minusMinutes(10)).step(Step.builder().duration(3).build()).build();

        when(ticketStepRepository.findActiveStepsByAssigneeIds(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(sFarIp, sFarQ, sNearIp, sNearQ));
        when(userRepository.findByUserIdAndIsDeletedFalse(staffNearId)).thenReturn(Optional.of(staffNear));

        Optional<User> result = smartDispatchService.selectBestStaff(wardDepartment, stepWithSpecialty, ticketPoint);

        assertThat(result).contains(staffNear);
    }

    // ─── SOS Queue Wait Fallback (isLifeThreatening = true) ──────────────────

    @Test
    @DisplayName("recommendStaff_allBusySos_ranksBySosCountThenInProgressCountThenNearestInProgressLocation")
    void recommendStaff_allBusySos_ranksBySosCountThenInProgressCountThenNearestInProgressLocation() {
        UUID staffManySosId = UUID.randomUUID();
        UUID staffManyIpId = UUID.randomUUID();
        UUID staffFarIpId = UUID.randomUUID();
        UUID staffBestId = UUID.randomUUID();

        User staffManySos = User.builder().userId(staffManySosId).fullName("Đội 1 SOS").build();
        User staffManyIp = User.builder().userId(staffManyIpId).fullName("Đội 2 IN_PROGRESS").build();
        User staffFarIp = User.builder().userId(staffFarIpId).fullName("Đội 1 IN_PROGRESS Xa").build();
        User staffBest = User.builder().userId(staffBestId).fullName("Đội 1 IN_PROGRESS Gần").build();

        mockAuthenticatedEmail(adminUser.getEmail());
        when(userRepository.findByEmailAndIsDeletedFalse(adminUser.getEmail())).thenReturn(Optional.of(adminUser));
        when(departmentRepository.findByDepartmentIdAndIsDeletedFalse(wardDeptId)).thenReturn(Optional.of(wardDepartment));
        when(stepRepository.findByStepIdAndIsDeletedFalse(stepId)).thenReturn(Optional.of(stepWithSpecialty));

        when(userRepository.findSmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any(), anyInt()
        )).thenReturn(Collections.emptyList());

        when(userRepository.findBusySmartDispatchCandidates(
                any(), anyBoolean(), any(), anyBoolean(), anyCollection(),
                anyBoolean(), anyDouble(), anyDouble(), any(), any()
        )).thenReturn(List.of(
                candidate(staffManySosId, "Đội 1 SOS", false, 1, 0, 0, 10.0),
                candidate(staffManyIpId, "Đội 2 IN_PROGRESS", false, 2, 0, 0, 20.0),
                candidate(staffFarIpId, "Đội 1 IN_PROGRESS Xa", false, 1, 0, 0, 30.0),
                candidate(staffBestId, "Đội 1 IN_PROGRESS Gần", false, 1, 0, 0, 5000.0)
        ));

        LocalDateTime now = LocalDateTime.now();
        Point veryNear = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7010, 10.7770));
        Point far = GEOMETRY_FACTORY.createPoint(new Coordinate(106.7600, 10.8300));

        // staffManySos: 1 SOS trong hàng chờ + 1 normal IN_PROGRESS (rất gần nhưng có 1 SOS -> xếp cuối)
        Ticket sosQueued = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.ASSIGNED).isLifeThreatening(true).location(veryNear).build();
        Ticket normalNear = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).location(veryNear).build();
        TicketStep s1a = TicketStep.builder().id(UUID.randomUUID()).ticket(normalNear).assignee(staffManySos).status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).build();
        TicketStep s1b = TicketStep.builder().id(UUID.randomUUID()).ticket(sosQueued).assignee(staffManySos).status(AssignmentStatus.ASSIGNED).queuedAt(now).build();

        // staffManyIp: 0 SOS nhưng 2 ticket IN_PROGRESS (rất gần -> xếp #3)
        Ticket ip2a = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).location(veryNear).build();
        Ticket ip2b = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).location(veryNear).build();
        TicketStep s2a = TicketStep.builder().id(UUID.randomUUID()).ticket(ip2a).assignee(staffManyIp).status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).build();
        TicketStep s2b = TicketStep.builder().id(UUID.randomUUID()).ticket(ip2b).assignee(staffManyIp).status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).build();

        // staffFarIp: 0 SOS, 1 ticket IN_PROGRESS ở xa -> xếp #2
        Ticket ipFar = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).location(far).build();
        TicketStep s3 = TicketStep.builder().id(UUID.randomUUID()).ticket(ipFar).assignee(staffFarIp).status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(1)).build();

        // staffBest: 0 SOS, 1 ticket IN_PROGRESS ở rất gần -> xếp #1
        Ticket ipBest = Ticket.builder().ticketId(UUID.randomUUID()).status(TicketStatus.IN_PROGRESS).isLifeThreatening(false).location(veryNear).build();
        TicketStep s4 = TicketStep.builder().id(UUID.randomUUID()).ticket(ipBest).assignee(staffBest).status(AssignmentStatus.IN_PROGRESS).deadline(now.plusHours(4)).build();

        when(ticketStepRepository.findActiveStepsByAssigneeIds(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(s1a, s1b, s2a, s2b, s3, s4));

        SmartDispatchRecommendationResponse res = smartDispatchService.recommendStaff(
                wardDeptId, stepId, 10.7769, 106.7009, null, 5, true
        );

        assertThat(res.isMatched()).isTrue();
        assertThat(res.getIsLifeThreatening()).isTrue();
        assertThat(res.getDispatchStrategy()).isEqualTo(SmartDispatchStrategy.SOS_QUEUE_WAIT_FALLBACK);
        assertThat(res.getSelectedCandidate()).isNotNull();
        assertThat(res.getSelectedCandidate().getUserId()).isEqualTo(staffBestId);
        assertThat(res.getSelectedCandidate().getActiveSosTicketsCount()).isEqualTo(0);
        assertThat(res.getSelectedCandidate().getInProgressTicketsCount()).isEqualTo(1);
        assertThat(res.getSelectedCandidate().getReferenceTicketId()).isEqualTo(ipBest.getTicketId());
        assertThat(res.getSelectedCandidate().getWillQueueOnAssign()).isTrue();
        assertThat(res.getCandidates())
                .extracting(SmartDispatchRecommendationResponse.SmartDispatchCandidateResponse::getUserId)
                .containsExactly(staffBestId, staffFarIpId, staffManyIpId, staffManySosId);
    }

    @Test
    @DisplayName("userRepositoryBusySmartDispatchQuery_filtersUnavailableWithActiveStepsOnly")
    void userRepositoryBusySmartDispatchQuery_filtersUnavailableWithActiveStepsOnly() throws Exception {
        Method method = UserRepository.class.getMethod(
                "findBusySmartDispatchCandidates",
                UUID.class, boolean.class, UUID.class,
                boolean.class, Collection.class,
                boolean.class, double.class, double.class,
                LocalDateTime.class, LocalDateTime.class
        );
        Query query = method.getAnnotation(Query.class);

        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();
        assertThat(query.value())
                .contains("up.is_available = false")
                .contains("COALESCE(staff_load.active_steps_count, 0) > 0")
                .contains("user_department")
                .contains("staff_specialty");
    }
}
