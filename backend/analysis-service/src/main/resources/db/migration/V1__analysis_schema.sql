-- Flyway V1: OliveSmart Analysis Service schema (independent analysis_db / olivesmart_analysis).
-- External references (area_id, dataset_version, pixel_id, requested_by) are stored as UUIDs
-- with no cross-database foreign keys.
SET LOCAL search_path TO olivesmart_analysis;

CREATE TABLE model_manifest_metadata (
    id UUID PRIMARY KEY,
    model_version VARCHAR(64) NOT NULL,
    manifest_checksum CHAR(64) NOT NULL,
    manifest_json TEXT NOT NULL,
    requires_weather BOOLEAN NOT NULL DEFAULT FALSE,
    min_history_years INTEGER NOT NULL DEFAULT 2 CHECK (min_history_years >= 0),
    detector_ids TEXT NOT NULL,
    predictor_ids TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (model_version, manifest_checksum)
);

CREATE TABLE analysis_run (
    id UUID PRIMARY KEY,
    area_id UUID NOT NULL,
    dataset_version UUID NOT NULL,
    model_version VARCHAR(64) NOT NULL,
    model_manifest_id UUID NOT NULL REFERENCES model_manifest_metadata(id),
    requested_by UUID NOT NULL,
    from_year SMALLINT NOT NULL CHECK (from_year BETWEEN 1900 AND 2100),
    from_week SMALLINT NOT NULL CHECK (from_week BETWEEN 1 AND 52),
    to_year SMALLINT NOT NULL CHECK (to_year BETWEEN 1900 AND 2100),
    to_week SMALLINT NOT NULL CHECK (to_week BETWEEN 1 AND 52),
    status VARCHAR(20) NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    progress SMALLINT NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    active_attempt_id UUID,
    max_attempts SMALLINT NOT NULL DEFAULT 3 CHECK (max_attempts >= 1),
    error_code VARCHAR(64),
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    UNIQUE (requested_by, idempotency_key),
    CHECK ((from_year * 100 + from_week) <= (to_year * 100 + to_week))
);

CREATE INDEX analysis_run_area_created_idx ON analysis_run (area_id, created_at DESC, id DESC);
CREATE INDEX analysis_run_status_idx ON analysis_run (status);
CREATE INDEX analysis_run_dataset_idx ON analysis_run (dataset_version);

CREATE TABLE run_attempt (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
    attempt_number SMALLINT NOT NULL CHECK (attempt_number >= 1),
    worker_id VARCHAR(128) NOT NULL,
    lease_token UUID NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED', 'FAILED', 'EXPIRED')),
    lease_expires_at TIMESTAMPTZ NOT NULL,
    last_heartbeat_at TIMESTAMPTZ NOT NULL,
    error_code VARCHAR(64),
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    UNIQUE (run_id, attempt_number)
);

-- Enforce exclusive execution lease per run at the PostgreSQL level.
CREATE UNIQUE INDEX run_attempt_one_active_uk ON run_attempt (run_id) WHERE status = 'ACTIVE';
CREATE INDEX run_attempt_run_idx ON run_attempt (run_id, attempt_number DESC);

CREATE TABLE result_batch (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES run_attempt(id) ON DELETE CASCADE,
    batch_id VARCHAR(128) NOT NULL,
    checksum CHAR(64) NOT NULL,
    record_count INTEGER NOT NULL CHECK (record_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (attempt_id, batch_id)
);

CREATE INDEX result_batch_run_attempt_idx ON result_batch (run_id, attempt_id);

CREATE TABLE pixel_week_result (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES run_attempt(id) ON DELETE CASCADE,
    pixel_id UUID NOT NULL,
    year SMALLINT NOT NULL CHECK (year BETWEEN 1900 AND 2100),
    week SMALLINT NOT NULL CHECK (week BETWEEN 1 AND 52),
    week_start DATE NOT NULL CHECK (week_start = make_date(year::integer, 1, 1) + (7 * (week::integer - 1))),
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    evaluable BOOLEAN NOT NULL,
    abstention_reason VARCHAR(64),
    consensus SMALLINT,
    priority VARCHAR(32),
    UNIQUE (attempt_id, pixel_id, year, week)
);

CREATE INDEX pixel_week_result_map_idx
    ON pixel_week_result (run_id, attempt_id, year, week, pixel_id);
CREATE INDEX pixel_week_result_pixel_idx
    ON pixel_week_result (run_id, attempt_id, pixel_id, year, week);
CREATE INDEX pixel_week_result_priority_idx
    ON pixel_week_result (run_id, attempt_id, priority, year, week, pixel_id);

-- Detector anomaly scores only (never predictor-only models such as persistence).
CREATE TABLE model_score (
    id UUID PRIMARY KEY,
    result_id UUID NOT NULL REFERENCES pixel_week_result(id) ON DELETE CASCADE,
    model_id VARCHAR(64) NOT NULL,
    score DOUBLE PRECISION,
    threshold DOUBLE PRECISION,
    flagged BOOLEAN,
    UNIQUE (result_id, model_id)
);

CREATE INDEX model_score_result_idx ON model_score (result_id);

-- NDVI predictions kept strictly separate from anomaly detector scores.
CREATE TABLE prediction (
    id UUID PRIMARY KEY,
    result_id UUID NOT NULL REFERENCES pixel_week_result(id) ON DELETE CASCADE,
    predictor_id VARCHAR(64) NOT NULL,
    ndvi_predicted DOUBLE PRECISION,
    ndvi_observed DOUBLE PRECISION,
    UNIQUE (result_id, predictor_id)
);

CREATE INDEX prediction_result_idx ON prediction (result_id);

CREATE TABLE metric (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
    attempt_id UUID NOT NULL REFERENCES run_attempt(id) ON DELETE CASCADE,
    metric_name VARCHAR(64) NOT NULL,
    model_id VARCHAR(64) NOT NULL,
    period VARCHAR(64) NOT NULL,
    split VARCHAR(64) NOT NULL,
    value DOUBLE PRECISION,
    sample_count BIGINT NOT NULL CHECK (sample_count >= 0),
    UNIQUE (attempt_id, metric_name, model_id, period, split)
);

CREATE INDEX metric_run_attempt_idx ON metric (run_id, attempt_id);

-- Local projection updated by dataset.imported.v1 (never auto-launches analyses).
CREATE TABLE dataset_catalog (
    dataset_version UUID PRIMARY KEY,
    parent_dataset_version UUID,
    area_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'READY',
    row_count BIGINT NOT NULL DEFAULT 0,
    valid_count BIGINT NOT NULL DEFAULT 0,
    pixel_count BIGINT NOT NULL DEFAULT 0,
    weather_days BIGINT NOT NULL DEFAULT 0,
    last_event_id UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX dataset_catalog_area_idx ON dataset_catalog (area_id, updated_at DESC);

CREATE TABLE inbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    producer VARCHAR(100),
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE outbox_event (
    id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    routing_key VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    correlation_id VARCHAR(128),
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    retry_count INTEGER NOT NULL DEFAULT 0,
    last_error TEXT
);

CREATE INDEX outbox_event_unpublished_idx ON outbox_event (created_at ASC) WHERE published_at IS NULL;
