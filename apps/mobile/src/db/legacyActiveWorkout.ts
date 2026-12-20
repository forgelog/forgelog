import {
  compareCanonicalStrings,
  type ActiveLoggedSet,
  type ActiveWorkoutExercise,
  type EntryVersion,
  type WorkoutReplica,
} from '../domain/workoutReplicaSync';
import type { DatabaseExecutor } from './executor';
import type { SetType } from './types';
import { saveAuthoredWorkoutReplica, setPhoneTransportIntent } from './repositories/workoutReplicas';

type LegacyWorkoutRow = {
  id: string;
  routine_id: string | null;
  routine_structure_version: number | null;
  name: string;
  started_at: string;
  notes: string | null;
  bodyweight_kg: number | null;
};

type LegacyExerciseRow = {
  id: string;
  exercise_id: string;
  exercise_name: string;
  position: number;
  source_routine_exercise_id: string | null;
  superset_group_id: string | null;
  exercise_type: string;
  notes: string | null;
};

type LegacySetRow = {
  id: string;
  workout_exercise_id: string;
  position: number;
  source_routine_set_id: string | null;
  set_type: SetType;
  weight: number | null;
  reps: number | null;
  duration_seconds: number | null;
  distance_meters: number | null;
  rpe: number | null;
  completed: number;
  completed_at: string | null;
};

function parseMs(iso: string | null): number | null {
  if (iso === null) return null;
  const ms = Date.parse(iso);
  return Number.isFinite(ms) && ms >= 0 ? ms : null;
}

/**
 * Converts the newest pre-mailbox in-progress workout (a `workouts` row with
 * `ended_at IS NULL`) into the phone's active replica so the mailbox cutover
 * keeps it. Row ids are preserved. Must run inside the migration transaction,
 * after the replica tables exist and before the legacy rows are deleted.
 * Returns the converted workout id, or null when there was nothing to keep.
 */
export async function convertLegacyActiveWorkoutInDb(
  db: DatabaseExecutor,
  nowMs = Date.now()
): Promise<string | null> {
  const workout = await db.getFirstAsync<LegacyWorkoutRow>(
    `SELECT id, routine_id, routine_structure_version, name, started_at, notes, bodyweight_kg
       FROM workouts
      WHERE ended_at IS NULL
      ORDER BY started_at DESC, id DESC
      LIMIT 1`
  );
  if (!workout) return null;

  const startedAtMs = parseMs(workout.started_at) ?? nowMs;
  const changedAtMs = Math.max(nowMs, startedAtMs);
  const stamp: EntryVersion = { changed_at_ms: changedAtMs, writer: 'phone' };

  const exerciseRows = await db.getAllAsync<LegacyExerciseRow>(
    `SELECT we.id, we.exercise_id, e.name AS exercise_name, we.position,
            we.source_routine_exercise_id, we.superset_group_id, we.exercise_type, we.notes
       FROM workout_exercises we
       JOIN exercises e ON e.id = we.exercise_id
      WHERE we.workout_id = $id`,
    { $id: workout.id }
  );
  const setRows = await db.getAllAsync<LegacySetRow>(
    `SELECT ls.id, ls.workout_exercise_id, ls.position, ls.source_routine_set_id, ls.set_type,
            ls.weight, ls.reps, ls.duration_seconds, ls.distance_meters, ls.rpe,
            ls.completed, ls.completed_at
       FROM logged_sets ls
       JOIN workout_exercises we ON we.id = ls.workout_exercise_id
      WHERE we.workout_id = $id`,
    { $id: workout.id }
  );

  const exercises: ActiveWorkoutExercise[] = exerciseRows
    .map((exercise) => ({
      id: exercise.id,
      version: stamp,
      deleted: false,
      position: exercise.position,
      value: {
        exercise_id: exercise.exercise_id,
        exercise_name: exercise.exercise_name,
        source_routine_exercise_id: exercise.source_routine_exercise_id,
        superset_group_id: exercise.superset_group_id,
        exercise_type: exercise.exercise_type,
        notes: exercise.notes,
      },
      sets: setRows
        .filter((set) => set.workout_exercise_id === exercise.id)
        .map(
          (set): ActiveLoggedSet => ({
            id: set.id,
            version: stamp,
            deleted: false,
            position: set.position,
            value: {
              source_routine_set_id: set.source_routine_set_id,
              set_type: set.set_type,
              weight: set.weight,
              reps: set.reps,
              duration_seconds: set.duration_seconds,
              distance_meters: set.distance_meters,
              rpe: set.rpe,
              completed: set.completed === 1,
              completed_at_ms: parseMs(set.completed_at),
            },
          })
        )
        .sort((a, b) => compareCanonicalStrings(a.id, b.id)),
    }))
    .sort((a, b) => compareCanonicalStrings(a.id, b.id));

  const replica: WorkoutReplica = {
    workout_id: workout.id,
    started_at_ms: startedAtMs,
    changed_at_ms: changedAtMs,
    state: {
      kind: 'active',
      workout: {
        fields: {
          routine_id: { version: stamp, value: workout.routine_id },
          routine_structure_version: { version: stamp, value: workout.routine_structure_version },
          name: { version: stamp, value: workout.name },
          notes: { version: stamp, value: workout.notes },
          bodyweight_kg: { version: stamp, value: workout.bodyweight_kg },
        },
        exercises,
      },
    },
  };
  await saveAuthoredWorkoutReplica(db, { writer: 'phone', replica });
  await setPhoneTransportIntent(db, replica);
  return workout.id;
}
