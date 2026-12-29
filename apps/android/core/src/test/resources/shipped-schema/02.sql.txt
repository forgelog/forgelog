        CREATE TABLE measurement_types (
          id             TEXT PRIMARY KEY,
          name           TEXT NOT NULL,
          dimension      TEXT NOT NULL CHECK (
            dimension IN ('mass', 'percentage', 'length')
          ),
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

        INSERT INTO measurement_types
          (id, name, dimension, canonical_unit, position)
        VALUES
          ('bodyweight',       'Body Weight',      'mass',       'kg',  0),
          ('body_fat',         'Body Fat',         'percentage', '%',   1),
          ('lean_body_mass',   'Lean Body Mass',   'mass',       'kg',  2),
          ('waist',            'Waist',            'length',     'cm',  3),
          ('neck',             'Neck',             'length',     'cm',  4),
          ('shoulder',         'Shoulder',          'length',     'cm',  5),
          ('chest',            'Chest',             'length',     'cm',  6),
          ('left_bicep',       'Left Bicep',        'length',     'cm',  7),
          ('right_bicep',      'Right Bicep',       'length',     'cm',  8),
          ('left_forearm',     'Left Forearm',      'length',     'cm',  9),
          ('right_forearm',    'Right Forearm',     'length',     'cm', 10),
          ('upper_abs',        'Upper Abs',         'length',     'cm', 11),
          ('lower_abs',        'Lower Abs',         'length',     'cm', 12),
          ('hips',             'Hips',              'length',     'cm', 13),
          ('left_thigh',       'Left Thigh',        'length',     'cm', 14),
          ('right_thigh',      'Right Thigh',       'length',     'cm', 15),
          ('left_calf',        'Left Calf',         'length',     'cm', 16),
          ('right_calf',       'Right Calf',        'length',     'cm', 17);
      
