package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.util.SensitiveJsonMasker;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Phase 7: best-effort recording of inbound/outbound integration requests.
 * Recording never breaks execution: failures are swallowed and logged without
 * secret material. All stored text is masked and truncated.
 */
@Slf4j
@Service
public class IntegrationRequestRecorder {

    static final int MAX_URL_CHARS = 2048;
    static final int MAX_ERROR_CHARS = 500;
    static final int MAX_SNIPPET_CHARS = 4096;

    private static final Pattern SENSITIVE_QUERY =
            Pattern.compile("(?i)(password|secret|token|apikey|api_key|authorization|credential|signature)=([^&]*)");

    private final IntegrationRequestRepository repository;
    private final SensitiveJsonMasker masker;
    private final TransactionTemplate requiresNew;

    public IntegrationRequestRecorder(
            IntegrationRequestRepository repository, SensitiveJsonMasker masker) {
        this(repository, masker, null);
    }

    @Autowired
    public IntegrationRequestRecorder(
            IntegrationRequestRepository repository,
            SensitiveJsonMasker masker,
            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.masker = masker;
        this.requiresNew = transactionManager == null ? null : new TransactionTemplate(transactionManager);
        if (this.requiresNew != null) {
            this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }
    }

    public void record(IntegrationRequestRecord raw) {
        record(raw, null);
    }

    /** Phase 8: record a connector call against its connected account. */
    public void record(IntegrationRequestRecord raw, java.util.UUID connectedAccountId) {
        if (raw == null || raw.ownerId() == null) {
            return;
        }
        // The write runs in its own REQUIRES_NEW transaction and the catch is
        // OUTSIDE it: catching a flush failure inside a @Transactional method
        // would leave that transaction rollback-only, and the commit would
        // then surface UnexpectedRollbackException to the caller — breaking
        // the "recording never breaks execution" contract above.
        try {
            Runnable write = () -> {
                IntegrationRequestRecord safe = sanitize(raw);
                IntegrationRequest entity = new IntegrationRequest(safe);
                entity.setConnectedAccountId(connectedAccountId);
                repository.saveAndFlush(entity);
            };
            if (requiresNew != null) {
                requiresNew.executeWithoutResult(status -> write.run());
            } else {
                write.run();
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to record integration request kind={} ownerId={} errorType={}",
                    raw.kind(), raw.ownerId(), ex.getClass().getSimpleName());
        }
    }

    @Transactional(readOnly = true)
    public Page<IntegrationRequest> list(
            java.util.UUID ownerId, String direction, java.util.UUID workflowId,
            java.util.UUID executionId, Pageable pageable) {
        if (executionId != null) {
            return repository.findByOwnerIdAndExecutionIdOrderByCreatedAtDesc(ownerId, executionId, pageable);
        }
        if (workflowId != null) {
            return repository.findByOwnerIdAndWorkflowIdOrderByCreatedAtDesc(ownerId, workflowId, pageable);
        }
        if (direction != null && !direction.isBlank()) {
            return repository.findByOwnerIdAndDirectionOrderByCreatedAtDesc(
                    ownerId, direction.trim().toUpperCase(Locale.ROOT), pageable);
        }
        return repository.findByOwnerIdOrderByCreatedAtDesc(ownerId, pageable);
    }

    IntegrationRequestRecord sanitize(IntegrationRequestRecord r) {
        JsonNode safeHeaders = r.headers() == null ? null : masker.maskNode(r.headers());
        return new IntegrationRequestRecord(
                r.ownerId(), r.direction(), r.kind(), r.workflowId(), r.executionId(), r.nodeId(),
                r.integrationId(), truncate(upper(r.method()), 10), maskUrl(r.url()),
                r.statusCode(), r.success(), r.duplicate(),
                truncate(r.errorCode(), 60), truncate(maskText(r.errorMessage()), MAX_ERROR_CHARS),
                truncate(maskText(r.responseBodySnippet()), MAX_SNIPPET_CHARS),
                r.durationMs(), Math.max(1, r.attempt()), safeHeaders);
    }

    static String maskUrl(String url) {
        if (url == null) {
            return null;
        }
        String masked = SENSITIVE_QUERY.matcher(url).replaceAll("$1=***");
        try {
            URI uri = new URI(masked);
            if (uri.getRawUserInfo() != null) {
                masked = new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(),
                        uri.getPath(), uri.getRawQuery(), uri.getRawFragment()).toString();
            }
        } catch (Exception ignored) {
            // Keep the query-masked text.
        }
        return truncate(masked, MAX_URL_CHARS);
    }

    private String maskText(String text) {
        if (text == null) {
            return null;
        }
        JsonNode masked = masker.maskNode(maskerValue(text));
        return masked == null ? text : masked.asText(text);
    }

    private com.fasterxml.jackson.databind.node.TextNode maskerValue(String text) {
        return new com.fasterxml.jackson.databind.node.TextNode(text);
    }

    private static String upper(String value) {
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
