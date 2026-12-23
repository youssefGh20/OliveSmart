package com.olivesmart.gateway.filter;

import com.olivesmart.gateway.security.GatewaySecurityConfig;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Earliest-stage defensive filter that:
 * 1. Rejects path traversal, percent-encoded slashes/dots, semicolon matrix bypasses, and any
 *    attempt to access /internal/**, /eureka/**, or /config/** — even with a valid user JWT.
 * 2. Strips client-supplied spoofable identity headers before downstream forwarding.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PathSecurityWebFilter implements WebFilter {

    private static final List<String> UNTRUSTED_IDENTITY_HEADERS = List.of(
            "X-User-Id",
            "X-User-Roles",
            "X-User-Areas",
            "X-Roles",
            "X-Authenticated-User",
            "X-Forwarded-User"
    );

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String rawPath = exchange.getRequest().getURI().getRawPath();
        if (isForbiddenOrSuspiciousPath(rawPath)) {
            return GatewaySecurityConfig.writeJsonError(
                    exchange,
                    HttpStatus.FORBIDDEN,
                    "Forbidden",
                    "Access to internal or malformed path is forbidden"
            );
        }

        ServerHttpRequest sanitizedRequest = exchange.getRequest().mutate()
                .headers(headers -> UNTRUSTED_IDENTITY_HEADERS.forEach(headers::remove))
                .build();

        return chain.filter(exchange.mutate().request(sanitizedRequest).build());
    }

    static boolean isForbiddenOrSuspiciousPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return false;
        }
        String lowerRaw = rawPath.toLowerCase(Locale.ROOT);
        // Reject encoded path separators, traversal, backslashes, null bytes, or matrix parameters
        if (lowerRaw.contains("%2f") || lowerRaw.contains("%5c") || lowerRaw.contains("%2e")
                || lowerRaw.contains("%00") || lowerRaw.contains("..")
                || lowerRaw.contains("\\") || lowerRaw.contains(";") || lowerRaw.contains("//")) {
            return true;
        }

        String decoded;
        try {
            decoded = URLDecoder.decode(rawPath, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            return true;
        }

        if (decoded.contains("..") || decoded.contains("\\") || decoded.contains(";")) {
            return true;
        }

        return decoded.equals("/internal") || decoded.startsWith("/internal/")
                || decoded.contains("/internal/")
                || decoded.equals("/eureka") || decoded.startsWith("/eureka/")
                || decoded.equals("/config") || decoded.startsWith("/config/");
    }
}
