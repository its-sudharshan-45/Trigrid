package com.trigrid.execution;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence access for owner-scoped JSON records. */
public interface StoredRecordRepository extends JpaRepository<StoredRecord, UUID> {

    Optional<StoredRecord> findByOwnerIdAndCollectionAndRecordKey(
            UUID ownerId, String collection, String recordKey);

    long countByOwnerId(UUID ownerId);
}
