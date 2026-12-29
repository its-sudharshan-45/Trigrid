package com.trigrid.workflow;

import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.port.WorkflowOwnershipPort;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Ownership/access lookup for sub-workflow references, scoped exactly like other workflow reads. */
@Component
public class WorkflowOwnershipAdapter implements WorkflowOwnershipPort {

    private final WorkflowRepository workflowRepository;
    private OrganizationAccessPort organizationAccessPort;

    public WorkflowOwnershipAdapter(WorkflowRepository workflowRepository) {
        this.workflowRepository = Objects.requireNonNull(workflowRepository, "workflowRepository");
    }

    @Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    @Override
    public boolean isOwnedBy(UUID workflowId, UUID ownerId) {
        if (workflowId == null || ownerId == null) {
            return false;
        }
        if (workflowRepository.existsByIdAndOwnerIdAndDeletedAtIsNull(workflowId, ownerId)) {
            return true;
        }
        if (organizationAccessPort == null) {
            return false;
        }
        return workflowRepository.findByIdAndDeletedAtIsNull(workflowId)
                .map(w -> w.getOrganizationId() != null
                        && organizationAccessPort.canRead(ownerId, w.getOrganizationId(), w.getOwnerId()))
                .orElse(false);
    }
}
