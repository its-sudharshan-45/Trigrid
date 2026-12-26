package com.trigrid.integration;

import java.util.List;

/**
 * Phase 7: describes one kind of external integration for the management UI.
 * Providers are metadata + validation only; execution stays in action
 * handlers via {@link IntegrationService#findForAction}. Registering a new
 * provider bean is the only change needed to surface a future integration
 * type (plus a CHECK-constraint migration for its type value).
 */
public interface IntegrationProvider {

    IntegrationType type();

    String displayName();

    String description();

    List<String> authTypes();

    boolean requiresSecret();

    List<FieldDescriptor> fields();

    record FieldDescriptor(
            String name, String label, String kind, boolean required, String hint) {}
}
