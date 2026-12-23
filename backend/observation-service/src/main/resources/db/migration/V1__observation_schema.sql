-- Flyway: schema only. Do not edit this migration after it has been applied.
CREATE EXTENSION IF NOT EXISTS postgis WITH SCHEMA public;
SET LOCAL search_path TO olivesmart, public;

CREATE TABLE study_area (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL UNIQUE,
    description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- Study zone, not a cadastral parcel.
INSERT INTO study_area(id, name, description)
VALUES ('00000000-0000-4000-8000-000000000001',
        'Meknès – oliveraies', 'Emprise de la grille Sentinel-2 (20 m), non cadastrale');

CREATE TABLE pixel (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    area_id UUID NOT NULL REFERENCES study_area(id),
    source_pixel_id TEXT NOT NULL,
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    altitude_m REAL,
    geom GEOMETRY(Point,32630) NOT NULL,
    partition TEXT CHECK (partition IN ('FIT','HOLDOUT','BUFFER')),
    UNIQUE(area_id,source_pixel_id),
    UNIQUE(area_id,id)
);
CREATE INDEX pixel_geom_gix ON pixel USING gist(geom);

CREATE TABLE dataset_version (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    area_id UUID NOT NULL REFERENCES study_area(id),
    sha256 CHAR(64) NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('STAGING','READY','FAILED')),
    from_year SMALLINT,
    to_year SMALLINT,
    row_count BIGINT NOT NULL DEFAULT 0,
    valid_count BIGINT NOT NULL DEFAULT 0,
    pixel_count BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ready_at TIMESTAMPTZ,
    UNIQUE(area_id,sha256),
    UNIQUE(area_id,id),
    CHECK (valid_count <= row_count)
);

CREATE TABLE import_job (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    dataset_version_id UUID NOT NULL REFERENCES dataset_version(id),
    original_filename TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    error_code TEXT,
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ
);
CREATE INDEX import_job_dataset_idx ON import_job(dataset_version_id,created_at DESC);

CREATE TABLE observation (
    dataset_version_id UUID NOT NULL,
    area_id UUID NOT NULL,
    pixel_id UUID NOT NULL,
    year SMALLINT NOT NULL CHECK (year BETWEEN 1900 AND 2100),
    week SMALLINT NOT NULL CHECK (week BETWEEN 1 AND 52),
    week_start DATE NOT NULL,
    season TEXT,
    scene_date DATE,
    ndvi REAL,
    ndre REAL,
    ndwi REAL,
    savi REAL,
    qa_scl SMALLINT CHECK (qa_scl BETWEEN 0 AND 11),
    qa_valid SMALLINT CHECK (qa_valid IN (0,1)),
    scene_cloud REAL,
    valid BOOLEAN NOT NULL,
    PRIMARY KEY (dataset_version_id,pixel_id,year,week),
    FOREIGN KEY (area_id,dataset_version_id) REFERENCES dataset_version(area_id,id),
    FOREIGN KEY (area_id,pixel_id) REFERENCES pixel(area_id,id),
    CHECK (week_start = make_date(year::integer,1,1) + (7 * (week::integer-1)))
);
CREATE INDEX observation_week_idx ON observation(dataset_version_id,year,week,pixel_id);

CREATE TABLE acquisition_log (
    dataset_version_id UUID NOT NULL REFERENCES dataset_version(id),
    year SMALLINT NOT NULL,
    week SMALLINT NOT NULL CHECK (week BETWEEN 1 AND 53),
    week_start DATE NOT NULL,
    n_scenes INTEGER NOT NULL CHECK (n_scenes >= 0),
    min_scene_cloud REAL,
    PRIMARY KEY(dataset_version_id,year,week),
    CHECK (week_start = make_date(year::integer,1,1) + (7 * (week::integer-1)))
);

-- Weather is NOT contained in olive_data.zip. Populate in a later import.
CREATE TABLE weather_daily (
    dataset_version_id UUID NOT NULL REFERENCES dataset_version(id),
    date DATE NOT NULL,
    temperature_2m_mean REAL,
    temperature_2m_max REAL,
    precipitation_sum REAL,
    et0_fao_evapotranspiration REAL,
    source TEXT NOT NULL,
    available_at TIMESTAMPTZ,
    PRIMARY KEY(dataset_version_id,date)
);

-- Future RabbitMQ publisher. In phase 2 events are persisted, NOT sent yet.
CREATE TABLE observation_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type TEXT NOT NULL,
    dataset_version_id UUID NOT NULL REFERENCES dataset_version(id),
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    UNIQUE(event_type,dataset_version_id)
);

-- Only READY data; mask bad measurements exactly as V5 before inference.
CREATE VIEW observation_ml AS
SELECT o.dataset_version_id, o.area_id, o.pixel_id, p.source_pixel_id,
       p.longitude, p.latitude, p.altitude_m, o.year, o.week, o.week_start,
       o.scene_date, o.qa_scl, o.qa_valid, o.scene_cloud, o.valid,
       CASE WHEN o.valid THEN o.ndvi END AS ndvi,
       CASE WHEN o.valid THEN o.ndre END AS ndre,
       CASE WHEN o.valid THEN o.ndwi END AS ndwi,
       CASE WHEN o.valid THEN o.savi END AS savi
FROM observation o
JOIN dataset_version d ON d.id=o.dataset_version_id AND d.status='READY'
JOIN pixel p ON p.id=o.pixel_id AND p.area_id=o.area_id;
