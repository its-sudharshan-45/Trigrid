package com.trigrid.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Trigger configuration attached to a workflow, mapped to
 * {@code trigrid.workflow_triggers}.
 *
 * <p>A webhook token is represented only by its SHA-256 hex digest in the
 * {@code CHAR(64)} column; plaintext tokens are never persisted. Optional HMAC
 * secrets are stored encrypted by the caller.</p>
 */
@Entity
@Table(name = "workflow_triggers", schema = "trigrid")
public class WorkflowTrigger {

    private static final String DEFAULT_TIMEZONE = "UTC";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workflow_id", nullable = false, updatable = false)
    private Workflow workflow;

    @Column(name = "node_id", nullable = false, length = 64)
    private String nodeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private WorkflowTriggerType type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config", nullable = false, columnDefinition = "jsonb")
    private JsonNode config;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "webhook_token_hash", length = 64)
    private String webhookTokenHash;

    @Column(name = "webhook_secret_enc", columnDefinition = "text")
    private String webhookSecretEnc;

    @Column(name = "cron_expression", length = 100)
    private String cronExpression;

    @Column(name = "timezone", length = 50)
    private String timezone = DEFAULT_TIMEZONE;

    @Column(name = "event_name", length = 80)
    private String eventName;

    @Column(name = "next_fire_at")
    private Instant nextFireAt;

    @Column(name = "last_fired_at")
    private Instant lastFiredAt;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WorkflowTrigger() {
        // Required by JPA.
    }

    public WorkflowTrigger(
            Workflow workflow,
            String nodeId,
            WorkflowTriggerType type,
            JsonNode config) {
        this.workflow = Objects.requireNonNull(workflow, "workflow");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.type = Objects.requireNonNull(type, "type");
        this.config = copyConfig(config);
    }

    public void updateConfig(JsonNode config) {
        this.config = copyConfig(config);
    }

    public void updateDetails(
            String nodeId, WorkflowTriggerType type, JsonNode config) {
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.type = Objects.requireNonNull(type, "type");
        this.config = copyConfig(config);
    }

    public void updateWebhookCredentials(String tokenHash, String encryptedSecret) {
        this.webhookTokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
        this.webhookSecretEnc = encryptedSecret;
    }

    public void clearWebhookCredentials() {
        this.webhookTokenHash = null;
        this.webhookSecretEnc = null;
    }

    public void updateSchedule(String cronExpression, String timezone, Instant nextFireAt) {
        this.cronExpression = cronExpression;
        this.timezone = timezone == null || timezone.isBlank() ? DEFAULT_TIMEZONE : timezone;
        this.nextFireAt = nextFireAt;
    }

    public void clearSchedule() {
        this.cronExpression = null;
        this.timezone = DEFAULT_TIMEZONE;
        this.nextFireAt = null;
    }

    public void updateAppEvent(String eventName) {
        this.eventName = Objects.requireNonNull(eventName, "eventName");
    }

    public void clearAppEvent() {
        this.eventName = null;
    }

    public void enable() {
        this.enabled = true;
    }

    public void disable() {
        this.enabled = false;
    }

    public void recordFiring(Instant firedAt, Instant nextFireAt) {
        this.lastFiredAt = Objects.requireNonNull(firedAt, "firedAt");
        this.nextFireAt = nextFireAt;
    }

    private static JsonNode copyConfig(JsonNode config) {
        if (config == null) {
            return JsonNodeFactory.instance.objectNode();
        }
        return config.deepCopy();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (config == null) {
            config = JsonNodeFactory.instance.objectNode();
        }
        if (timezone == null || timezone.isBlank()) {
            timezone = DEFAULT_TIMEZONE;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Workflow getWorkflow() {
        return workflow;
    }

    public String getNodeId() {
        return nodeId;
    }

    public WorkflowTriggerType getType() {
        return type;
    }

    public JsonNode getConfig() {
        return config;
    }

    public String getWebhookTokenHash() {
        return webhookTokenHash;
    }

    public String getWebhookSecretEnc() {
        return webhookSecretEnc;
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public String getTimezone() {
        return timezone;
    }

    public String getEventName() {
        return eventName;
    }

    public Instant getNextFireAt() {
        return nextFireAt;
    }

    public Instant getLastFiredAt() {
        return lastFiredAt;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
