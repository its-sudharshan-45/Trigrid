package com.trigrid.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.oauth.OAuthProvider;
import com.trigrid.oauth.OAuthTokenService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

/**
 * Phase 8: shared skeleton for application-connector action nodes. The engine
 * resolves expressions before calling {@link #execute}; this handler validates
 * the connected-account reference, obtains a refreshed token via
 * {@link OAuthTokenService}, delegates to the connector, records the call in
 * `integration_requests`, and preserves Phase 5 retry classification.
 */
@Slf4j
public abstract class AbstractConnectorActionHandler implements ActionHandler {

    public static final String INVALID_NODE_CONFIG = "INVALID_NODE_CONFIG";

    private final ApplicationConnector connector;
    private final OAuthTokenService tokenService;
    private final ObjectMapper objectMapper;
    private final IntegrationRequestRecorder recorder; // nullable in unit tests

    protected AbstractConnectorActionHandler(ApplicationConnector connector, OAuthTokenService tokenService,
                                             ObjectMapper objectMapper, IntegrationRequestRecorder recorder) {
        this.connector = Objects.requireNonNull(connector, "connector");
        this.tokenService = Objects.requireNonNull(tokenService, "tokenService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.recorder = recorder;
    }

    protected ApplicationConnector connector() { return connector; }
    protected OAuthProvider provider() { return connector.provider(); }
    protected abstract String recordingKind();

    @Override
    public void validate(JsonNode config) throws InvalidNodeConfigException {
        if (config == null || !config.isObject()) {
            throw new InvalidNodeConfigException("'config' must be an object");
        }
        parseAccountId(config.get("connectedAccountId"));
        String operationId = textOrNull(config.get("operation"));
        if (operationId == null) {
            throw new InvalidNodeConfigException("'operation' is required");
        }
        ConnectorOperation op = connector.operation(operationId);
        if (op == null) {
            throw new InvalidNodeConfigException("'operation' is not supported by this connector");
        }
        for (ConnectorOperation.FieldDescriptor field : op.fields()) {
            if (!field.required()) continue;
            JsonNode v = config.get(field.name());
            if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) {
                // Values may arrive via whole-value expressions resolved by the
                // engine before validate() at runtime; at save-time validation
                // the raw template string is non-blank, so this only fires for
                // genuinely missing fields.
                throw new InvalidNodeConfigException("'" + field.name() + "' is required for operation " + operationId);
            }
        }
        connector.validateOperation(operationId, config);
    }

    @Override
    public ActionResult execute(ActionContext ctx) {
        long startedNanos = System.nanoTime();
        JsonNode config = ctx.resolvedConfig();
        boolean recorded = false;
        try {
            if (config == null || !config.isObject()) {
                throw new NonRetryableActionException(INVALID_NODE_CONFIG, "Connector configuration is missing.");
            }
            UUID accountId = parseAccountId(config.get("connectedAccountId"));
            String operationId = ConnectorConfigSupport.requireText(config, "operation");
            ConnectorOperation op = connector.operation(operationId);
            if (op == null) {
                throw new NonRetryableActionException(INVALID_NODE_CONFIG,
                        "'operation' is not supported by this connector.");
            }
            String accessToken = tokenService.getValidAccessToken(ctx.ownerId(), accountId, provider());
            String operationKey = ctx.operationKey() == null || ctx.operationKey().isBlank()
                    ? ctx.executionId() + ":" + ctx.nodeId() : ctx.operationKey();
            ApplicationConnector.ConnectorContext cctx = new ApplicationConnector.ConnectorContext(
                    ctx.ownerId(), accountId, provider(), operationKey, ctx.executionId(), ctx.nodeId(), accessToken);
            ApplicationConnector.ConnectorResult result = connector.execute(cctx, config);
            record(ctx, accountId, result.method(), result.url(), result.statusCode(), true, null, startedNanos);
            recorded = true;
            Map<String, Object> output = result.output() == null ? Map.of() : new LinkedHashMap<>(result.output());
            return ActionResult.success(output);
        } catch (RetryableActionException ex) {
            if (!recorded) record(ctx, parseAccountIdQuiet(config), "POST", null, null, false, ex.errorCode(), startedNanos);
            throw ex;
        } catch (NonRetryableActionException ex) {
            if (!recorded) record(ctx, parseAccountIdQuiet(config), "POST", null, null, false, ex.errorCode(), startedNanos);
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Connector execution failed unexpectedly provider={} errorType={}",
                    provider(), ex.getClass().getSimpleName());
            if (!recorded) record(ctx, parseAccountIdQuiet(config), "POST", null, null, false, "PROVIDER_UNAVAILABLE", startedNanos);
            throw new RetryableActionException("PROVIDER_UNAVAILABLE", "Provider request failed.");
        }
    }

    private void record(ActionContext ctx, UUID accountId, String method, String url, Integer status,
                        boolean success, String errorCode, long startedNanos) {
        if (recorder == null || ctx == null || ctx.ownerId() == null) return;
        int attempt = 1;
        if (ctx.metadata() != null && ctx.metadata().get("attempt") instanceof Number n) {
            attempt = Math.max(1, n.intValue());
        }
        try {
            recorder.record(new IntegrationRequestRecord(
                    ctx.ownerId(), IntegrationRequestRecord.OUTBOUND, recordingKind(),
                    null, ctx.executionId(), ctx.nodeId(), null,
                    method, url, status, success, false, errorCode,
                    success ? null : "Connector request failed.", null,
                    (System.nanoTime() - startedNanos) / 1_000_000, attempt, null), accountId);
        } catch (RuntimeException ignored) {
            // Recording is best-effort, as in Phase 7.
        }
    }

    static UUID parseAccountId(JsonNode value) throws InvalidNodeConfigException {
        if (value == null || value.isNull() || !value.isTextual() || value.asText().isBlank()) {
            throw new InvalidNodeConfigException("'connectedAccountId' is required");
        }
        try {
            return UUID.fromString(value.asText().trim());
        } catch (IllegalArgumentException ex) {
            throw new InvalidNodeConfigException("'connectedAccountId' must be a valid UUID");
        }
    }

    private static UUID parseAccountIdQuiet(JsonNode config) {
        try {
            return config == null ? null : parseAccountId(config.get("connectedAccountId"));
        } catch (Exception ex) {
            return null;
        }
    }

    static String textOrNull(JsonNode v) {
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText().trim() : null;
    }

    protected ObjectMapper objectMapper() { return objectMapper; }
}
