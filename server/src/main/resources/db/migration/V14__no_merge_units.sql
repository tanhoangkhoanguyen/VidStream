-- A merge makes no new unit and no job (#125): units are never superseded.
ALTER TABLE jobs DROP CONSTRAINT jobs_type_check;
ALTER TABLE jobs ADD CONSTRAINT jobs_type_check CHECK (type IN ('PROBE', 'CHUNK', 'RETENTION'));

ALTER TABLE units DROP CONSTRAINT units_video_id_int4range_excl;
ALTER TABLE units DROP COLUMN superseded_at;
-- A video's units never overlap.
ALTER TABLE units ADD CONSTRAINT units_no_overlap
  EXCLUDE USING gist (video_id WITH =, int4range(first_clip_index, last_clip_index, '[]') WITH &&);
