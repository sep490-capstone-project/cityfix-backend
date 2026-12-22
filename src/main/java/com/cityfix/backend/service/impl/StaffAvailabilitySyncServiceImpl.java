package com.cityfix.backend.service.impl;

import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.enums.AssignmentStatus;
import com.cityfix.backend.repository.TicketStepRepository;
import com.cityfix.backend.repository.UserRepository;
import com.cityfix.backend.service.StaffAvailabilitySyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StaffAvailabilitySyncServiceImpl implements StaffAvailabilitySyncService {

    private static final List<AssignmentStatus> ACTIVE_ASSIGNMENT_STATUSES = List.of(
            AssignmentStatus.ASSIGNED,
            AssignmentStatus.IN_PROGRESS
    );

    private static final List<AssignmentStatus> COMPLETED_ASSIGNMENT_STATUSES = List.of(
            AssignmentStatus.RESOLVED,
            AssignmentStatus.COMPLETED
    );

    private final UserRepository userRepository;
    private final TicketStepRepository ticketStepRepository;

    @Override
    @Transactional
    public void markBusy(UUID staffId) {
        if (staffId == null) {
            return;
        }
        User staff = userRepository.findByUserIdAndIsDeletedFalse(staffId).orElse(null);
        if (!isStaffUser(staff)) {
            return;
        }
        if (!Boolean.FALSE.equals(staff.getIsAvailable())) {
            staff.setIsAvailable(Boolean.FALSE);
            userRepository.save(staff);
        }
    }

    @Override
    @Transactional
    public void refreshAvailabilityOnStepFreed(UUID staffId) {
        if (staffId == null) {
            return;
        }
        User staff = userRepository.findByUserIdAndIsDeletedFalse(staffId).orElse(null);
        if (!isStaffUser(staff)) {
            return;
        }
        boolean hasOtherActiveSteps = ticketStepRepository
                .existsByAssignee_UserIdAndStatusInAndIsDeletedFalse(staffId, ACTIVE_ASSIGNMENT_STATUSES);
        if (!hasOtherActiveSteps && !Boolean.TRUE.equals(staff.getIsAvailable())) {
            staff.setIsAvailable(Boolean.TRUE);
            userRepository.save(staff);
        }
    }

    @Override
    @Transactional
    public void syncCompletedTasksCount(UUID staffId) {
        if (staffId == null) {
            return;
        }
        User staff = userRepository.findByUserIdAndIsDeletedFalse(staffId).orElse(null);
        if (!isStaffUser(staff)) {
            return;
        }
        long completedCount = ticketStepRepository
                .countByAssignee_UserIdAndStatusInAndIsDeletedFalse(staffId, COMPLETED_ASSIGNMENT_STATUSES);
        int normalizedCount = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, completedCount));
        if (!Integer.valueOf(normalizedCount).equals(staff.getCompletedTasksCount())) {
            staff.setCompletedTasksCount(normalizedCount);
            userRepository.save(staff);
        }
    }

    private boolean isStaffUser(User user) {
        if (user == null || user.isDeleted() || user.getRole() == null || user.getRole().getRoleName() == null) {
            return false;
        }
        String roleName = user.getRole().getRoleName().trim().toUpperCase();
        return "STAFF".equals(roleName) || "ROLE_STAFF".equals(roleName);
    }
}
