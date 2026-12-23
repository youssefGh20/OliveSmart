-- Temporary staging is scoped to one connection and transaction.
-- Exact names/order match the original exported CSV headers (COPY HEADER MATCH).
CREATE TEMP TABLE stage_pixel (
    pixel_id TEXT, longitude NUMERIC, latitude NUMERIC, altitude_m REAL,
    year SMALLINT, week NUMERIC, week_start DATE, season TEXT,
    date_yyyymmdd NUMERIC, "NDVI" REAL, "NDRE" REAL, "NDWI" REAL, "SAVI" REAL,
    qa_scl NUMERIC, qa_valid NUMERIC, scene_cloud REAL
) ON COMMIT DROP;

CREATE TEMP TABLE stage_log (
    year SMALLINT, week SMALLINT, week_start DATE,
    n_scenes INTEGER, min_scene_cloud REAL
) ON COMMIT DROP;

CREATE TEMP TABLE import_context (
    dataset_id UUID NOT NULL, area_id UUID NOT NULL, job_id UUID NOT NULL
) ON COMMIT DROP;
