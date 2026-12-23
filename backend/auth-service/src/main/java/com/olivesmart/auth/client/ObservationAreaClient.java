package com.olivesmart.auth.client;

import java.util.UUID;

/**
 * Verifies study-area existence against Observation Service before granting access.
 */
public interface ObservationAreaClient {

    /**
     * Verifies that the given study area exists in Observation Service.
     * Throws AuthApiException(404) if unknown, or AuthApiException(503) if verification fails.
     */
    void assertAreaExists(UUID areaId);
}
