package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Owner-scoped JSON record used by the {@code ACTION_DATABASE} handler,
 * mapped to {@code trigrid.records}.
 */
@Entity
@Table(
        name = "records",
        schema = "trigrid",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_records_owner_collection_key",
                columnNames = {"owner_id", "collection", "record_key"}))
public class StoredRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "collection", nullable = false, length = 80, updatable = false)
    private String collection;

    @Column(name = "record_key", nullable = false, length = 255, updatable = false)
    private String recordKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "data", nullable = false, columnDefinition = "jsonb")
    private JsonNode data;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StoredRecord() {
        // Required by JPA.
    }

    public StoredRecord(UUID ownerId, String collection, String recordKey, JsonNode data) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.collection = Objects.requireNonNull(collection, "collection");
        this.recordKey = Objects.requireNonNull(recordKey, "recordKey");
        this.data = Objects.requireNonNull(data, "data").deepCopy();
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (data == null) {
            data = Execution.emptyPayload();
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void updateData(JsonNode data) {
        this.data = Objects.requireNonNull(data, "data").deepCopy();
    }

    public UUID getId() {
        return id;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public String getCollection() {
        return collection;
    }

    public String getRecordKey() {
        return recordKey;
    }

    public JsonNode getData() {
        return data == null ? null : data.deepCopy();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
