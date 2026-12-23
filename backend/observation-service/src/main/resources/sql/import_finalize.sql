-- Validate keys, calendar and QA before converting raw values.
DO $check$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM stage_pixel) THEN
        RAISE EXCEPTION 'No pixel observations found';
    END IF;
    IF EXISTS (
        SELECT 1 FROM stage_pixel
        WHERE pixel_id IS NULL OR btrim(pixel_id)=''
          OR longitude IS NULL OR NOT longitude BETWEEN -180 AND 180
          OR latitude IS NULL OR NOT latitude BETWEEN -90 AND 90
          OR year IS NULL OR NOT year BETWEEN 1900 AND 2100
          OR week IS NULL OR NOT week BETWEEN 1 AND 52 OR week<>trunc(week)
          OR week_start IS NULL
          OR (qa_scl IS NOT NULL AND (NOT qa_scl BETWEEN 0 AND 11 OR qa_scl<>trunc(qa_scl)))
          OR (qa_valid IS NOT NULL AND qa_valid NOT IN (0,1))
    ) THEN RAISE EXCEPTION 'Invalid keys, coordinates, year/week or QA';
    END IF;
    IF EXISTS (
        SELECT 1 FROM stage_pixel
        WHERE week_start <> make_date(year::integer,1,1) + 7*(week::integer-1)
    ) THEN RAISE EXCEPTION 'Week calendar is inconsistent (not ISO weeks)';
    END IF;
    IF EXISTS (
        SELECT pixel_id FROM stage_pixel
        GROUP BY pixel_id
        HAVING count(DISTINCT (round(longitude,10),round(latitude,10))) > 1
    ) THEN RAISE EXCEPTION 'Conflicting coordinates for the same source pixel';
    END IF;
    IF EXISTS (
        SELECT pixel_id,year,week FROM stage_pixel
        GROUP BY pixel_id,year,week HAVING count(*)>1
    ) THEN RAISE EXCEPTION 'Duplicate pixel/year/week key in archive';
    END IF;
    IF EXISTS (
        SELECT 1 FROM stage_log
        WHERE year IS NULL OR week IS NULL OR NOT week BETWEEN 1 AND 53
          OR week_start IS NULL OR n_scenes IS NULL OR n_scenes < 0
    ) THEN RAISE EXCEPTION 'Invalid acquisition log';
    END IF;
END $check$;

-- Coordinates rounded as V5; store one point per pixel in UTM 30N.
-- Altitude is the median of the imported observations for each NEW pixel.
INSERT INTO pixel(area_id,source_pixel_id,longitude,latitude,altitude_m,geom)
SELECT c.area_id, s.pixel_id, round(min(s.longitude),10)::double precision,
       round(min(s.latitude),10)::double precision,
       (percentile_cont(0.5) WITHIN GROUP(ORDER BY s.altitude_m))::real,
       ST_Transform(ST_SetSRID(ST_MakePoint(
            round(min(s.longitude),10)::double precision,
            round(min(s.latitude),10)::double precision),4326),32630)
FROM stage_pixel s CROSS JOIN import_context c
GROUP BY c.area_id,s.pixel_id
ON CONFLICT(area_id,source_pixel_id) DO NOTHING;

DO $check$
BEGIN
    IF EXISTS (
        SELECT 1 FROM stage_pixel s CROSS JOIN import_context c
        JOIN pixel p ON p.area_id=c.area_id AND p.source_pixel_id=s.pixel_id
        WHERE p.longitude<>round(s.longitude,10)::double precision
           OR p.latitude<>round(s.latitude,10)::double precision
    ) THEN RAISE EXCEPTION 'Imported coordinates disagree with existing pixel grid';
    END IF;
END $check$;

-- Google Earth Engine encodes dates e.g. 2.0240103E7 => 20240103.
-- NUMERIC accepts scientific notation; invalid or absent dates become NULL.
WITH date_digits AS (
    SELECT s.*,
        CASE WHEN date_yyyymmdd BETWEEN 10000101 AND 99991231
                     AND date_yyyymmdd=trunc(date_yyyymmdd)
             THEN date_yyyymmdd::bigint::text END AS digits
    FROM stage_pixel s
), date_strings AS (
    SELECT d.*,
           substr(digits,1,4)||'-'||substr(digits,5,2)||'-'||substr(digits,7,2) AS iso_date
    FROM date_digits d
), normalized AS (
    SELECT d.*, CASE WHEN pg_input_is_valid(iso_date,'date')
                          THEN iso_date::date END AS parsed_scene_date
    FROM date_strings d
)
INSERT INTO observation(dataset_version_id,area_id,pixel_id,year,week,week_start,
                        season,scene_date,ndvi,ndre,ndwi,savi,qa_scl,qa_valid,scene_cloud,valid)
SELECT c.dataset_id,c.area_id,p.id,n.year,n.week::smallint,n.week_start,
       n.season,n.parsed_scene_date,n."NDVI",n."NDRE",n."NDWI",n."SAVI",
       n.qa_scl::smallint,n.qa_valid::smallint,n.scene_cloud,
       coalesce(n.qa_valid=1 AND n.qa_scl IN (4,5) AND n.parsed_scene_date IS NOT NULL
         AND n."NDVI">'-Infinity'::real AND n."NDVI"<'Infinity'::real
         AND n."NDRE">'-Infinity'::real AND n."NDRE"<'Infinity'::real
         AND n."NDWI">'-Infinity'::real AND n."NDWI"<'Infinity'::real
         AND n."SAVI">'-Infinity'::real AND n."SAVI"<'Infinity'::real,false)
FROM normalized n CROSS JOIN import_context c
JOIN pixel p ON p.area_id=c.area_id AND p.source_pixel_id=n.pixel_id;

-- Week 53 belongs to the acquisition log only; never import it as a pixel observation.
INSERT INTO acquisition_log(dataset_version_id,year,week,week_start,n_scenes,min_scene_cloud)
SELECT c.dataset_id,l.year,l.week,l.week_start,l.n_scenes,l.min_scene_cloud
FROM stage_log l CROSS JOIN import_context c;

-- Publish the snapshot only when all database writes succeed, in one transaction.
WITH stats AS (
    SELECT o.dataset_version_id, min(o.year) AS from_year, max(o.year) AS to_year,
           count(*) AS rows, count(*) FILTER(WHERE o.valid) AS good,
           count(DISTINCT o.pixel_id) AS pixels
    FROM observation o JOIN import_context c ON o.dataset_version_id=c.dataset_id
    GROUP BY o.dataset_version_id
)
UPDATE dataset_version d SET status='READY', from_year=s.from_year, to_year=s.to_year,
       row_count=s.rows, valid_count=s.good, pixel_count=s.pixels, ready_at=now()
FROM stats s WHERE d.id=s.dataset_version_id AND d.status='STAGING';

INSERT INTO observation_outbox(event_type,dataset_version_id,payload)
SELECT 'dataset.imported.v1', d.id, jsonb_build_object(
    'datasetVersion',d.id,'areaId',d.area_id,'rows',d.row_count,'validRows',d.valid_count)
FROM dataset_version d JOIN import_context c ON d.id=c.dataset_id
WHERE d.status='READY';

UPDATE import_job j SET status='SUCCEEDED',finished_at=now()
FROM import_context c WHERE j.id=c.job_id;
