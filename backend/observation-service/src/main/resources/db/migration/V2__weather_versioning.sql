-- Flyway V2: Dataset version lineage and weather checksum provenance.
-- Existing READY snapshots remain immutable; adding weather creates a new READY version
-- referencing its base observation dataset via parent_dataset_version_id.
SET LOCAL search_path TO olivesmart, public;

ALTER TABLE dataset_version
    ADD COLUMN parent_dataset_version_id UUID REFERENCES dataset_version(id),
    ADD COLUMN weather_sha256 CHAR(64);

CREATE INDEX dataset_version_parent_idx ON dataset_version (parent_dataset_version_id);
