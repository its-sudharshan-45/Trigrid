package com.trigrid.trigger;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.trigger.dto.ExecutionStartedResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST|GET /api/webhooks/{token}} — public endpoint authenticated by the
 * capability token itself (see {@link WebhookIngestionService}). GET requests
 * carry their data in query parameters; POST requests carry a JSON body.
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
        TriggerService.ExecutionCreationResult result = ingestionService.ingest(token,
                new WebhookIngestionService.WebhookDelivery(
                        "POST", body, request.getContentType(), eventId,
                        request.getHeader("X-Trigrid-Timestamp"),
                        request.getHeader("X-Trigrid-Signature"),
                        collectHeaders(request), queryObject(request), request.getQueryString(),
                        request.getRemoteAddr()));
        return respond(result);
    }

    @GetMapping("/{token}")
    public ResponseEntity<ApiResponse<ExecutionStartedResponse>> receiveGet(
            @PathVariable String token,
            HttpServletRequest request,
            @RequestHeader(value = "X-Trigrid-Event-Id", required = false) String eventId) {
        TriggerService.ExecutionCreationResult result = ingestionService.ingest(token,
                new WebhookIngestionService.WebhookDelivery(
                        "GET", new byte[0], request.getContentType(), eventId,
                        request.getHeader("X-Trigrid-Timestamp"),
                        request.getHeader("X-Trigrid-Signature"),
                        collectHeaders(request), queryObject(request), request.getQueryString(),
                        request.getRemoteAddr()));
        return respond(result);
    }

    private static ResponseEntity<ApiResponse<ExecutionStartedResponse>> respond(
            TriggerService.ExecutionCreationResult result) {
        ExecutionStartedResponse data = new ExecutionStartedResponse(
                result.executionId(), result.status(), result.duplicate());
        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(ApiResponse.ok(data));
    }

    private static Map<String, List<String>> collectHeaders(HttpServletRequest request) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name, java.util.Collections.list(request.getHeaders(name)));
            }
        }
        return headers;
    }

    private static ObjectNode queryObject(HttpServletRequest request) {
        ObjectNode query = JsonNodeFactory.instance.objectNode();
        request.getParameterMap().forEach((name, values) -> {
            if (values == null || values.length == 0) {
                query.put(name, "");
            } else if (values.length == 1) {
                query.put(name, values[0]);
            } else {
                ArrayNode array = JsonNodeFactory.instance.arrayNode();
                for (String value : values) {
                    array.add(value);
                }
                query.set(name, array);
            }
        });
        return query;
    }
}
