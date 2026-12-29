package com.trigrid.security;

import com.trigrid.auth.JwtService;
import com.trigrid.auth.JwtService.ParsedJwt;
import com.trigrid.auth.JwtValidationException;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.common.security.OrganizationContextHolder;
import com.trigrid.user.UserAccountView;
import com.trigrid.user.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests carrying {@code Authorization: Bearer <token>}.
 *
 * <p>Verifies signature, algorithm, issuer, and expiry through {@link JwtService}; then
 * reloads the account to confirm it still exists and is enabled. Failures produce a
 * generic 401 envelope and never continue the chain.</p>
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserService userService;
    private final SecurityErrorWriter errorWriter;

    public JwtAuthenticationFilter(
            JwtService jwtService, UserService userService, SecurityErrorWriter errorWriter) {
        this.jwtService = jwtService;
        this.userService = userService;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            reject(response, ErrorCode.TOKEN_INVALID);
            return;
        }

        try {
            ParsedJwt parsed = jwtService.parseAccessToken(token);
            Optional<UserAccountView> maybeAccount = userService.findAccountById(parsed.userId());
            if (maybeAccount.isEmpty() || !maybeAccount.get().enabled()) {
                reject(response, ErrorCode.TOKEN_INVALID);
                return;
            }

            UserAccountView account = maybeAccount.get();
            AuthenticatedUser principal = new AuthenticatedUser(account.id(), account.role());
            var authentication = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            // Phase 10: copy the (non-secret) active organization header; membership
            // is re-verified by backend services on every operation.
            OrganizationContextHolder.set(parseOrganizationHeader(request));
            try {
                filterChain.doFilter(request, response);
            } finally {
                OrganizationContextHolder.clear();
            }
        } catch (JwtValidationException ex) {
            reject(response, ex.errorCode());
        }
    }

    private static java.util.UUID parseOrganizationHeader(HttpServletRequest request) {
        String raw = request.getHeader("X-Organization-Id");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return java.util.UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            // Invalid header values are ignored here; services resolve to the
            // default organization. Membership failures surface as 404s there.
            return null;
        }
    }

    private void reject(HttpServletResponse response, ErrorCode code) throws IOException {
        SecurityContextHolder.clearContext();
        errorWriter.write(response, code);
    }
}
