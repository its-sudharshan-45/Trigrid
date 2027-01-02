package com.trigrid.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.WebhookSecretPort;
import com.trigrid.common.util.DefaultSensitiveDataMasker;
import com.trigrid.common.util.SensitiveJsonMasker;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.integration.IntegrationRequestRecord;
import com.trigrid.integration.IntegrationRequestRecorder;
import com.trigrid.workflow.WebhookTokenService;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public webhook ingestion. The capability token is the credential: it is hashed
 * before lookup and never logged. Phase 7 adds GET support, query/header
 * capture (allow-listed, masked) into execution trigger metadata, HMAC
 * signature verification when {@code requireSignature} is set, identical-body
 * deduplication windows, per-token rate limiting, and request-history
 * recording. Error precedence for POST is unchanged from earlier phases.
 */
@Slf4j
@Service
public class WebhookIngestionService {

    private static final Set<String> ALWAYS_ALLOWED_HEADERS =
            Set.of("content-type", "user-agent", "accept");
    private static final Set<String> NEVER_ALLOWED_HEADERS =
            Set.of("authorization", "cookie", "host", "content-length");
    private static final int MAX_CAPTURED_HEADERS = 50;
    private static final int MAX_HEADER_VALUE_CHARS = 1024;
    private static final int MAX_EVENT_ID_CHARS = 255;

    private final WorkflowTriggerRepository triggerRepository;
    private final TriggerService triggerService;
    private final ObjectMapper objectMapper;
    private final ExecutionProperties properties;
    private final Clock clock;
    private final WebhookSignatureVerifier signatureVerifier;
    private final WebhookRateLimiter rateLimiter;
    private final WebhookSecretPort secretPort;
    private final IntegrationRequestRecorder recorder;
    private final SensitiveJsonMasker masker;

    public WebhookIngestionService(
            WorkflowTriggerRepository triggerRepository,
            TriggerService triggerService,
            ObjectMapper objectMapper,
            ExecutionProperties properties) {
        this(triggerRepository, triggerService, objectMapper, properties,
                Clock.systemUTC(), null, null, null, null, null);
    }

    @Autowired
    public WebhookIngestionService(
            WorkflowTriggerRepository triggerRepository,
            TriggerService triggerService,
            ObjectMapper objectMapper,
            ExecutionProperties properties,
            Clock clock,
            WebhookSignatureVerifier signatureVerifier,
            WebhookRateLimiter rateLimiter,
            WebhookSecretPort secretPort,
            IntegrationRequestRecorder recorder,
            SensitiveJsonMasker masker) {
        this.triggerRepository = Objects.requireNonNull(triggerRepository, "triggerRepository");
        this.triggerService = Objects.requireNonNull(triggerService, "triggerService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.signatureVerifier = signatureVerifier == null
                ? new WebhookSignatureVerifier(this.clock) : signatureVerifier;
        this.rateLimiter = rateLimiter == null
                ? new WebhookRateLimiter(false, 60, this.clock) : rateLimiter;
        this.secretPort = secretPort;
        this.recorder = recorder;
        this.masker = masker == null
                ? new SensitiveJsonMasker(new DefaultSensitiveDataMasker(), objectMapper) : masker;
    }

    /** Phase 7 inbound delivery envelope captured by the controller. */
    public record WebhookDelivery(
            String method,
            byte[] body,
            String contentType,
            String eventId,
            String timestamp,
            String signature,
            Map<String, java.util.List<String>> headers,
            JsonNode query,
            String rawQueryString,
            String clientIp) {

        /** Back-compat constructor without a client IP (tests / older callers). */
        public WebhookDelivery(
                String method,
                byte[] body,
                String contentType,
                String eventId,
                String timestamp,
                String signature,
                Map<String, java.util.List<String>> headers,
                JsonNode query,
                String rawQueryString) {
            this(method, body, contentType, eventId, timestamp, signature, headers, query,
                    rawQueryString, null);
        }
    }

    /**
     * Reads at most {@code maxPayloadBytes + 1} bytes so an oversized body is
     * rejected without buffering it fully.
     */
    public byte[] readBounded(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        int limit = properties.webhookMaxPayloadBytes() + 1;
        byte[] buffer = new byte[8192];
        byte[] collected = new byte[1024];
        int collectedLength = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (read == 0) {
                continue;
            }
            int needed = collectedLength + read;
            if (needed > limit) {
                int keep = Math.max(0, limit - collectedLength);
                if (keep > 0) {
                    byte[] grown = new byte[collectedLength + keep];
                    System.arraycopy(collected, 0, grown, 0, collectedLength);
                    System.arraycopy(buffer, 0, grown, collectedLength, keep);
                    collected = grown;
                    collectedLength += keep;
                }
                break;
            }
            byte[] grown = new byte[needed];
            System.arraycopy(collected, 0, grown, 0, collectedLength);
            System.arraycopy(buffer, 0, grown, collectedLength, read);
            collected = grown;
            collectedLength = needed;
            if (collectedLength >= limit) {
                break;
            }
        }
        return collected;
    }

    @Transactional
    public TriggerService.ExecutionCreationResult ingest(
            String token, byte[] body, String contentType, String eventId) {
        return ingest(token, new WebhookDelivery(
                "POST", body, contentType, eventId, null, null, Map.of(), null, null));
    }

    @Transactional
    public TriggerService.ExecutionCreationResult ingest(String token, WebhookDelivery delivery) {
        Objects.requireNonNull(delivery, "delivery");
        long startedNanos = System.nanoTime();
        String method = delivery.method() == null ? "POST" : delivery.method().toUpperCase(Locale.ROOT);
        boolean isGet = "GET".equals(method);
        byte[] body = delivery.body() == null ? new byte[0] : delivery.body();
        byte[] rawForSignature = isGet
                ? (delivery.rawQueryString() == null ? new byte[0]
                        : delivery.rawQueryString().getBytes(StandardCharsets.UTF_8))
                : body;
        JsonNode queryNode = delivery.query() == null ? JsonNodeFactory.instance.objectNode() : delivery.query();

        // Per-caller-IP limiting runs before any body parsing or token lookup,
        // so floods of invalid tokens/malformed bodies are throttled too.
        // (Behind a terminator the remote addr is the proxy's; real-IP trust
        // handling is a deployment concern, same as the auth rate limiter.)
        String clientIp = delivery.clientIp() == null ? "" : delivery.clientIp().trim();
        if (!clientIp.isBlank() && !rateLimiter.tryAcquire("ip:" + clientIp)) {
            throw new TrigridException(ErrorCode.RATE_LIMITED);
        }

        JsonNode payload;
        if (isGet) {
            payload = queryNode.deepCopy();
        } else {
            if (!isJsonContentType(delivery.contentType())) {
                throw new TrigridException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
            }
            if (body.length > properties.webhookMaxPayloadBytes()) {
                throw new TrigridException(ErrorCode.PAYLOAD_TOO_LARGE);
            }
            try {
                payload = objectMapper.readTree(body);
            } catch (IOException ex) {
                throw new TrigridException(
                        ErrorCode.MALFORMED_JSON, ErrorCode.MALFORMED_JSON.defaultMessage(), ex);
            }
            if (payload == null) {
                throw new TrigridException(ErrorCode.MALFORMED_JSON);
            }
        }

        if (token == null || token.isBlank()) {
            throw new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND);
        }
        String tokenHash = WebhookTokenService.hash(token);
        WorkflowTrigger trigger = triggerRepository
                .findByWebhookTokenHash(tokenHash)
                .orElseThrow(() -> new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND));

        Workflow workflow = trigger.getWorkflow();
        java.util.function.Consumer<TrigridException> recordFailure = ex -> record(
                workflow, trigger, null, method, rawForSignature, delivery, queryNode,
                null, false, false, ex.errorCode().name(), ex.getMessage(),
                elapsedMillis(startedNanos));
        try {
            if (workflow == null
                    || !trigger.isEnabled()
                    || workflow.getStatus() != WorkflowStatus.ACTIVE
                    || workflow.getActiveVersion() == null) {
                throw new TrigridException(ErrorCode.WORKFLOW_NOT_ACTIVE);
            }
            if (!rateLimiter.tryAcquire(tokenHash)) {
                throw new TrigridException(ErrorCode.RATE_LIMITED);
            }
            if (requiresSignature(trigger) && !verifySignature(workflow, trigger, delivery, rawForSignature)) {
                throw new TrigridException(ErrorCode.WEBHOOK_SIGNATURE_INVALID);
            }
        } catch (TrigridException ex) {
            // Best-effort history recording must never replace the real error.
            try {
                recordFailure.accept(ex);
            } catch (RuntimeException recordFailureEx) {
                log.warn("webhook failure recording failed errorType={}",
                        recordFailureEx.getClass().getSimpleName());
            }
            throw ex;
        }

        String idempotencyKey = normalizeEventId(delivery.eventId());
        if (idempotencyKey == null) {
            idempotencyKey = identicalBodyKey(trigger, rawForSignature);
        }
        JsonNode metadata = buildMetadata(method, delivery.contentType(), delivery.headers(), queryNode);
        TriggerService.ExecutionCreationResult result = triggerService.fire(new TriggerService.TriggerRequest(
                workflow.getId(), "WEBHOOK", payload, idempotencyKey, workflow.getOwnerId(), null, metadata));
        record(workflow, trigger, result.executionId(), method, rawForSignature, delivery, queryNode,
                result.duplicate() ? 200 : 202, result.duplicate(), true, null, null,
                elapsedMillis(startedNanos));
        return result;
    }

    private boolean verifySignature(
            Workflow workflow, WorkflowTrigger trigger, WebhookDelivery delivery, byte[] rawPayload) {
        String encrypted = trigger.getWebhookSecretEnc();
        if (encrypted == null || encrypted.isBlank() || secretPort == null) {
            return false;
        }
        String secret;
        try {
            secret = secretPort.decrypt(workflow.getId(), workflow.getOwnerId(), encrypted);
        } catch (RuntimeException ex) {
            return false;
        }
        return signatureVerifier.verify(delivery.timestamp(), delivery.signature(), secret, rawPayload);
    }

    private String identicalBodyKey(WorkflowTrigger trigger, byte[] rawPayload) {
        JsonNode config = trigger.getConfig();
        if (config == null || !config.isObject()) {
            return null;
        }
        JsonNode window = config.get("dedupeIdenticalBodiesSeconds");
        if (window == null || !window.isIntegralNumber()) {
            return null;
        }
        long seconds = window.longValue();
        if (seconds <= 0 || seconds > 300) {
            return null;
        }
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rawPayload));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available.", ex);
        }
        long bucket = clock.instant().getEpochSecond() / seconds;
        return "body:" + hash + ":" + bucket;
    }

    private JsonNode buildMetadata(
            String method, String contentType,
            Map<String, java.util.List<String>> headers, JsonNode queryNode) {
        ObjectNode metadata = JsonNodeFactory.instance.objectNode();
        metadata.put("method", method);
        if (contentType != null) {
            metadata.put("contentType", truncate(contentType, 255));
        }
        metadata.set("query", masker.maskNode(queryNode.deepCopy()));
        metadata.set("headers", captureHeaders(headers));
        return metadata;
    }

    JsonNode captureHeaders(Map<String, java.util.List<String>> headers) {
        ObjectNode captured = JsonNodeFactory.instance.objectNode();
        if (headers == null || headers.isEmpty()) {
            return captured;
        }
        Map<String, String> sorted = new TreeMap<>();
        headers.forEach((name, values) -> {
            if (name == null || values == null || values.isEmpty()) {
                return;
            }
            String lower = name.toLowerCase(Locale.ROOT).trim();
            if (NEVER_ALLOWED_HEADERS.contains(lower)) {
                return;
            }
            if (!ALWAYS_ALLOWED_HEADERS.contains(lower) && !lower.startsWith("x-")) {
                return;
            }
            sorted.put(lower, truncate(String.join(", ", values), MAX_HEADER_VALUE_CHARS));
        });
        int count = 0;
        Iterator<Map.Entry<String, String>> it = sorted.entrySet().iterator();
        while (it.hasNext() && count < MAX_CAPTURED_HEADERS) {
            Map.Entry<String, String> entry = it.next();
            captured.put(entry.getKey(), entry.getValue());
            count++;
        }
        return masker.maskNode(captured);
    }

    private void record(
            Workflow workflow, WorkflowTrigger trigger, java.util.UUID executionId, String method,
            byte[] rawPayload, WebhookDelivery delivery, JsonNode queryNode, Integer statusCode,
            boolean duplicate, boolean success, String errorCode, String errorMessage, long durationMs) {
        if (recorder == null || workflow == null) {
            return;
        }
        recorder.record(new IntegrationRequestRecord(
                workflow.getOwnerId(), IntegrationRequestRecord.INBOUND,
                IntegrationRequestRecord.KIND_WEBHOOK_INBOUND,
                workflow.getId(), executionId, trigger == null ? null : trigger.getNodeId(), null,
                method, null, statusCode, success, duplicate, errorCode, errorMessage, null,
                durationMs, 1, captureHeaders(delivery.headers())));
    }

    private static long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private static String normalizeEventId(String eventId) {
        if (eventId == null || eventId.isBlank()) {
            return null;
        }
        String trimmed = eventId.trim();
        return trimmed.length() > MAX_EVENT_ID_CHARS ? trimmed.substring(0, MAX_EVENT_ID_CHARS) : trimmed;
    }

    private static String truncate(String value, int max) {
        return value == null ? null : (value.length() > max ? value.substring(0, max) : value);
    }

    private static boolean isJsonContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String normalized = contentType.trim().toLowerCase();
        int semi = normalized.indexOf(';');
        String mediaType = semi >= 0 ? normalized.substring(0, semi).trim() : normalized;
        return mediaType.equals("application/json")
                || (mediaType.startsWith("application/") && mediaType.endsWith("+json"));
    }

    private static boolean requiresSignature(WorkflowTrigger trigger) {
        JsonNode config = trigger.getConfig();
        if (config == null || !config.isObject()) {
            return false;
        }
        JsonNode flag = config.get("requireSignature");
        return flag != null && flag.isBoolean() && flag.booleanValue();
    }
}
