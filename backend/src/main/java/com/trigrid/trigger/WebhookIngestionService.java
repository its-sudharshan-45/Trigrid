package com.trigrid.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.workflow.WebhookTokenService;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowTrigger;
import com.trigrid.workflow.WorkflowTriggerRepository;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public webhook ingestion. The capability token is the credential: it is hashed
 * before lookup and never logged. Signature-verified webhooks are deferred, so a
 * trigger configured with {@code requireSignature: true} fails closed with
 * {@code 401 WEBHOOK_SIGNATURE_INVALID}.
 */
@Service
public class WebhookIngestionService {

    private final WorkflowTriggerRepository triggerRepository;
    private final TriggerService triggerService;
    private final ObjectMapper objectMapper;
    private final ExecutionProperties properties;

    public WebhookIngestionService(
            WorkflowTriggerRepository triggerRepository,
            TriggerService triggerService,
            ObjectMapper objectMapper,
            ExecutionProperties properties) {
        this.triggerRepository = Objects.requireNonNull(triggerRepository, "triggerRepository");
        this.triggerService = Objects.requireNonNull(triggerService, "triggerService");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.properties = Objects.requireNonNull(properties, "properties");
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
        if (!isJsonContentType(contentType)) {
            throw new TrigridException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }
        byte[] safeBody = body == null ? new byte[0] : body;
        if (safeBody.length > properties.webhookMaxPayloadBytes()) {
            throw new TrigridException(ErrorCode.PAYLOAD_TOO_LARGE);
        }
        JsonNode payload;
        try {
            payload = objectMapper.readTree(safeBody);
        } catch (IOException ex) {
            throw new TrigridException(
                    ErrorCode.MALFORMED_JSON, ErrorCode.MALFORMED_JSON.defaultMessage(), ex);
        }
        if (payload == null) {
            throw new TrigridException(ErrorCode.MALFORMED_JSON);
        }

        if (token == null || token.isBlank()) {
            throw new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND);
        }
        String tokenHash = WebhookTokenService.hash(token);
        WorkflowTrigger trigger = triggerRepository
                .findByWebhookTokenHash(tokenHash)
                .orElseThrow(() -> new TrigridException(ErrorCode.WEBHOOK_NOT_FOUND));

        Workflow workflow = trigger.getWorkflow();
        if (workflow == null
                || !trigger.isEnabled()
                || workflow.getStatus() != WorkflowStatus.ACTIVE
                || workflow.getActiveVersion() == null) {
            throw new TrigridException(ErrorCode.WORKFLOW_NOT_ACTIVE);
        }

        if (requiresSignature(trigger)) {
            throw new TrigridException(ErrorCode.WEBHOOK_SIGNATURE_INVALID);
        }

        String idempotencyKey = eventId == null || eventId.isBlank() ? null : eventId.trim();
        return triggerService.fire(new TriggerService.TriggerRequest(
                workflow.getId(), "WEBHOOK", payload, idempotencyKey, workflow.getOwnerId(), null));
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
