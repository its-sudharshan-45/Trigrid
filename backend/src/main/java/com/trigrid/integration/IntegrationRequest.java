package com.trigrid.integration;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Phase 7: one inbound webhook delivery or outbound HTTP call, recorded for
 * debugging. Bodies are never stored in full; only a masked, truncated
 * snippet of failed outbound responses is kept.
 */
@Entity
@Table(name = "integration_requests", schema = "trigrid")
public class IntegrationRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "direction", nullable = false, length = 10)
    private String direction;

    @Column(name = "kind", nullable = false, length = 30)
    private String kind;

    @Column(name = "workflow_id", updatable = false)
    private UUID workflowId;

    @Column(name = "execution_id", updatable = false)
    private UUID executionId;

    @Column(name = "node_id", length = 64)
    private String nodeId;

    @Column(name = "integration_id")
    private UUID integrationId;

    /** Phase 8: connected account that produced this call (null for Phase 7 kinds). */
    @Column(name = "connected_account_id")
    private UUID connectedAccountId;

    @Column(name = "method", length = 10)
    private String method;

    @Column(name = "url", columnDefinition = "text")
    private String url;

    @Column(name = "status_code")
    private Integer statusCode;

    @Column(name = "success", nullable = false)
    private boolean success;

    @Column(name = "duplicate", nullable = false)
    private boolean duplicate;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "response_body_snippet", columnDefinition = "text")
    private String responseBodySnippet;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "attempt", nullable = false)
    private int attempt = 1;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "headers", columnDefinition = "jsonb")
    private JsonNode headers;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IntegrationRequest() {}

    public IntegrationRequest(IntegrationRequestRecord r) {
        this.ownerId = r.ownerId();
        this.direction = r.direction();
        this.kind = r.kind();
        this.workflowId = r.workflowId();
        this.executionId = r.executionId();
        this.nodeId = r.nodeId();
        this.integrationId = r.integrationId();
        this.method = r.method();
        this.url = r.url();
        this.statusCode = r.statusCode();
        this.success = r.success();
        this.duplicate = r.duplicate();
        this.errorCode = r.errorCode();
        this.errorMessage = r.errorMessage();
        this.responseBodySnippet = r.responseBodySnippet();
        this.durationMs = r.durationMs();
        this.attempt = Math.max(1, r.attempt());
        this.headers = r.headers() == null ? null : r.headers().deepCopy();
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public String getDirection() { return direction; }
    public String getKind() { return kind; }
    public UUID getWorkflowId() { return workflowId; }
    public UUID getExecutionId() { return executionId; }
    public String getNodeId() { return nodeId; }
    public UUID getIntegrationId() { return integrationId; }
    public UUID getConnectedAccountId() { return connectedAccountId; }
    void setConnectedAccountId(UUID connectedAccountId) { this.connectedAccountId = connectedAccountId; }
    public String getMethod() { return method; }
    public String getUrl() { return url; }
    public Integer getStatusCode() { return statusCode; }
    public boolean isSuccess() { return success; }
    public boolean isDuplicate() { return duplicate; }
    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public String getResponseBodySnippet() { return responseBodySnippet; }
    public Long getDurationMs() { return durationMs; }
    public int getAttempt() { return attempt; }
    public JsonNode getHeaders() { return headers == null ? null : headers.deepCopy(); }
    public Instant getCreatedAt() { return createdAt; }
}
