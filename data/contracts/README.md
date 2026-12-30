# Phone and watch sync, protocol 3

The phone and the watch each keep a full copy of every open workout, can both edit it while out of
range, and end up with the same workout once they reconnect. Nothing here depends on a platform:
the records and merge rules live in `shared/sync` (plain Kotlin, no Java or Android APIs), and each
app supplies only storage and transport.

## Stamps

Every value that can change carries a stamp: `"<ms>:<writer>"`, where writer is `phone` or `watch`.
A new stamp is `max(now, highest ms anywhere in the record + 1)`, `seen_ms` (below) included, so an
edit always outranks everything its author had seen, even when a clock is wrong. Stamps order by ms,
then by writer name.

## Workout record

One JSON object per workout: `protocol_version`, `min_reader_version`, `workout_id`,
`started_at_ms`, `lifecycle`, `fields`, `exercises[]`, each with `sets[]`.

- An exercise or set has a base stamp `at` and, in `changes`, the stamps of the values that differ
  from it. On the wire `at` is the lowest stamp of the entry, so equal states encode identically.
- Independently stamped values. Workout: `routine_id`, `routine_structure_version`, `name`, `notes`,
  `bodyweight_kg`. Exercise: `position`, `superset_group_id`, `notes`. Set: `position`, `set_type`,
  `weight`, `reps`, `duration_seconds`, `distance_meters`, `rpe`, and `completion` (`completed`
  together with `completed_at_ms`). An exercise's identity (`exercise_id`, `exercise_name`,
  `exercise_type`, source ids) never changes.
- A deleted exercise or set is only its `id` and `deleted_at`.
- `lifecycle` is `active`, `finished` (with `ended_at_ms`) or `discarded`, with its stamp.
- Entries are sorted by id.

## Merge

`merge(a, b)` is commutative, associative and idempotent.

- Entries are matched by id; one that only one side has is kept.
- Each value: the higher stamp wins. Equal stamps with different values (which a correct
  app never produces) resolve by comparing the encoded values.
- Deleted wins over anything and is permanent, and keeps its own stamp, so the device that deleted
  something still knows it has to send that. Of two deletions the higher stamp wins.
- A deletion drops the stamps of what it replaced. If one of them was the highest in the record, the
  record keeps that ms in `seen_ms`, and the next stamp is above it even after a backwards clock
  jump. `seen_ms` is absent when a stamp in the record is as high.
- A discard also applies to sets the other device logged before it knew. Only a finish keeps them.
- Lifecycle: finished beats discarded beats active; within one kind the higher stamp wins.
  Finishing does not freeze the workout: sets the other device logged still merge in.
- The saved end time is the later of `ended_at_ms` and the last completed set.
- Workouts with different ids never affect each other. Two can be active when
  each device started one while disconnected. The phone then asks which to keep and discards the
  other. Until that arrives, the watch stays on the one last started or opened there, and otherwise
  shows the most recently started.

## Delivery

Each device writes only its own items.

| Item | Path | Written by |
| --- | --- | --- |
| Its copy of a workout | `/forgelog/v3/workout/<writer>/<workout id>` | both |
| What it has saved from the other | `/forgelog/v3/acks/<writer>` | both |
| Routine list | `/forgelog/v3/routines` | phone |
| One routine and the records of its exercises | `/forgelog/v3/routine/<routine id>` | phone |
| Profile | `/forgelog/v3/profile` | phone |
| "Send me everything" message | `/forgelog/v3/request-sync` | watch |

- A record's *revision* for a writer is the highest ms that writer stamped in it. `acks` maps
  workout id to the other device's revision that has been merged **and saved**. It is taken from the
  copy received, because merging in a deletion can lower a revision.
- A device publishes its copy while its own revision is above the acknowledged one. An edit that
  only came from the other device is never echoed back.
- On receiving a copy: merge, save, then acknowledge. A copy that cannot be read or saved is logged
  and not acknowledged, so its author keeps it. One bad workout never blocks another.
- An item is removed once its workout is finished or discarded and its revision is acknowledged.
  While a workout is active the item stays, so a reinstalled app gets back what the other device
  last published. Edits the reinstalled app itself had made are not echoed, so those can be missing.
- An acknowledgement is dropped once the item it refers to is gone.
- After closing and acknowledging a workout the watch drops it and remembers only its id, so a late
  copy cannot reopen it. The phone keeps its records.
- At start each device reads everything the other has written, so a missed event is only a delay.

## Routines

The routine list has the ids in order, a content hash for each, and `published_at_ms`. The watch
shows a listed routine once it has it. A routine carries only what the watch uses. An answer to
`request-sync` always rewrites the list with a new `published_at_ms`, which is how the watch knows
the sync really happened.

## Versions

- Readers ignore fields they do not know. Because each device writes only its own copy, an older app
  cannot erase what a newer one wrote.
- A reader refuses a payload whose `min_reader_version` is above its own version. Raise it only for
  a change that older apps would misread.
