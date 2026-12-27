package com.trigrid.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.connector.slack.SlackConnector;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.oauth.OAuthTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Phase 8: {@code ACTION_SLACK} node. */
@Component
public class SlackActionHandler extends AbstractConnectorActionHandler {

    public static final String TYPE = "ACTION_SLACK";

    @Autowired
    public SlackActionHandler(SlackConnector connector, OAuthTokenService tokenService,
                              ObjectMapper objectMapper, IntegrationRequestRecorder recorder) {
        super(connector, tokenService, objectMapper, recorder);
    }

    public SlackActionHandler(SlackConnector connector, OAuthTokenService tokenService, ObjectMapper objectMapper) {
        super(connector, tokenService, objectMapper, null);
    }

    @Override public String type() { return TYPE; }
    @Override protected String recordingKind() { return IntegrationRequestRecord.KIND_SLACK; }
}
