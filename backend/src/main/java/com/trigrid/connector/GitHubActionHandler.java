package com.trigrid.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.connector.github.GitHubConnector;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.oauth.OAuthTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Phase 8: {@code ACTION_GITHUB} node. */
@Component
public class GitHubActionHandler extends AbstractConnectorActionHandler {

    public static final String TYPE = "ACTION_GITHUB";

    @Autowired
    public GitHubActionHandler(GitHubConnector connector, OAuthTokenService tokenService,
                               ObjectMapper objectMapper, IntegrationRequestRecorder recorder) {
        super(connector, tokenService, objectMapper, recorder);
    }

    public GitHubActionHandler(GitHubConnector connector, OAuthTokenService tokenService, ObjectMapper objectMapper) {
        super(connector, tokenService, objectMapper, null);
    }

    @Override public String type() { return TYPE; }
    @Override protected String recordingKind() { return IntegrationRequestRecord.KIND_GITHUB; }
}
