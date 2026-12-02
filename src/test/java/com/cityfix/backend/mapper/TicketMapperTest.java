package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.response.TicketResponse;
import com.cityfix.backend.model.entity.Category;
import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.Ticket;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.TicketSubCategory;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketMapperTest {

    @Mock
    private TicketStepMapper ticketStepMapper;

    @Mock
    private SubCategoryMapper subCategoryMapper;

    @InjectMocks
    private TicketMapperImpl ticketMapper;

    private User reporter;
    private Ticket ticket;

    @BeforeEach
    void setUp() {
        reporter = new User();
        reporter.setUserId(UUID.randomUUID());
        reporter.setEmail("citizen@cityfix.com");
        reporter.setFullName("Nguyen Van A");
        reporter.setPhoneNumber("0987654321");

        ticket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .user(reporter)
                .isAnonymous(true)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("toTicketResponse_anonymousTicket_adminUser_preservesCreatedBy")
    void toTicketResponse_anonymousTicket_adminUser_preservesCreatedBy() {
        User adminUser = new User();
        adminUser.setUserId(UUID.randomUUID());
        adminUser.setRole(new Role(UUID.randomUUID(), "ADMIN"));

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                adminUser, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContext securityContext = mock(SecurityContext.class);
        when(securityContext.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(securityContext);

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCreatedBy()).isEqualTo(reporter.getUserId());
        assertThat(response.getCreatorFullName()).isEqualTo("Nguyen Van A");
        assertThat(response.getCreatorPhoneNumber()).isEqualTo("0987654321");
        assertThat(response.getIsAnonymous()).isTrue();
    }

    @Test
    @DisplayName("toTicketResponse_anonymousTicket_residentUser_masksCreatedBy")
    void toTicketResponse_anonymousTicket_residentUser_masksCreatedBy() {
        User residentUser = new User();
        residentUser.setUserId(UUID.randomUUID());
        residentUser.setRole(new Role(UUID.randomUUID(), "RESIDENT"));

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                residentUser, null, List.of(new SimpleGrantedAuthority("ROLE_RESIDENT")));
        SecurityContext securityContext = mock(SecurityContext.class);
        when(securityContext.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(securityContext);

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCreatedBy()).isNull();
        assertThat(response.getCreatorFullName()).isNull();
        assertThat(response.getCreatorPhoneNumber()).isNull();
        assertThat(response.getIsAnonymous()).isTrue();
    }

    @Test
    @DisplayName("toTicketResponse_anonymousTicket_unauthenticated_masksCreatedBy")
    void toTicketResponse_anonymousTicket_unauthenticated_masksCreatedBy() {
        SecurityContextHolder.clearContext();

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCreatedBy()).isNull();
        assertThat(response.getCreatorFullName()).isNull();
        assertThat(response.getCreatorPhoneNumber()).isNull();
        assertThat(response.getIsAnonymous()).isTrue();
    }

    @Test
    @DisplayName("toTicketResponse_anonymousTicket_anonymousAuthenticationToken_masksCreatedBy")
    void toTicketResponse_anonymousTicket_anonymousAuthenticationToken_masksCreatedBy() {
        AnonymousAuthenticationToken anonAuth = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        SecurityContext securityContext = mock(SecurityContext.class);
        when(securityContext.getAuthentication()).thenReturn(anonAuth);
        SecurityContextHolder.setContext(securityContext);

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCreatedBy()).isNull();
        assertThat(response.getCreatorFullName()).isNull();
        assertThat(response.getCreatorPhoneNumber()).isNull();
        assertThat(response.getIsAnonymous()).isTrue();
    }

    @Test
    @DisplayName("toTicketResponse_nonAnonymousTicket_residentUser_preservesCreatedBy")
    void toTicketResponse_nonAnonymousTicket_residentUser_preservesCreatedBy() {
        ticket.setIsAnonymous(false);

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCreatedBy()).isEqualTo(reporter.getUserId());
        assertThat(response.getCreatorFullName()).isEqualTo("Nguyen Van A");
        assertThat(response.getCreatorPhoneNumber()).isEqualTo("0987654321");
        assertThat(response.getIsAnonymous()).isFalse();
    }

    @Test
    @DisplayName("toTicketResponse_withActiveStep_mapsDepartmentFromStep")
    void toTicketResponse_withActiveStep_mapsDepartmentFromStep() {
        Department department = Department.builder()
                .departmentId(UUID.randomUUID())
                .name("Phòng Quản lý Đô thị")
                .build();

        User staff = User.builder()
                .userId(UUID.randomUUID())
                .department(department)
                .build();

        TicketStep step = TicketStep.builder()
                .id(UUID.randomUUID())
                .assignee(staff)
                .status(AssignmentStatus.IN_PROGRESS)
                .isDeleted(false)
                .build();

        ticket.setSteps(List.of(step));

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getDepartmentId()).isEqualTo(department.getDepartmentId());
        assertThat(response.getDepartmentName()).isEqualTo("Phòng Quản lý Đô thị");
        assertThat(response.getAssigneeId()).isEqualTo(staff.getUserId());
    }

    @Test
    @DisplayName("toTicketResponse_noSteps_departmentIsNullInPureMapper")
    void toTicketResponse_noSteps_departmentIsNullInPureMapper() {
        ticket.setSteps(Collections.emptyList());

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getDepartmentId()).isNull();
        assertThat(response.getDepartmentName()).isNull();
        assertThat(response.getAssigneeId()).isNull();
        assertThat(response.getAssigneeName()).isNull();
    }

    @Test
    @DisplayName("toTicketResponse_withMultipleSubCategories_mapsCategoriesList")
    void toTicketResponse_withMultipleSubCategories_mapsCategoriesList() {
        Category cat1 = Category.builder().categoryId(UUID.randomUUID()).name("Hạ tầng").build();
        Category cat2 = Category.builder().categoryId(UUID.randomUUID()).name("Môi trường").build();

        SubCategory sub1 = SubCategory.builder().subCategoryId(UUID.randomUUID()).category(cat1).name("Ổ gà").build();
        SubCategory sub2 = SubCategory.builder().subCategoryId(UUID.randomUUID()).category(cat1).name("Cống nghẹt").build();
        SubCategory sub3 = SubCategory.builder().subCategoryId(UUID.randomUUID()).category(cat2).name("Rác thải").build();

        TicketSubCategory tsc1 = TicketSubCategory.builder().subCategory(sub1).build();
        TicketSubCategory tsc2 = TicketSubCategory.builder().subCategory(sub2).build();
        TicketSubCategory tsc3 = TicketSubCategory.builder().subCategory(sub3).build();

        ticket.setSubCategories(List.of(tsc1, tsc2, tsc3));

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getCategories()).hasSize(2);
        assertThat(response.getCategories().get(0).getCategoryId()).isEqualTo(cat1.getCategoryId());
        assertThat(response.getCategories().get(0).getCategoryName()).isEqualTo("Hạ tầng");
        assertThat(response.getCategories().get(1).getCategoryId()).isEqualTo(cat2.getCategoryId());
        assertThat(response.getCategories().get(1).getCategoryName()).isEqualTo("Môi trường");
    }

    @Test
    @DisplayName("toTicketResponse_mapsDeadline")
    void toTicketResponse_mapsDeadline() {
        java.time.LocalDateTime deadline = java.time.LocalDateTime.of(2026, 10, 20, 15, 30);
        ticket.setDeadline(deadline);

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getDeadline()).isEqualTo(deadline);
    }

    @Test
    @DisplayName("toTicketResponse_mapsIsLifeThreatening")
    void toTicketResponse_mapsIsLifeThreatening() {
        ticket.setIsLifeThreatening(true);
        assertThat(ticketMapper.toTicketResponse(ticket).getIsLifeThreatening()).isTrue();

        ticket.setIsLifeThreatening(false);
        assertThat(ticketMapper.toTicketResponse(ticket).getIsLifeThreatening()).isFalse();

        ticket.setIsLifeThreatening(null);
        assertThat(ticketMapper.toTicketResponse(ticket).getIsLifeThreatening()).isNull();
    }

    @Test
    @DisplayName("toTicketResponse_mapsAndSortsStepsByCreatedAt")
    void toTicketResponse_mapsAndSortsStepsByCreatedAt() {
        java.time.LocalDateTime t1 = java.time.LocalDateTime.now().minusHours(2);
        java.time.LocalDateTime t2 = java.time.LocalDateTime.now().minusHours(1);
        TicketStep step2 = TicketStep.builder().id(UUID.randomUUID()).createdAt(t2).build();
        TicketStep step1 = TicketStep.builder().id(UUID.randomUUID()).createdAt(t1).build();
        ticket.setSteps(List.of(step2, step1));

        com.cityfix.backend.model.dto.response.TicketStepResponse res2 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step2.getId()).createdAt(t2).build();
        com.cityfix.backend.model.dto.response.TicketStepResponse res1 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step1.getId()).createdAt(t1).build();

        when(ticketStepMapper.toTicketStepResponseList(ticket.getSteps())).thenReturn(List.of(res2, res1));

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getSteps()).hasSize(2);
        assertThat(response.getSteps().get(0).getId()).isEqualTo(step1.getId());
        assertThat(response.getSteps().get(1).getId()).isEqualTo(step2.getId());
    }

    @Test
    @DisplayName("toTicketResponse_mapsAndSortsStepsByStepNumberFirst")
    void toTicketResponse_mapsAndSortsStepsByStepNumberFirst() {
        java.time.LocalDateTime earlier = java.time.LocalDateTime.now().minusHours(2);
        java.time.LocalDateTime later = java.time.LocalDateTime.now().minusHours(1);
        TicketStep step2 = TicketStep.builder().id(UUID.randomUUID()).stepNumber(2).createdAt(earlier).build();
        TicketStep step1 = TicketStep.builder().id(UUID.randomUUID()).stepNumber(1).createdAt(later).build();
        ticket.setSteps(List.of(step2, step1));

        com.cityfix.backend.model.dto.response.TicketStepResponse res2 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step2.getId()).stepNumber(2).createdAt(earlier).build();
        com.cityfix.backend.model.dto.response.TicketStepResponse res1 =
                com.cityfix.backend.model.dto.response.TicketStepResponse.builder().id(step1.getId()).stepNumber(1).createdAt(later).build();

        when(ticketStepMapper.toTicketStepResponseList(ticket.getSteps())).thenReturn(List.of(res2, res1));

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getSteps()).hasSize(2);
        assertThat(response.getSteps().get(0).getStepNumber()).isEqualTo(1);
        assertThat(response.getSteps().get(1).getStepNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("toTicketResponse_withReportImages_mapsImageUrlsAndThumbnail")
    void toTicketResponse_withReportImages_mapsImageUrlsAndThumbnail() {
        com.cityfix.backend.model.entity.ReportImage img1 = com.cityfix.backend.model.entity.ReportImage.builder()
                .imageUrl("https://cloudinary.com/img1.jpg")
                .build();
        com.cityfix.backend.model.entity.ReportImage img2 = com.cityfix.backend.model.entity.ReportImage.builder()
                .imageUrl("https://cloudinary.com/img2.jpg")
                .build();
        ticket.setImages(List.of(img1, img2));

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getImageUrls()).containsExactly("https://cloudinary.com/img1.jpg", "https://cloudinary.com/img2.jpg");
    }

    @Test
    @DisplayName("toTicketResponse_nullOrEmptyImages_mapsEmptyListAndNullThumbnail")
    void toTicketResponse_nullOrEmptyImages_mapsEmptyListAndNullThumbnail() {
        ticket.setImages(Collections.emptyList());

        TicketResponse response = ticketMapper.toTicketResponse(ticket);

        assertThat(response).isNotNull();
        assertThat(response.getImageUrls()).isEmpty();
    }

    @Test
    @DisplayName("satelliteEntities_ticketAndUser_bidirectionalSyncOnBuilderAndSetters")
    void satelliteEntities_ticketAndUser_bidirectionalSyncOnBuilderAndSetters() {
        Role role = new Role(UUID.randomUUID(), "STAFF");
        User user = User.builder()
                .userId(UUID.randomUUID())
                .email("staff@cityfix.vn")
                .fullName("Le Van B")
                .phoneNumber("0901112222")
                .role(role)
                .province("TP. Hồ Chí Minh")
                .ward("Phường Bến Nghé")
                .address("01 Lê Duẩn")
                .build();

        assertThat(user.getUserProfile()).isNotNull();
        assertThat(user.getUserProfile().getUser()).isSameAs(user);
        assertThat(user.getUserProfile().getFullName()).isEqualTo("Le Van B");
        assertThat(user.getUserProfile().getPhoneNumber()).isEqualTo("0901112222");
        assertThat(user.getUserProfile().getRole()).isSameAs(role);

        assertThat(user.getUserAddress()).isNotNull();
        assertThat(user.getUserAddress().getUser()).isSameAs(user);
        assertThat(user.getUserAddress().getProvince()).isEqualTo("TP. Hồ Chí Minh");
        assertThat(user.getUserAddress().getWard()).isEqualTo("Phường Bến Nghé");
        assertThat(user.getUserAddress().getAddress()).isEqualTo("01 Lê Duẩn");

        Ticket builtTicket = Ticket.builder()
                .ticketId(UUID.randomUUID())
                .user(user)
                .description("Test satellite")
                .address("123 Nguyễn Huệ")
                .locationMethod(com.cityfix.backend.model.enums.LocationMethod.AUTO_GPS)
                .priority(com.cityfix.backend.model.enums.Priority.HIGH)
                .priorityReasoning("Nguy hiểm")
                .isLifeThreatening(true)
                .needsManualReview(true)
                .reviewNote("Cần duyệt gấp")
                .build();

        assertThat(builtTicket.getTicketLocation()).isNotNull();
        assertThat(builtTicket.getTicketLocation().getTicket()).isSameAs(builtTicket);
        assertThat(builtTicket.getTicketLocation().getAddress()).isEqualTo("123 Nguyễn Huệ");

        assertThat(builtTicket.getTicketAssessment()).isNotNull();
        assertThat(builtTicket.getTicketAssessment().getTicket()).isSameAs(builtTicket);
        assertThat(builtTicket.getTicketAssessment().getPriority()).isEqualTo(com.cityfix.backend.model.enums.Priority.HIGH);
        assertThat(builtTicket.getTicketAssessment().getIsLifeThreatening()).isTrue();
        assertThat(builtTicket.getTicketAssessment().getNeedsManualReview()).isTrue();
    }
}
