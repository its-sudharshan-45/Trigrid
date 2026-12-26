package com.trigrid.integration.dto;

import com.trigrid.integration.IntegrationProvider;
import com.trigrid.integration.IntegrationType;
import java.util.List;

public record IntegrationProviderResponse(
        IntegrationType type,
        String displayName,
        String description,
        List<String> authTypes,
        boolean requiresSecret,
        List<Field> fields) {

    public record Field(String name, String label, String kind, boolean required, String hint) {}

    public static IntegrationProviderResponse from(IntegrationProvider provider) {
        return new IntegrationProviderResponse(
                provider.type(),
                provider.displayName(),
                provider.description(),
                provider.authTypes(),
                provider.requiresSecret(),
                provider.fields().stream()
                        .map(f -> new Field(f.name(), f.label(), f.kind(), f.required(), f.hint()))
                        .toList());
    }
}
