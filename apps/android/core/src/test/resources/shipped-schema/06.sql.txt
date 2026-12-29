        CREATE TABLE completed_workout_local_state (
          workout_id    TEXT PRIMARY KEY,
          name_override TEXT,
          deleted       INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1))
        );
      
