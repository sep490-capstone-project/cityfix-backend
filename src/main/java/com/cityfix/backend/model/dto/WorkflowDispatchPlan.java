package com.cityfix.backend.model.dto;

import com.cityfix.backend.model.entity.Department;
import com.cityfix.backend.model.entity.User;
import com.cityfix.backend.model.entity.Workflow;
import com.cityfix.backend.model.entity.WorkflowStep;
import com.cityfix.backend.model.enums.ManagementLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowDispatchPlan {

    private boolean matched;
    private Workflow workflow;
    @Builder.Default
    private List<PlannedWorkflowStep> plannedSteps = Collections.emptyList();
    private String fallbackReason;

    public static WorkflowDispatchPlan matched(Workflow workflow, List<PlannedWorkflowStep> plannedSteps) {
        return WorkflowDispatchPlan.builder()
                .matched(true)
                .workflow(workflow)
                .plannedSteps(plannedSteps != null ? plannedSteps : Collections.emptyList())
                .build();
    }

    public static WorkflowDispatchPlan manualReview(String reason) {
        return WorkflowDispatchPlan.builder()
                .matched(false)
                .plannedSteps(Collections.emptyList())
                .fallbackReason(reason)
                .build();
    }

    public List<String> getAssignedDepartmentNames() {
        if (plannedSteps == null || plannedSteps.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> names = new LinkedHashSet<>();
        for (PlannedWorkflowStep step : plannedSteps) {
            if (step != null && step.getDepartment() != null && step.getDepartment().getName() != null) {
                String name = step.getDepartment().getName().trim();
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        }
        return List.copyOf(names);
    }

    public String getWorkflowName() {
        return workflow != null ? workflow.getName() : null;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PlannedWorkflowStep {
        private WorkflowStep workflowStep;
        private ManagementLevel effectiveManagementLevel;
        private Department department;
        private User assignee;
        @Builder.Default
        private Set<UUID> dependsOnMasterStepIds = Collections.emptySet();

        public UUID getMasterStepId() {
            return workflowStep != null && workflowStep.getStep() != null
                    ? workflowStep.getStep().getStepId()
                    : null;
        }

        public String getDepartmentName() {
            return department != null ? department.getName() : null;
        }

        public UUID getAssigneeId() {
            return assignee != null ? assignee.getUserId() : null;
        }

        public boolean hasValidAssignment() {
            return Objects.nonNull(workflowStep)
                    && Objects.nonNull(workflowStep.getStep())
                    && Objects.nonNull(department)
                    && Objects.nonNull(assignee);
        }
    }
}
