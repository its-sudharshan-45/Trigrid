package com.trigrid.common.port;

import java.util.UUID;

/** Phase 8: reports whether a connected account is referenced by any ACTIVE
 *  workflow. Implemented in the workflow module (definition scanning). */
public interface ConnectedAccountUsagePort {
    boolean isUsedByActiveWorkflow(UUID connectedAccountId, UUID ownerId);
}
