package com.trigrid.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.connector.google.GoogleSheetsConnector;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.oauth.OAuthTokenService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Phase 8: {@code ACTION_GOOGLE_SHEETS} node. */
@Component
public class GoogleSheetsActionHandler extends AbstractConnectorActionHandler {

    public static final String TYPE = "ACTION_GOOGLE_SHEETS";

    @Autowired
    public GoogleSheetsActionHandler(GoogleSheetsConnector connector, OAuthTokenService tokenService,
                                     ObjectMapper objectMapper, IntegrationRequestRecorder recorder) {
        super(connector, tokenService, objectMapper, recorder);
    }

    // Convenience for unit tests without a recorder.
    public GoogleSheetsActionHandler(GoogleSheetsConnector connector, OAuthTokenService tokenService,
                                     ObjectMapper objectMapper) {
        super(connector, tokenService, objectMapper, null);
    }

    @Override public String type() { return TYPE; }
    @Override protected String recordingKind() { return IntegrationRequestRecord.KIND_GOOGLE_SHEETS; }
}
