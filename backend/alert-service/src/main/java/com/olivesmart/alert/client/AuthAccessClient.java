package com.olivesmart.alert.client;

import java.util.Set;
import java.util.UUID;

public interface AuthAccessClient {

    record AccessDecision(boolean allowed, Set<String> roles) {}

    AccessDecision checkAccess(UUID userId, UUID areaId);
}
