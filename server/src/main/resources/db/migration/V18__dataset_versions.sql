-- A dataset's exported versions (#131). data.jsonl is kept gzipped here: a version is made in one
-- transaction and backed up with the database. Numbers are gap-free per dataset: the maker locks
-- the dataset row and takes the next one.
CREATE TABLE dataset_versions (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  dataset_id   bigint NOT NULL REFERENCES datasets,
  version      int    NOT NULL CHECK (version > 0),
  created_by   bigint NOT NULL REFERENCES users,
  created_at   timestamptz NOT NULL DEFAULT now(),
  sample_count int    NOT NULL CHECK (sample_count >= 0),
  -- Of data.jsonl as downloaded (not gzipped).
  data_sha256  text   NOT NULL CHECK (data_sha256 ~ '^[0-9a-f]{64}$'),
  data_size    bigint NOT NULL CHECK (data_size >= 0),
  data         bytea  NOT NULL,
  manifest     jsonb  NOT NULL,
  UNIQUE (dataset_id, version)
);
-- Already gzipped: stored out of line without a second compression.
ALTER TABLE dataset_versions ALTER COLUMN data SET STORAGE EXTERNAL;
