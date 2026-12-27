package com.trigrid.connector;

import com.trigrid.oauth.OAuthProvider;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Phase 8: central registry of application connectors, keyed by provider. */
@Component
public class ConnectorRegistry {

    private final Map<OAuthProvider, ApplicationConnector> connectors;

    public ConnectorRegistry(List<ApplicationConnector> connectors) {
        this.connectors = connectors.stream()
                .collect(Collectors.toUnmodifiableMap(ApplicationConnector::provider, Function.identity()));
    }

    public List<ApplicationConnector> all() {
        return List.copyOf(connectors.values());
    }

    public Optional<ApplicationConnector> find(OAuthProvider provider) {
        return Optional.ofNullable(connectors.get(provider));
    }
}
