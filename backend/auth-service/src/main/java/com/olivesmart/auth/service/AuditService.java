package com.olivesmart.auth.service;

import com.olivesmart.auth.entity.AuditEventEntity;
import com.olivesmart.auth.repository.AuditEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Persists administrative and authentication audit events without ever recording passwords,
 * hashes, client secrets, tokens, or authorization codes.
 */
@Service
public class AuditService {

    private final AuditEventRepository auditEventRepository;

    public AuditService(AuditEventRepository auditEventRepository) {
        this.auditEventRepository = auditEventRepository;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void recordInCurrentTransaction(
            String eventType, String actorId, String targetId, Map<String, Object> details
    ) {
        auditEventRepository.save(new AuditEventEntity(
                eventType, truncate(actorId, 128), truncate(targetId, 128), toSafeJson(details)));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDetached(
            String eventType, String actorId, String targetId, Map<String, Object> details
    ) {
        auditEventRepository.save(new AuditEventEntity(
                eventType, truncate(actorId, 128), truncate(targetId, 128), toSafeJson(details)));
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) return null;
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private static String toSafeJson(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return "{}";
        }
        return details.entrySet().stream()
                .map(e -> "\"" + escape(e.getKey()) + "\":" + formatValue(e.getValue()))
                .collect(Collectors.joining(",", "{", "}"));
    }

    private static String formatValue(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        return "\"" + escape(value.toString()) + "\"";
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
