        CREATE TABLE rejected_watch_workouts (
          workout_id     TEXT NOT NULL,
          started_at_ms  INTEGER NOT NULL,
          changed_at_ms  INTEGER NOT NULL,
          received_at_ms INTEGER NOT NULL,
          reason         TEXT NOT NULL,
          candidate_json TEXT NOT NULL,
          PRIMARY KEY (workout_id, started_at_ms, changed_at_ms)
        );
      
