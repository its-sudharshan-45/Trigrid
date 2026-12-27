package com.trigrid.common.port;

import java.util.UUID;

/**
 * Phase 8: outbound port used by workflow validation to confirm that a
 * connected account referenced by a connector node belongs to the workflow
 * owner. Kept in {@code common} so {@code workflow} does not depend on the
 * {@code connector}/{@code oauth} modules.
 */
@FunctionalInterface
public interface ConnectedAccountOwnershipPort {
    boolean isOwnedBy(UUID connectedAccountId, UUID ownerId);
}
