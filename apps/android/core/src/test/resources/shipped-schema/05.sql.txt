        DELETE FROM personal_record_events;
        DELETE FROM personal_records;
        DELETE FROM workouts WHERE ended_at IS NULL;
      
