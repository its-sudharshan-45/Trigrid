package com.trigrid.workflow;

import java.util.UUID;

/**
 * Public module boundary for resolving immutable workflow versions.
 */
public interface WorkflowVersionService {

    boolean versionExists(UUID workflowVersionId);
}

