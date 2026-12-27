package com.trigrid.oauth;

import java.net.URI;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 8: public provider callback (state-protected, JWT not required because
 * the provider redirect carries no Trigrid JWT). Always redirects to the
 * frontend integrations page with a generic outcome parameter only.
 */
@Slf4j
@RestController
@RequestMapping("/api/oauth")
public class OAuthCallbackController {

    private final OAuthCallbackService callbackService;
    private final OAuthFlowService flowService;

    public OAuthCallbackController(OAuthCallbackService callbackService, OAuthFlowService flowService) {
        this.callbackService = callbackService;
        this.flowService = flowService;
    }

    @GetMapping("/callback/{provider}")
    public ResponseEntity<Void> callback(
            @PathVariable String provider,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String error) {
        Optional<OAuthProvider> parsed = OAuthProvider.fromKey(provider);
        String base = flowService.frontendBaseUrl();
        String key = parsed.map(OAuthProvider::key).orElse("unknown");
        boolean ok = false;
        if (parsed.isPresent() && error == null) {
            try {
                callbackService.handleCallback(parsed.get(), code, state);
                ok = true;
            } catch (RuntimeException ex) {
                log.warn("OAuth callback rejected provider={} errorType={}", key, ex.getClass().getSimpleName());
            }
        }
        String location = base + "/integrations?oauth=" + (ok ? "success" : "error")
                + "&provider=" + key + (ok ? "" : "&error=oauth_failed");
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, URI.create(location).toString())
                .build();
    }
}
