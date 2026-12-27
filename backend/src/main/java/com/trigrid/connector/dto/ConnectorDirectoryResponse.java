package com.trigrid.connector.dto;

import com.trigrid.connector.ApplicationConnector;
import com.trigrid.oauth.OAuthProvider;
import java.util.List;

/** Directory entry for one application. `configured` reflects env presence only. */
public record ConnectorDirectoryResponse(
        String provider,
        String displayName,
        String description,
        String monogram,
        boolean configured,
        boolean pkceSupported,
        List<String> scopes,
        long connectedAccountCount,
        List<ConnectorOperationResponse> operations) {

    public static ConnectorDirectoryResponse from(ApplicationConnector c, boolean configured, long count) {
        OAuthProvider p = c.provider();
        return new ConnectorDirectoryResponse(
                p.key(), c.displayName(), c.description(), c.monogram(), configured, p.pkceSupported(),
                p.scopes(), count,
                c.operations().stream().map(ConnectorOperationResponse::from).toList());
    }
}
