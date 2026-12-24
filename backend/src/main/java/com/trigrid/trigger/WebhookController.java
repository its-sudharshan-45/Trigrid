package com.trigrid.trigger;

import com.trigrid.common.response.ApiResponse;
import com.trigrid.trigger.dto.ExecutionStartedResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/webhooks/{token}} — public endpoint authenticated by the
 * capability token itself (see {@link WebhookIngestionService}).
 */
@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final WebhookIngestionService ingestionService;

    public WebhookController(WebhookIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @PostMapping("/{token}")
    public ResponseEntity<ApiResponse<ExecutionStartedResponse>> receive(
            @PathVariable String token,
            HttpServletRequest request,
            @RequestHeader(value = "X-Trigrid-Event-Id", required = false) String eventId)
            throws IOException {
        byte[] body = ingestionService.readBounded(request.getInputStream());
        TriggerService.ExecutionCreationResult result = ingestionService.ingest(
                token, body, request.getContentType(), eventId);
        ExecutionStartedResponse data = new ExecutionStartedResponse(
                result.executionId(), result.status(), result.duplicate());
        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(ApiResponse.ok(data));
    }
}
