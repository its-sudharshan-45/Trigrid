package com.trigrid.common.port;

import java.util.UUID;

/**
 * Outbound port used by workflow validation to confirm that an integration
 * referenced by a definition belongs to the workflow owner.
 *
 * <p>Kept in {@code common} so {@code workflow} does not depend on the
 * {@code integration} module; the integration module implements this port.</p>
 */
@FunctionalInterface
public interface IntegrationOwnershipPort {

    boolean isOwnedBy(UUID integrationId, UUID ownerId);
}
