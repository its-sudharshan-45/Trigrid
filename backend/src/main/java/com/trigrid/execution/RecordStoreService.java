package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-scoped JSON record storage used by {@code ACTION_DATABASE}.
 * Every query binds the owner ID, so records can never cross tenant boundaries.
 */
@Service
public class RecordStoreService {

    public static final long MAX_RECORDS_PER_USER = 10_000;

    private final StoredRecordRepository recordRepository;
    private final ExecutionPayloadProcessor payloadProcessor;

    public RecordStoreService(
            StoredRecordRepository recordRepository, ExecutionPayloadProcessor payloadProcessor) {
        this.recordRepository = Objects.requireNonNull(recordRepository, "recordRepository");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
    }

    @Transactional(readOnly = true)
    public Optional<JsonNode> read(UUID ownerId, String collection, String recordKey) {
        return recordRepository
                .findByOwnerIdAndCollectionAndRecordKey(ownerId, collection, recordKey)
                .map(StoredRecord::getData);
    }

    @Transactional
    public JsonNode upsert(UUID ownerId, String collection, String recordKey, JsonNode fields) {
        JsonNode safeData = fields == null || fields.isNull()
                ? JsonNodeFactory.instance.objectNode()
                : fields.deepCopy();
        Optional<StoredRecord> existing = recordRepository
                .findByOwnerIdAndCollectionAndRecordKey(ownerId, collection, recordKey);
        if (existing.isEmpty() && recordRepository.countByOwnerId(ownerId) >= MAX_RECORDS_PER_USER) {
            throw new RecordLimitExceededException("Record limit reached for this user.");
        }
        StoredRecord record = existing.orElseGet(() -> new StoredRecord(ownerId, collection, recordKey, safeData));
        record.updateData(safeData);
        StoredRecord saved = recordRepository.saveAndFlush(record);
        return payloadProcessor.prepareNode(saved.getData());
    }

    @Transactional
    public int delete(UUID ownerId, String collection, String recordKey) {
        return recordRepository
                .findByOwnerIdAndCollectionAndRecordKey(ownerId, collection, recordKey)
                .map(record -> {
                    recordRepository.delete(record);
                    recordRepository.flush();
                    return 1;
                })
                .orElse(0);
    }
}
