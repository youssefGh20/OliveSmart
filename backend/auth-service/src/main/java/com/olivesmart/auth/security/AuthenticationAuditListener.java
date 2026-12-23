package com.olivesmart.auth.security;

import com.olivesmart.auth.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;

/**
 * Audits interactive login successes/failures and OAuth2 client authentication failures
 * without logging passwords, secrets, tokens, or authorization codes.
 */
@Component
public class AuthenticationAuditListener {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationAuditListener.class);

    private final AuditService auditService;

    public AuthenticationAuditListener(AuditService auditService) {
        this.auditService = auditService;
    }

    @EventListener
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
        Authentication auth = event.getAuthentication();
        if (auth instanceof UsernamePasswordAuthenticationToken) {
            safeRecord("AUTH_LOGIN_SUCCESS", auth.getName(), auth.getName(),
                    Map.of("mechanism", "form_login"));
        }
    }

    @EventListener
    public void onAuthenticationFailure(AbstractAuthenticationFailureEvent event) {
        Authentication auth = event.getAuthentication();
        String reason = event.getException().getClass().getSimpleName();

        if (auth instanceof UsernamePasswordAuthenticationToken) {
            String attempted = auth.getName() == null ? "unknown" : auth.getName().trim().toLowerCase(Locale.ROOT);
            safeRecord("AUTH_LOGIN_FAILURE", attempted, attempted,
                    Map.of("mechanism", "form_login", "reason", reason));
        } else if (auth instanceof OAuth2ClientAuthenticationToken) {
            String clientId = auth.getName() == null ? "unknown" : auth.getName();
            safeRecord("OAUTH2_CLIENT_AUTH_FAILURE", clientId, clientId,
                    Map.of("reason", reason));
        }
    }

    private void safeRecord(String eventType, String actorId, String targetId, Map<String, Object> details) {
        try {
            auditService.recordDetached(eventType, actorId, targetId, details);
        } catch (Exception ex) {
            log.warn("Failed to persist authentication audit event {}", eventType);
        }
    }
}
