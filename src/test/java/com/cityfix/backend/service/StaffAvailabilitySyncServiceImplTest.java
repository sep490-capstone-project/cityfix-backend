package com.cityfix.backend.service;

import com.cityfix.backend.model.entity.Role;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.impl.StaffAvailabilitySyncServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StaffAvailabilitySyncServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private TicketStepRepository ticketStepRepository;

    @InjectMocks
    private StaffAvailabilitySyncServiceImpl syncService;

    private UUID staffId;
    private User staffUser;

    @BeforeEach
    void setUp() {
        staffId = UUID.randomUUID();
        staffUser = User.builder()
                .userId(staffId)
                .email("staff@cityfix.vn")
                .fullName("Đội 1")
                .role(new Role(UUID.randomUUID(), "STAFF"))
                .isAvailable(true)
                .build();
    }

    @Test
    @DisplayName("markBusy_availableStaff_setsIsAvailableFalse")
    void markBusy_availableStaff_setsIsAvailableFalse() {
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));

        syncService.markBusy(staffId);

        assertThat(staffUser.getIsAvailable()).isFalse();
        verify(userRepository).save(staffUser);
    }

    @Test
    @DisplayName("markBusy_nonStaffUser_doesNothing")
    void markBusy_nonStaffUser_doesNothing() {
        User manager = User.builder()
                .userId(staffId)
                .role(new Role(UUID.randomUUID(), "MANAGER"))
                .isAvailable(true)
                .build();
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(manager));

        syncService.markBusy(staffId);

        assertThat(manager.getIsAvailable()).isTrue();
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("refreshAvailabilityOnStepFreed_noRemainingActiveSteps_setsIsAvailableTrue")
    void refreshAvailabilityOnStepFreed_noRemainingActiveSteps_setsIsAvailableTrue() {
        staffUser.setIsAvailable(false);
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(ticketStepRepository.existsByAssignee_UserIdAndStatusInAndIsDeletedFalse(
                staffId, List.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_PROGRESS)))
                .thenReturn(false);

        syncService.refreshAvailabilityOnStepFreed(staffId);

        assertThat(staffUser.getIsAvailable()).isTrue();
        verify(userRepository).save(staffUser);
    }

    @Test
    @DisplayName("refreshAvailabilityOnStepFreed_stillHasActiveSteps_keepsIsAvailableFalse")
    void refreshAvailabilityOnStepFreed_stillHasActiveSteps_keepsIsAvailableFalse() {
        staffUser.setIsAvailable(false);
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(ticketStepRepository.existsByAssignee_UserIdAndStatusInAndIsDeletedFalse(
                staffId, List.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_PROGRESS)))
                .thenReturn(true);

        syncService.refreshAvailabilityOnStepFreed(staffId);

        assertThat(staffUser.getIsAvailable()).isFalse();
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("syncCompletedTasksCount_countChanged_updatesUserProfileAndSaves")
    void syncCompletedTasksCount_countChanged_updatesUserProfileAndSaves() {
        staffUser.setCompletedTasksCount(1);
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(ticketStepRepository.countByAssignee_UserIdAndStatusInAndIsDeletedFalse(
                staffId, List.of(AssignmentStatus.RESOLVED, AssignmentStatus.COMPLETED)))
                .thenReturn(4L);

        syncService.syncCompletedTasksCount(staffId);

        assertThat(staffUser.getCompletedTasksCount()).isEqualTo(4);
        verify(userRepository).save(staffUser);
    }

    @Test
    @DisplayName("syncCompletedTasksCount_countUnchanged_doesNotSave")
    void syncCompletedTasksCount_countUnchanged_doesNotSave() {
        staffUser.setCompletedTasksCount(3);
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(staffUser));
        when(ticketStepRepository.countByAssignee_UserIdAndStatusInAndIsDeletedFalse(
                staffId, List.of(AssignmentStatus.RESOLVED, AssignmentStatus.COMPLETED)))
                .thenReturn(3L);

        syncService.syncCompletedTasksCount(staffId);

        assertThat(staffUser.getCompletedTasksCount()).isEqualTo(3);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("syncCompletedTasksCount_nonStaffUser_doesNothing")
    void syncCompletedTasksCount_nonStaffUser_doesNothing() {
        User manager = User.builder()
                .userId(staffId)
                .role(new Role(UUID.randomUUID(), "MANAGER"))
                .completedTasksCount(0)
                .build();
        when(userRepository.findByUserIdAndIsDeletedFalse(staffId)).thenReturn(Optional.of(manager));

        syncService.syncCompletedTasksCount(staffId);

        verify(ticketStepRepository, never()).countByAssignee_UserIdAndStatusInAndIsDeletedFalse(any(), any());
        verify(userRepository, never()).save(any());
    }
}
