package com.trigrid.notification;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists in-app notifications created by workflow nodes. Titles are capped
 * at the column width (150) so an over-long configured title truncates
 * instead of failing the insert.
 */
@Service
public class NotificationService {

    static final int MAX_TITLE_CHARS = 150;

    private final NotificationRepository repository;

    public NotificationService(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Transactional
    public Notification create(UUID userId, UUID executionId, String nodeId, String title, String message) {
        String safeTitle = title == null ? "" : title.trim();
        if (safeTitle.length() > MAX_TITLE_CHARS) {
            safeTitle = safeTitle.substring(0, MAX_TITLE_CHARS);
        }
        Notification notification = new Notification(
                userId, executionId, nodeId, safeTitle, message == null ? "" : message);
        return repository.saveAndFlush(notification);
    }
}
