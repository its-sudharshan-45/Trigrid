package com.trigrid.common.port;

import java.util.UUID;

/**
 * Ownership check for workflows referenced by {@code ACTION_SUB_WORKFLOW} nodes,
 * mirroring {@link IntegrationOwnershipPort}. Implemented in the workflow module
 * so the validator never depends on repositories of another module.
 */
public interface WorkflowOwnershipPort {

    boolean isOwnedBy(UUID workflowId, UUID ownerId);
}
