package dev.bishnoi.forgelog.core.db

/**
 * The SQLite schema of version 1, the only one so far. Later changes go in as new entries in
 * [Migrations]; do not edit this text once a build that creates it has shipped.
 */
const val SCHEMA_SQL: String = """-- ---------- Exercise library ----------
CREATE TABLE exercises (
  id            TEXT PRIMARY KEY,           -- uuid, generated client-side
  name          TEXT NOT NULL,
  muscle_group  TEXT NOT NULL,              -- 'abdominals','abductors','adductors','arms','back','biceps','calves',
                                             -- 'cardio','chest','core','forearms','full_body','glutes','hamstrings',
                                             -- 'lats','legs','lower_back','middle_back','neck','other','quadriceps',
                                             -- 'shoulders','traps','triceps','upper_back'
  equipment     TEXT NOT NULL,              -- free text, any equipment value from the source dataset
  exercise_type TEXT NOT NULL,
  is_custom     INTEGER NOT NULL DEFAULT 0, -- user-created vs seeded from the library
  instructions  TEXT,                       -- JSON array of strings, e.g. '["Step 1...","Step 2..."]'
  images        TEXT,                       -- JSON array of image URLs, e.g. '["https://...0.jpg","https://...1.jpg"]'
  secondary_muscles TEXT,                   -- JSON array of secondary muscle strings, e.g. '["triceps","front deltoids"]'
  is_history_placeholder INTEGER NOT NULL DEFAULT 0, -- stands in for a deleted exercise that history still points at
  created_at    TEXT NOT NULL DEFAULT (datetime('now'))
);

-- ---------- Routines (reusable templates) ----------
CREATE TABLE routines (
  id         TEXT PRIMARY KEY,
  name       TEXT NOT NULL,
  notes      TEXT,
  position   INTEGER NOT NULL DEFAULT 0,    -- order in the user's routine list
  created_at TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE TABLE routine_exercises (
  id                TEXT PRIMARY KEY,
  routine_id        TEXT NOT NULL REFERENCES routines(id) ON DELETE CASCADE,
  exercise_id       TEXT NOT NULL REFERENCES exercises(id),
  position          INTEGER NOT NULL,
  superset_group_id TEXT,               -- shared value links exercises into one superset
  exercise_type     TEXT NOT NULL,       -- snapshot of exercises.exercise_type
  notes             TEXT
);

CREATE TABLE routine_sets (
  id                      TEXT PRIMARY KEY,
  routine_exercise_id     TEXT NOT NULL REFERENCES routine_exercises(id) ON DELETE CASCADE,
  position                INTEGER NOT NULL,
  set_type                TEXT NOT NULL DEFAULT 'normal', -- 'normal','warmup','dropset'
  target_weight           REAL,
  target_reps             INTEGER,
  target_duration_seconds INTEGER,
  target_distance_meters  REAL
);

-- ---------- Workouts (actual sessions) ----------
CREATE TABLE workouts (
  id          TEXT PRIMARY KEY,
  routine_id  TEXT REFERENCES routines(id) ON DELETE SET NULL, -- freestyle workouts allowed; deleting a routine keeps history
  name        TEXT NOT NULL,
  started_at  TEXT NOT NULL,
  ended_at    TEXT,                      -- null while a workout is in progress
  notes       TEXT,
  bodyweight_kg REAL,                    -- snapshot used for bodyweight exercise calculations
  routine_structure_version INTEGER
);

CREATE TABLE workout_exercises (
  id                TEXT PRIMARY KEY,
  workout_id        TEXT NOT NULL REFERENCES workouts(id) ON DELETE CASCADE,
  exercise_id       TEXT NOT NULL REFERENCES exercises(id),
  position          INTEGER NOT NULL,
  superset_group_id TEXT,               -- shared value links exercises into one superset
  exercise_type     TEXT NOT NULL,       -- snapshot of routine/catalog exercise_type at log time
  notes             TEXT,
  source_routine_exercise_id TEXT
);

CREATE TABLE logged_sets (
  id                  TEXT PRIMARY KEY,
  workout_exercise_id TEXT NOT NULL REFERENCES workout_exercises(id) ON DELETE CASCADE,
  position            INTEGER NOT NULL,
  set_type            TEXT NOT NULL DEFAULT 'normal', -- 'normal','warmup','dropset','failure'
  weight              REAL,
  reps                INTEGER,
  duration_seconds    INTEGER,
  distance_meters     REAL,
  rpe                 REAL,
  completed           INTEGER NOT NULL DEFAULT 0,
  completed_at        TEXT,
  source_routine_set_id TEXT
);

-- ---------- Personal records ----------
-- Cached, not computed on the fly: updated by app logic right after a set
-- is marked completed, so a "new PR!" banner can show up instantly instead
-- of running an aggregate query on every screen render.
CREATE TABLE personal_records (
  id            TEXT PRIMARY KEY,
  exercise_id   TEXT NOT NULL REFERENCES exercises(id),
  record_type   TEXT NOT NULL,   -- 'max_weight','max_reps','max_volume','est_1rm'
  value         REAL NOT NULL,
  logged_set_id TEXT REFERENCES logged_sets(id),
  achieved_at   TEXT NOT NULL,
  UNIQUE(exercise_id, record_type)
);

CREATE TABLE personal_record_events (
  id                  TEXT PRIMARY KEY,
  exercise_id         TEXT NOT NULL REFERENCES exercises(id),
  workout_id          TEXT NOT NULL REFERENCES workouts(id) ON DELETE CASCADE,
  workout_exercise_id TEXT NOT NULL REFERENCES workout_exercises(id) ON DELETE CASCADE,
  logged_set_id       TEXT REFERENCES logged_sets(id) ON DELETE CASCADE,
  record_type         TEXT NOT NULL, -- 'max_weight','max_reps','max_volume','est_1rm'
  scope               TEXT NOT NULL CHECK (scope IN ('set','exercise_session')),
  value               REAL NOT NULL,
  achieved_at         TEXT NOT NULL,
  formula_version     TEXT,
  created_at          TEXT NOT NULL DEFAULT (datetime('now')),
  UNIQUE(exercise_id, record_type, workout_exercise_id, scope)
);

-- ---------- Profile ----------
-- Single-row table for local, unauthenticated profile info.
CREATE TABLE profile (
  id            INTEGER PRIMARY KEY CHECK (id = 0),
  name          TEXT NOT NULL DEFAULT '',
  theme_mode    TEXT NOT NULL DEFAULT 'system', -- 'system','light','dark'
  sex           TEXT CHECK (sex IN ('male', 'female', 'prefer_not_to_say')),
  birth_date    TEXT,                           -- ISO 'YYYY-MM-DD'
  height_cm     REAL,
  bodyweight_kg REAL
);

-- ---------- Measurements ----------
CREATE TABLE measurement_types (
  id             TEXT PRIMARY KEY,
  name           TEXT NOT NULL,
  dimension      TEXT NOT NULL CHECK (dimension IN ('mass', 'percentage', 'length')),
  canonical_unit TEXT NOT NULL,
  position       INTEGER NOT NULL,
  CHECK (
    (dimension = 'mass'       AND canonical_unit = 'kg') OR
    (dimension = 'percentage' AND canonical_unit = '%')  OR
    (dimension = 'length'     AND canonical_unit = 'cm')
  )
);

CREATE TABLE measurements (
  id                  TEXT PRIMARY KEY,
  measurement_type_id TEXT NOT NULL REFERENCES measurement_types(id),
  canonical_value     REAL NOT NULL CHECK (canonical_value >= 0),
  measured_at         TEXT NOT NULL,
  notes               TEXT,
  created_at          TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at          TEXT NOT NULL DEFAULT (datetime('now'))
);

CREATE INDEX idx_measurements_type_recency
  ON measurements(measurement_type_id, measured_at DESC, created_at DESC);

INSERT INTO measurement_types (id, name, dimension, canonical_unit, position) VALUES
  ('bodyweight',     'Body Weight',    'mass',       'kg',  0),
  ('body_fat',       'Body Fat',       'percentage', '%',   1),
  ('lean_body_mass', 'Lean Body Mass', 'mass',       'kg',  2),
  ('waist',          'Waist',          'length',     'cm',  3),
  ('neck',           'Neck',           'length',     'cm',  4),
  ('shoulder',       'Shoulder',       'length',     'cm',  5),
  ('chest',          'Chest',          'length',     'cm',  6),
  ('left_bicep',     'Left Bicep',     'length',     'cm',  7),
  ('right_bicep',    'Right Bicep',    'length',     'cm',  8),
  ('left_forearm',   'Left Forearm',   'length',     'cm',  9),
  ('right_forearm',  'Right Forearm',  'length',     'cm', 10),
  ('upper_abs',      'Upper Abs',      'length',     'cm', 11),
  ('lower_abs',      'Lower Abs',      'length',     'cm', 12),
  ('hips',           'Hips',           'length',     'cm', 13),
  ('left_thigh',     'Left Thigh',     'length',     'cm', 14),
  ('right_thigh',    'Right Thigh',    'length',     'cm', 15),
  ('left_calf',      'Left Calf',      'length',     'cm', 16),
  ('right_calf',     'Right Calf',     'length',     'cm', 17);

-- ---------- Local state beside workouts ----------
CREATE TABLE active_workout_overlay (
  workout_id          TEXT PRIMARY KEY,
  alerted_types_json  TEXT NOT NULL DEFAULT '{}',
  record_events_json  TEXT NOT NULL DEFAULT '[]'
);

CREATE TABLE completed_workout_local_state (
  workout_id    TEXT PRIMARY KEY,
  name_override TEXT,
  deleted       INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1))
);

-- ---------- Synced workouts ----------
-- Workouts in progress and finished ones, as protocol 3 records. `own_revision` is the highest
-- phone-stamped ms in the record and `acknowledged_revision` the one the watch has saved;
-- `peer_revision` is the highest watch revision saved here. The partial indexes keep the sync
-- queries (current workout, what to publish, what to acknowledge) off the whole history.
CREATE TABLE workout_records (
  workout_id            TEXT PRIMARY KEY,
  started_at_ms         INTEGER NOT NULL CHECK (started_at_ms >= 0),
  state_kind            TEXT NOT NULL CHECK (state_kind IN ('active', 'finished', 'discarded')),
  own_revision          INTEGER NOT NULL DEFAULT -1,
  acknowledged_revision INTEGER NOT NULL DEFAULT -1,
  peer_revision         INTEGER,
  record_json           TEXT NOT NULL
);

CREATE INDEX idx_workout_records_active
  ON workout_records(started_at_ms DESC, workout_id DESC)
  WHERE state_kind = 'active';

CREATE INDEX idx_workout_records_outgoing
  ON workout_records(workout_id)
  WHERE state_kind = 'active' OR own_revision > acknowledged_revision;

CREATE INDEX idx_workout_records_peer
  ON workout_records(workout_id, peer_revision)
  WHERE peer_revision IS NOT NULL;"""
