package com.trigrid.integration;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Phase 7: central registry of integration providers, keyed by type. */
@Component
public class IntegrationProviderRegistry {

    private final Map<IntegrationType, IntegrationProvider> providers;

    public IntegrationProviderRegistry(List<IntegrationProvider> providers) {
        this.providers = providers.stream()
                .collect(Collectors.toUnmodifiableMap(IntegrationProvider::type, Function.identity()));
    }

    public List<IntegrationProvider> all() {
        return List.copyOf(providers.values());
    }

    public Optional<IntegrationProvider> find(IntegrationType type) {
        return Optional.ofNullable(providers.get(type));
    }
}
