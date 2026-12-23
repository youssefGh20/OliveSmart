-- Flyway V1: OliveSmart Alert Service schema (independent alert_db / olivesmart_alert).
-- External references (run_id, area_id, pixel_id, reviewer_id, actor_id) are stored as UUIDs
-- with no cross-database foreign keys.
SET LOCAL search_path TO olivesmart_alert;

CREATE TABLE alert (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL,
    area_id UUID NOT NULL,
    pixel_id UUID NOT NULL,
    week_start DATE NOT NULL,
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    severity VARCHAR(32) NOT NULL DEFAULT 'PRIORITY' CHECK (severity IN ('PRIORITY')),
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CONFIRMED', 'REJECTED', 'INDETERMINATE')),
    revision INTEGER NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (run_id, pixel_id, week_start)
);

CREATE INDEX alert_area_keyset_idx ON alert (area_id, week_start DESC, id DESC);
CREATE INDEX alert_area_status_keyset_idx ON alert (area_id, status, week_start DESC, id DESC);
CREATE INDEX alert_run_week_idx ON alert (run_id, week_start);

-- Append-only agronomic review history (never overwritten or deleted).
CREATE TABLE alert_review (
    id UUID PRIMARY KEY,
    alert_id UUID NOT NULL REFERENCES alert(id) ON DELETE RESTRICT,
    reviewer_id UUID NOT NULL,
    verdict VARCHAR(32) NOT NULL CHECK (verdict IN ('CONFIRMED', 'REJECTED', 'INDETERMINATE')),
    inspected_at DATE,
    comment TEXT NOT NULL,
    evidence_ref VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX alert_review_alert_idx ON alert_review (alert_id, created_at ASC, id ASC);

-- Append-only audit log for alert creation and review transitions.
CREATE TABLE alert_audit (
    id UUID PRIMARY KEY,
    alert_id UUID NOT NULL REFERENCES alert(id) ON DELETE RESTRICT,
    actor_id UUID,
    action VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX alert_audit_alert_idx ON alert_audit (alert_id, occurred_at ASC, id ASC);

-- Durable event inbox for idempotency, deduplication, and pagination checkpoint recovery.
CREATE TABLE inbox (
    event_id UUID PRIMARY KEY,
    run_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PROCESSING', 'DONE')),
    cursor VARCHAR(128),
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX inbox_run_idx ON inbox (run_id);
