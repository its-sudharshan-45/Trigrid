package com.trigrid.common.port;

import java.util.UUID;

/**
 * Phase 7: reports whether an integration is referenced by any ACTIVE
 * workflow owned by the given user. Implemented in the workflow module so
 * {@code integration} does not depend on {@code workflow}.
 */
public interface IntegrationUsagePort {

    boolean isUsedByActiveWorkflow(UUID integrationId, UUID ownerId);
}
