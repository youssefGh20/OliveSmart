package com.olivesmart.analysis.messaging;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.olivesmart.analysis.entity.DatasetCatalogEntity;
import com.olivesmart.analysis.entity.InboxEventEntity;
import com.olivesmart.analysis.repository.DatasetCatalogRepository;
import com.olivesmart.analysis.repository.InboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Idempotently consumes dataset.imported.v1 events and updates the local dataset_catalog projection.
 * Never automatically launches an analysis run.
 */
@Component
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class DatasetImportedListener {

    private static final Logger log = LoggerFactory.getLogger(DatasetImportedListener.class);

    private final InboxEventRepository inboxRepository;
    private final DatasetCatalogRepository catalogRepository;

    public DatasetImportedListener(
            InboxEventRepository inboxRepository,
            DatasetCatalogRepository catalogRepository
    ) {
        this.inboxRepository = inboxRepository;
        this.catalogRepository = catalogRepository;
    }

    @RabbitListener(queues = "${olivesmart.messaging.queue-dataset-imported:analysis.dataset.imported}")
    @Transactional
    public void onMessage(Message message) {
        String raw = new String(message.getBody(), StandardCharsets.UTF_8);
        processEnvelopeJson(raw);
    }

    @Transactional
    public boolean processEnvelopeJson(String rawJson) {
        try {
            Map<String, Object> env = JSONObjectUtils.parse(rawJson);
            String eventIdRaw = (String) env.get("eventId");
            String eventType = (String) env.get("eventType");
            String producer = (String) env.get("producer");
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) env.get("payload");

            if (eventIdRaw == null || eventType == null || payload == null) {
                throw new AmqpRejectAndDontRequeueException("Malformed event envelope");
            }
            UUID eventId = UUID.fromString(eventIdRaw);

            // Idempotent inbox check: duplicate event deliveries are safely ignored.
            if (inboxRepository.existsById(eventId)) {
                log.debug("Ignoring duplicate event {} ({})", eventId, eventType);
                return false;
            }

            UUID datasetVersion = UUID.fromString((String) payload.get("datasetVersion"));
            UUID areaId = UUID.fromString((String) payload.get("areaId"));
            UUID parentDataset = payload.get("parentDatasetVersion") instanceof String s && !s.isBlank()
                    ? UUID.fromString(s) : null;
            long rows = asLong(payload.get("rows"), 0L);
            long validRows = asLong(payload.get("validRows"), 0L);
            long pixels = asLong(payload.get("pixels"), 0L);
            long weatherDays = asLong(payload.get("weatherDays"), 0L);

            inboxRepository.save(new InboxEventEntity(eventId, eventType, producer));
            catalogRepository.save(new DatasetCatalogEntity(
                    datasetVersion, parentDataset, areaId, "READY",
                    rows, validRows, pixels, weatherDays, eventId
            ));
            log.info("Updated dataset_catalog for datasetVersion={} areaId={} weatherDays={} (event={})",
                    datasetVersion, areaId, weatherDays, eventId);
            return true;
        } catch (AmqpRejectAndDontRequeueException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AmqpRejectAndDontRequeueException("Invalid dataset.imported.v1 message: " + ex.getMessage(), ex);
        }
    }

    private static long asLong(Object val, long def) {
        return val instanceof Number n ? n.longValue() : def;
    }
}
