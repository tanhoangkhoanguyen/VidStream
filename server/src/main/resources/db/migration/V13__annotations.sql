-- Each annotation in a dataset's Label Studio, in absolute video ms (#121): deleted there, deleted
-- here. updated_at is Label Studio's: the latest wins.
CREATE TABLE annotations (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  dataset_id       bigint NOT NULL REFERENCES datasets,
  ls_annotation_id bigint NOT NULL,
  unit_id          bigint NOT NULL REFERENCES units,
  -- NULL: a Label Studio user VidStream does not know (its admin).
  user_id          bigint REFERENCES users,
  clip_class       text,
  -- [{"label": …, "start_ms": …, "end_ms": …}]; regions may overlap.
  segments         jsonb  NOT NULL DEFAULT '[]',
  -- The one Keep window; NULL: the whole unit.
  keep_start_ms    bigint,
  keep_end_ms      bigint,
  -- Set: stored, never the unit's final label.
  invalid_reason   text,
  -- As Label Studio sent it.
  ls_result        jsonb  NOT NULL,
  updated_at       timestamptz NOT NULL,
  UNIQUE (dataset_id, ls_annotation_id),
  CHECK ((keep_start_ms IS NULL) = (keep_end_ms IS NULL)),
  CHECK (keep_end_ms > keep_start_ms)
);
CREATE INDEX annotations_unit ON annotations (unit_id);

-- Units a member merges into one more sample: their Keep windows in time order (#125). A unit
-- may be in several merges. CLASS: the units share their clip class; SEGMENTS: classes ignored.
CREATE TABLE merges (
  id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  dataset_id bigint NOT NULL REFERENCES datasets,
  kind       text   NOT NULL CHECK (kind IN ('CLASS', 'SEGMENTS')),
  created_by bigint NOT NULL REFERENCES users,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE merge_units (
  merge_id bigint NOT NULL REFERENCES merges ON DELETE CASCADE,
  unit_id  bigint NOT NULL REFERENCES units,
  PRIMARY KEY (merge_id, unit_id)
);

-- Label Studio's webhooks as received, processed after the 204 (#122).
CREATE TABLE webhook_events (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  dataset_id   bigint NOT NULL REFERENCES datasets,
  action       text   NOT NULL,
  payload      jsonb  NOT NULL,
  received_at  timestamptz NOT NULL DEFAULT now(),
  processed_at timestamptz,
  -- The last failure; the event stays unprocessed.
  error        text
);
CREATE INDEX webhook_events_pending ON webhook_events (id) WHERE processed_at IS NULL;
