package com.trigrid.action.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.action.ActionContext;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.notification.Notification;
import com.trigrid.notification.NotificationService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class NotificationHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID EXECUTION = UUID.randomUUID();

    @Test
    void createsNotificationForOwnerAndReturnsId() throws Exception {
        NotificationService service = mock(NotificationService.class);
        UUID notificationId = UUID.randomUUID();
        when(service.create(OWNER, EXECUTION, "node_1", "Deploy done", "Version 3 is live"))
                .thenReturn(new Notification(OWNER, EXECUTION, "node_1", "Deploy done", "Version 3 is live") {
                    @Override
                    public UUID getId() {
                        return notificationId;
                    }
                });
        NotificationHandler handler = new NotificationHandler(service);

        var config = objectMapper.readTree("""
                {"title":"Deploy done","message":"Version 3 is live"}
                """);
        handler.validate(config);
        var result = handler.execute(
                new ActionContext(config, EXECUTION, "node_1", EXECUTION + ":node_1", OWNER, Map.of()));

        assertThat(result.waiting()).isFalse();
        assertThat(result.output()).containsEntry("notificationId", notificationId.toString());
        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        verify(service).create(org.mockito.ArgumentMatchers.eq(OWNER),
                org.mockito.ArgumentMatchers.eq(EXECUTION),
                org.mockito.ArgumentMatchers.eq("node_1"), title.capture(),
                org.mockito.ArgumentMatchers.eq("Version 3 is live"));
        assertThat(title.getValue()).isEqualTo("Deploy done");
    }

    @Test
    void validateRequiresTitleAndMessage() throws Exception {
        NotificationHandler handler = new NotificationHandler(mock(NotificationService.class));
        assertThatThrownBy(() -> handler.validate(objectMapper.readTree("{\"message\":\"Body\"}")))
                .isInstanceOf(InvalidNodeConfigException.class)
                .hasMessageContaining("'title' is required");
        assertThatThrownBy(() -> handler.validate(objectMapper.readTree("{\"title\":\"T\",\"message\":\" \"}")))
                .isInstanceOf(InvalidNodeConfigException.class)
                .hasMessageContaining("'message' is required");
    }
}
