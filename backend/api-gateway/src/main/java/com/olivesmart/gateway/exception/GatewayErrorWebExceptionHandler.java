package com.olivesmart.gateway.exception;

import com.olivesmart.gateway.security.GatewaySecurityConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.cloud.gateway.support.NotFoundException;
import org.springframework.cloud.gateway.support.TimeoutException;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.UnknownHostException;

/**
 * Produces sanitized JSON error responses for Gateway routing/upstream failures without leaking
 * internal hostnames, stack traces, or backend credentials. Never fabricates fallback business data.
 */
@Component
@Order(-2)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        if (ex instanceof NotFoundException
                || hasCause(ex, ConnectException.class)
                || hasCause(ex, UnknownHostException.class)) {
            log.warn("Upstream service unavailable for path={}: {}",
                    exchange.getRequest().getURI().getPath(), ex.getClass().getSimpleName());
            return GatewaySecurityConfig.writeJsonError(
                    exchange,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Service Unavailable",
                    "Requested backend service is currently unavailable"
            );
        }

        if (ex instanceof TimeoutException || hasCause(ex, io.netty.handler.timeout.TimeoutException.class)) {
            log.warn("Upstream request timed out for path={}", exchange.getRequest().getURI().getPath());
            return GatewaySecurityConfig.writeJsonError(
                    exchange,
                    HttpStatus.GATEWAY_TIMEOUT,
                    "Gateway Timeout",
                    "Upstream service did not respond in time"
            );
        }

        if (ex instanceof ResponseStatusException rse) {
            HttpStatus status = HttpStatus.resolve(rse.getStatusCode().value());
            if (status == null) {
                status = HttpStatus.INTERNAL_SERVER_ERROR;
            }
            String message = status == HttpStatus.NOT_FOUND
                    ? "Endpoint not found"
                    : status == HttpStatus.SERVICE_UNAVAILABLE
                    ? "Requested backend service is currently unavailable"
                    : status.getReasonPhrase();
            return GatewaySecurityConfig.writeJsonError(exchange, status, status.getReasonPhrase(), message);
        }

        log.error("Unexpected gateway error for path={}: {}",
                exchange.getRequest().getURI().getPath(), ex.getClass().getSimpleName());
        return GatewaySecurityConfig.writeJsonError(
                exchange,
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected gateway error occurred"
        );
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> target) {
        Throwable current = ex;
        while (current != null) {
            if (target.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
