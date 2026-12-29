package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.response.TicketStepResponse;
import com.cityfix.backend.model.entity.Step;
import com.cityfix.backend.model.entity.TicketStep;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class TicketStepMapperTest {

    @Mock
    private EvidenceMapper evidenceMapper;

    @InjectMocks
    private TicketStepMapperImpl ticketStepMapper;

    @Test
    @DisplayName("toTicketStepResponse_mapsDependsOnToIdsCorrectly")
    void toTicketStepResponse_mapsDependsOnToIdsCorrectly() {
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID currentStepId = UUID.randomUUID();

        TicketStep dep1 = TicketStep.builder().id(step1Id).build();
        TicketStep dep2 = TicketStep.builder().id(step2Id).build();

        Step stepDef = Step.builder().stepId(UUID.randomUUID()).stepName("Bước khảo sát").build();
        User assignee = User.builder().userId(UUID.randomUUID()).fullName("Nguyễn Văn Kỹ Thuật").build();

        TicketStep currentStep = TicketStep.builder()
                .id(currentStepId)
                .step(stepDef)
                .assignee(assignee)
                .status(AssignmentStatus.ASSIGNED)
                .stepNumber(2)
                .dependsOn(Set.of(dep1, dep2))
                .build();

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(currentStep);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(currentStepId);
        assertThat(response.getStepName()).isEqualTo("Bước khảo sát");
        assertThat(response.getAssigneeName()).isEqualTo("Nguyễn Văn Kỹ Thuật");
        assertThat(response.getStepNumber()).isEqualTo(2);
        assertThat(response.getDependsOnStepIds()).containsExactlyInAnyOrder(step1Id, step2Id);
    }

    @Test
    @DisplayName("toTicketStepResponse_emptyDependsOn_returnsEmptyList")
    void toTicketStepResponse_emptyDependsOn_returnsEmptyList() {
        TicketStep currentStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .status(AssignmentStatus.ASSIGNED)
                .dependsOn(Collections.emptySet())
                .build();

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(currentStep);

        assertThat(response).isNotNull();
        assertThat(response.getDependsOnStepIds()).isNotNull().isEmpty();
        assertThat(response.getSubSteps()).isNotNull().isEmpty();
        assertThat(response.getTotalSubSteps()).isEqualTo(0);
        assertThat(response.getCompletedSubSteps()).isEqualTo(0);
    }

    @Test
    @DisplayName("toTicketStepResponse_mapsSubStepsSortedByOrderIndexAndComputesCounts")
    void toTicketStepResponse_mapsSubStepsSortedByOrderIndexAndComputesCounts() {
        User staff = User.builder().userId(UUID.randomUUID()).fullName("Đội Xử Lý").build();
        TicketStep currentStep = TicketStep.builder()
                .id(UUID.randomUUID())
                .status(AssignmentStatus.IN_PROGRESS)
                .build();

        com.cityfix.backend.model.entity.TicketStepSubStep second = com.cityfix.backend.model.entity.TicketStepSubStep.builder()
                .id(UUID.randomUUID())
                .ticketStep(currentStep)
                .title("Dọn hiện trường")
                .orderIndex(2)
                .isCompleted(false)
                .build();
        com.cityfix.backend.model.entity.TicketStepSubStep first = com.cityfix.backend.model.entity.TicketStepSubStep.builder()
                .id(UUID.randomUUID())
                .ticketStep(currentStep)
                .title("Đặt rào chắn")
                .orderIndex(1)
                .isCompleted(true)
                .completedBy(staff)
                .completedAt(java.time.LocalDateTime.now())
                .build();
        currentStep.setSubSteps(java.util.List.of(second, first));

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(currentStep);

        assertThat(response.getTotalSubSteps()).isEqualTo(2);
        assertThat(response.getCompletedSubSteps()).isEqualTo(1);
        assertThat(response.getSubSteps()).extracting(com.cityfix.backend.model.dto.response.TicketStepSubStepResponse::getTitle)
                .containsExactly("Đặt rào chắn", "Dọn hiện trường");
        assertThat(response.getSubSteps().get(0).getCompletedByName()).isEqualTo("Đội Xử Lý");
    }

    @Test
    @DisplayName("toTicketStep_andToTicketStepResponse_inheritAndMapIsPdfAndIsImage")
    void toTicketStep_andToTicketStepResponse_inheritAndMapIsPdfAndIsImage() {
        com.cityfix.backend.model.entity.Ticket ticket = com.cityfix.backend.model.entity.Ticket.builder()
                .ticketId(UUID.randomUUID())
                .build();
        Step masterStep = Step.builder()
                .stepId(UUID.randomUUID())
                .stepName("Nghiệm thu hiện trường")
                .isPDF(true)
                .isImage(true)
                .build();
        User assignee = User.builder().userId(UUID.randomUUID()).fullName("Kỹ thuật viên").build();

        TicketStep created = ticketStepMapper.toTicketStep(ticket, masterStep, assignee, AssignmentStatus.ASSIGNED);
        assertThat(created.getIsPDF()).isTrue();
        assertThat(created.getIsImage()).isTrue();

        TicketStep withTimeline = ticketStepMapper.toTicketStepWithTimeline(
                ticket, masterStep, assignee, AssignmentStatus.ASSIGNED, null, null, "Ghi chú"
        );
        assertThat(withTimeline.getIsPDF()).isTrue();
        assertThat(withTimeline.getIsImage()).isTrue();

        TicketStepResponse response = ticketStepMapper.toTicketStepResponse(created);
        assertThat(response.getIsPDF()).isTrue();
        assertThat(response.getIsImage()).isTrue();
    }
}
