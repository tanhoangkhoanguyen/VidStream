-- Freeing clips needs no job (#134): the web's clip sweep does it.
ALTER TABLE jobs DROP CONSTRAINT jobs_type_check;
ALTER TABLE jobs ADD CONSTRAINT jobs_type_check CHECK (type IN ('PROBE', 'CHUNK'));
