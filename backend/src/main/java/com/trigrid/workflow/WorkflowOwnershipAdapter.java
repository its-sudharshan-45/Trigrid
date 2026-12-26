package com.trigrid.workflow;

import com.trigrid.common.port.WorkflowOwnershipPort;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Ownership lookup for sub-workflow references, scoped exactly like other workflow reads. */
@Component
public class WorkflowOwnershipAdapter implements WorkflowOwnershipPort {

    private final WorkflowRepository workflowRepository;

    public WorkflowOwnershipAdapter(WorkflowRepository workflowRepository) {
        this.workflowRepository = Objects.requireNonNull(workflowRepository, "workflowRepository");
    }

    @Override
    public boolean isOwnedBy(UUID workflowId, UUID ownerId) {
        if (workflowId == null || ownerId == null) {
            return false;
        }
        return workflowRepository.existsByIdAndOwnerIdAndDeletedAtIsNull(workflowId, ownerId);
    }
}
