package com.olivesmart.gateway.filter;

import com.olivesmart.gateway.config.GatewayProperties;
import com.olivesmart.gateway.security.GatewaySecurityConfig;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-instance token-bucket rate limiter requiring no external Redis dependency.
 * Returns HTTP 429 Too Many Requests with Retry-After when the configured burst is exceeded.
 * For multi-instance horizontal scaling, replace or supplement with a Redis-backed limiter.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitWebFilter implements WebFilter {

    private static final int MAX_TRACKED_BUCKETS = 10_000;

    private final GatewayProperties properties;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitWebFilter(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        GatewayProperties.RateLimit cfg = properties.rateLimit();
        if (cfg == null || !cfg.enabled()) {
            return chain.filter(exchange);
        }

        // Do not rate-limit health probes or CORS preflight requests
        String path = exchange.getRequest().getURI().getPath();
        if (HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())
                || (path != null && path.startsWith("/actuator/health"))) {
            return chain.filter(exchange);
        }

        double rps = cfg.requestsPerSecond() > 0 ? cfg.requestsPerSecond() : 40.0;
        int burst = cfg.burstCapacity() > 0 ? cfg.burstCapacity() : 80;

        if (buckets.size() > MAX_TRACKED_BUCKETS) {
            buckets.clear();
        }

        String key = resolveClientKey(exchange);
        TokenBucket bucket = buckets.computeIfAbsent(key, k -> new TokenBucket(burst, rps));
        if (!bucket.tryConsume()) {
            exchange.getResponse().getHeaders().set("Retry-After", "1");
            return GatewaySecurityConfig.writeJsonError(
                    exchange,
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too Many Requests",
                    "Rate limit exceeded; please retry shortly"
            );
        }

        return chain.filter(exchange);
    }

    public void reset() {
        buckets.clear();
    }

    private static String resolveClientKey(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }
        return "unknown";
    }

    private static final class TokenBucket {
        private final double capacity;
        private final double refillPerNano;
        private double tokens;
        private long lastRefillNanos;

        TokenBucket(int capacity, double requestsPerSecond) {
            this.capacity = capacity;
            this.refillPerNano = requestsPerSecond / 1_000_000_000.0;
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
        }

        synchronized boolean tryConsume() {
            long now = System.nanoTime();
            long elapsed = Math.max(0L, now - lastRefillNanos);
            tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
            lastRefillNanos = now;
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return true;
            }
            return false;
        }
    }
}
