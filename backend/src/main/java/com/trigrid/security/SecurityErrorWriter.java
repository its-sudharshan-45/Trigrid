package com.trigrid.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.response.ApiResponse.ErrorDetail;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.MediaType;

/**
 * Writes the standard error envelope directly to the servlet response for failures that
 * happen inside the security filter chain (before a controller advice can run).
 */
public class SecurityErrorWriter {

    private final ObjectMapper objectMapper;

    public SecurityErrorWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String traceId = MDC.get("traceId");
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().substring(0, 12);
        }
        ApiResponse<Void> body = ApiResponse.error(
                new ErrorDetail(code.name(), code.defaultMessage(), null, traceId));
        objectMapper.writeValue(response.getWriter(), body);
    }
}
