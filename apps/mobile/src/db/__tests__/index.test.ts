import { getDb, openDbAtVersionForTests, resetDbForTests } from '../index';
import {
  getActiveWorkoutFromReplica,
  getActiveWorkoutRecordEvents,
  getDesiredPhoneMailbox,
  getWorkoutDetailFromReplica,
} from '../repositories/workoutReplicas';
import { mobileStoreForTests as mobileStore } from '../../test-utils/db';

const { start: startWorkout, getActive: getActiveWorkout } = mobileStore.workouts;

beforeEach(() => {
  resetDbForTests();
});

test('getDb() runs real schema and round-trips a workout', async () => {
  const workout = await startWorkout({ name: 'Smoke test' });
  expect(workout.id).toBeTruthy();

  const active = await getActiveWorkout();
  expect(active?.id).toBe(workout.id);
  expect(active?.name).toBe('Smoke test');
});

test('resetDbForTests gives each test a fresh DB', async () => {
  const active = await getActiveWorkout();
  expect(active).toBeNull();
});

test('migration 1 creates unconstrained exercise_type columns', async () => {
  const db = await getDb();
  const version = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');

  expect(version?.user_version).toBeGreaterThanOrEqual(1);

  for (const table of ['exercises', 'routine_exercises', 'workout_exercises']) {
    const columns = await db.getAllAsync<{ name: string; notnull: number }>(
      `PRAGMA table_info(${table})`
    );
    const schema = await db.getFirstAsync<{ sql: string }>(
      'SELECT sql FROM sqlite_master WHERE type = $type AND name = $table',
      { $type: 'table', $table: table }
    );
    expect(columns.some((column) => column.name === 'tracking_type')).toBe(false);
    expect(columns.find((column) => column.name === 'exercise_type')?.notnull).toBe(1);
    expect(schema?.sql).toContain('exercise_type');
    expect(schema?.sql).toContain('NOT NULL');
    expect(schema?.sql).not.toContain('CHECK');
  }
});

test('migration 2 creates and seeds measurement tables', async () => {
  const db = await getDb();
  const version = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
  const types = await db.getAllAsync<{
    id: string;
    name: string;
    dimension: string;
    canonical_unit: string;
    position: number;
  }>(
    'SELECT id, name, dimension, canonical_unit, position FROM measurement_types ORDER BY position'
  );

  expect(version?.user_version).toBeGreaterThanOrEqual(2);
  expect(types).toHaveLength(18);
  expect(types[0]).toEqual({
    id: 'bodyweight',
    name: 'Body Weight',
    dimension: 'mass',
    canonical_unit: 'kg',
    position: 0,
  });
  expect(types[17]).toEqual({
    id: 'right_calf',
    name: 'Right Calf',
    dimension: 'length',
    canonical_unit: 'cm',
    position: 17,
  });

  const measurementSchema = await db.getFirstAsync<{ sql: string }>(
    `SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'measurements'`
  );
  expect(measurementSchema?.sql).toContain('CHECK (canonical_value >= 0)');
});

test('migration 4 creates canonical workout replica and mailbox state', async () => {
  const db = await getDb();
  const version = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
  const tables = await db.getAllAsync<{ name: string }>(
    `SELECT name FROM sqlite_master
      WHERE type = 'table' AND name IN (
        'workout_replica_state',
        'workout_mailbox_state',
        'active_workout_overlay'
      )
      ORDER BY name`
  );
  const mailbox = await db.getFirstAsync<{
    id: number;
    outbound_workout_id: string | null;
    desired_mailbox_json: string;
  }>('SELECT id, outbound_workout_id, desired_mailbox_json FROM workout_mailbox_state');

  expect(version?.user_version).toBeGreaterThanOrEqual(4);
  expect(tables.map((table) => table.name)).toEqual([
    'active_workout_overlay',
    'workout_mailbox_state',
    'workout_replica_state',
  ]);
  expect(mailbox).toEqual({
    id: 0,
    outbound_workout_id: null,
    desired_mailbox_json: JSON.stringify({
      protocol_version: 1,
      candidate: null,
      watch_receipt: null,
    }),
  });
});

test('migration 5 creates durable completed-workout local state', async () => {
  const db = await getDb();
  const version = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
  const table = await db.getFirstAsync<{ name: string }>(
    `SELECT name FROM sqlite_master
      WHERE type = 'table' AND name = 'completed_workout_local_state'`
  );

  expect(version?.user_version).toBeGreaterThanOrEqual(5);
  expect(table?.name).toBe('completed_workout_local_state');
});

test('migration 4 keeps an in-progress legacy workout as the active replica', async () => {
  const { db, migrateToLatest } = await openDbAtVersionForTests(3);
  const bench = await db.getFirstAsync<{ id: string; exercise_type: string }>(
    `SELECT id, exercise_type FROM exercises WHERE name = 'Barbell Bench Press - Medium Grip'`
  );
  if (!bench) throw new Error('seeded bench press missing');
  await db.execAsync(`
    INSERT INTO workouts (id, name, started_at, ended_at, bodyweight_kg)
      VALUES ('baseline', 'Baseline', '2026-07-01T10:00:00.000Z', '2026-07-01T11:00:00.000Z', 80);
    INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type)
      VALUES ('baseline-we', 'baseline', '${bench.id}', 0, '${bench.exercise_type}');
    INSERT INTO logged_sets (id, workout_exercise_id, position, weight, reps, completed, completed_at)
      VALUES ('baseline-set', 'baseline-we', 0, 100, 5, 1, '2026-07-01T10:05:00.000Z');

    INSERT INTO workouts (id, name, started_at, notes, bodyweight_kg)
      VALUES ('legacy-active', 'Push Day', '2026-07-08T10:00:00.000Z', 'felt strong', 81);
    INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type, notes)
      VALUES ('legacy-we', 'legacy-active', '${bench.id}', 0, '${bench.exercise_type}', 'pause reps');
    INSERT INTO logged_sets (id, workout_exercise_id, position, weight, reps, completed, completed_at)
      VALUES ('legacy-set-done', 'legacy-we', 0, 110, 5, 1, '2026-07-08T10:05:00.000Z');
    INSERT INTO logged_sets (id, workout_exercise_id, position, set_type, weight, reps)
      VALUES ('legacy-set-open', 'legacy-we', 1, 'warmup', 60, 10);
  `);

  await migrateToLatest();

  const active = await getActiveWorkoutFromReplica(db);
  expect(active).toMatchObject({ id: 'legacy-active', name: 'Push Day', notes: 'felt strong' });
  const detail = await getWorkoutDetailFromReplica(db, 'legacy-active');
  expect(detail?.exercises).toHaveLength(1);
  expect(detail?.exercises[0]).toMatchObject({ id: 'legacy-we', notes: 'pause reps' });
  expect(
    detail?.exercises[0].sets.map((set) => [set.id, set.set_type, set.weight, set.completed])
  ).toEqual([
    ['legacy-set-done', 'normal', 110, true],
    ['legacy-set-open', 'warmup', 60, false],
  ]);

  const mailbox = await getDesiredPhoneMailbox(db);
  expect(mailbox.candidate?.workout_id).toBe('legacy-active');

  const legacyRow = await db.getFirstAsync('SELECT id FROM workouts WHERE id = $id', {
    $id: 'legacy-active',
  });
  expect(legacyRow).toBeNull();

  const events = await getActiveWorkoutRecordEvents(db, 'legacy-active');
  expect(events.map((event) => event.logged_set_id)).toContain('legacy-set-done');
});
