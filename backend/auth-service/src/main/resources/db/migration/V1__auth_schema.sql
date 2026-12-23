-- Flyway V1: OliveSmart Auth Service core tables (independent auth_db / olivesmart_auth schema).
SET LOCAL search_path TO olivesmart_auth;

CREATE TABLE users (
    id UUID PRIMARY KEY,
    first_name VARCHAR(100) NOT NULL,
    last_name VARCHAR(100) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (email = lower(btrim(email)) AND length(btrim(email)) > 0)
);

CREATE TABLE roles (
    id SMALLINT PRIMARY KEY,
    name VARCHAR(50) NOT NULL UNIQUE,
    description VARCHAR(255) NOT NULL
);

-- Seed fixed OliveSmart business roles.
INSERT INTO roles (id, name, description) VALUES
    (1, 'ADMIN', 'Manages user accounts, roles, account status, and study-area permissions'),
    (2, 'AGRONOME', 'Imports datasets in authorized study areas, runs analyses, and reviews alerts'),
    (3, 'LECTEUR', 'Read-only access to authorized maps, statistics, and analysis results');

CREATE TABLE user_roles (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role_id SMALLINT NOT NULL REFERENCES roles(id),
    PRIMARY KEY (user_id, role_id)
);

CREATE INDEX user_roles_role_id_idx ON user_roles (role_id);

-- References study areas owned by Observation Service by UUID (no cross-database FK).
CREATE TABLE study_area_grants (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    area_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, area_id)
);

CREATE INDEX study_area_grants_user_id_idx ON study_area_grants (user_id);
CREATE INDEX study_area_grants_area_id_idx ON study_area_grants (area_id);

CREATE TABLE audit_events (
    id UUID PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    actor_id VARCHAR(128),
    target_id VARCHAR(128),
    details TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX audit_events_created_at_idx ON audit_events (created_at DESC);
CREATE INDEX audit_events_event_type_idx ON audit_events (event_type);
CREATE INDEX audit_events_target_id_idx ON audit_events (target_id);
