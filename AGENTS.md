# ForgeLog Agent Guide

## Repo Map

- `apps/android`: Phone app in Kotlin and Jetpack Compose. The app is not released yet, so there is no installed data to keep and no backward compatibility to maintain.
- `apps/wearos`: Wear OS app in Kotlin and Jetpack Compose.
- `shared/sync`: Workout sync shared by both apps, in plain Kotlin.
- `data/contracts`: The sync protocol, schema and fixtures. Treat this as the source of truth for both apps.

## Phone App

- `core`: Pure JVM module with domain logic, validation, SQLite repositories, use cases and sync payloads.
- `core/.../db/Schema.kt`: The whole schema as version 1 (database file `SQLite/forgelog.db`). Until the first release, edit it freely. After release, add changes as new entries in `Migrations.kt` and never edit a shipped one.
- `core/.../db/repositories`: SQL lives here. `core/.../application` holds transactional use cases that coordinate repositories.
- `app`: Compose UI. Screens keep state in ViewModels and reach data through `LocalAppServices`.
- The exercise catalog is `app/src/main/assets/exercises.seed.json`.
- Watch sync: workouts are `WorkoutRecord`s (`shared/sync`) stored in `workout_records` and merged only with the shared `merge`; `core/sync` has `PhoneWorkoutStore` (the engine's `WorkoutStore`) and `ReferencePublisher` (routines and profile for the watch); `app/.../sync` has the Data Layer transport and the `WearSyncListenerService`, which merges watch data into the database before its callback returns, even with no UI. `AppContainer.onUiStarted()` starts the engine and the publisher and refreshes on each foreground.

## Phone Tests

- Default to tests on a real database; `StoreRule` (core) and `AppServicesRule` (app) provide one.
- Screen tests run on Robolectric, one `<Screen>Test.kt` per screen; longer journeys go in `<Screen>FlowsTest.kt`. Prefer user-visible assertions.
- Unit and screen tests: `cd apps/android && ./gradlew :core:test :app:testDebugUnitTest`.
- Release build: `cd apps/android && ./gradlew :app:assembleRelease`.
- Maestro flows live in `apps/android/.maestro`: `maestro --device <serial> test apps/android/.maestro`. They clear app data, so always pass `--device`. CI runs a smoke set on PRs and all of them on `main` and nightly.
- After changing a dependency, refresh the lock files (command in `apps/android/build.gradle.kts`).

## Wear OS Tests

- UI lives in `apps/wearos/app/src/main/java/dev/bishnoi/forgelog/wear/ui`.
- Pure Wear logic lives in `apps/wearos/app/src/main/java/dev/bishnoi/forgelog/wear/logic`.
- JVM unit tests for logic, stored state and sync go in `src/test` (use `FakeDataStore` and `FakeDataLayer`; `WatchPhoneSyncTest` covers a whole exchange); anything needing a device or Compose goes in `src/androidTest` and runs on the Gradle managed device.
- Per-screen Compose tests live in the matching `androidTest` package.
- Shared Compose test rule extensions live in `ComposeTestHelpers.kt`.
- Unit tests: `cd apps/wearos && ./gradlew testDebugUnitTest`.
- Compose androidTest compile: `cd apps/wearos && ./gradlew compileDebugAndroidTestKotlin`.
- Full instrumented verification runs through the Gradle managed device task in CI.

## Sync

- `data/contracts/README.md` is the protocol: read it before touching sync, and change it first.
- `shared/sync` has the one implementation of records, merge rules and the sync engine, used by both apps as `:sync`. It is plain Kotlin with no Java or Android APIs so it can become Kotlin Multiplatform for iOS; `checkPortable` fails the build otherwise. Test it with `./gradlew :sync:check` from either app.
- `e2e/phone-watch-sync` tests sync with the real apps on two paired emulators, including while disconnected. Its README has the full setup. Run it before a release that touches sync; it is not in CI.
- Each app supplies only a `WorkoutStore` and a `PeerTransport`. Never merge or stamp workouts outside the shared module.
- When a payload changes, update the README, `sync.schema.json`, `fixtures/v3` and the tests in `shared/sync` together, then both apps.

## Releasing

- Set the same new `versionName` in both apps' `build.gradle.kts`, raise each app's own `versionCode` to match (0.3.1 is `361000301` on the phone and `362000301` on the watch), and add `release-notes/<version>.txt` (at most 500 characters, shown to users on Google Play and on the GitHub release).
- Merging that to `main` publishes the GitHub release and sends it to internal testing on Google Play, where internal testers can install it without waiting for a review.
- To go to production, run the Play Store workflow by hand with `target: production`. It releases the build already in internal or closed testing; it never uploads one. `target: closed-testing` is only for outside testers.
- The Play Store workflow stops if Google is already reviewing something. Run it again later, or tick `restart_review` to replace that review.
- Test the release script with `python3 -m unittest discover .github/scripts`.
- `main` is protected: every change goes through a PR.
- Google Cloud trusts only `.github/workflows/play-store.yml` on `main`, so renaming or moving that file breaks the sign-in.
- Managed publishing is on: approved closed testing and production releases wait for "Publish" in Play Console.
- `docs/play-store-setup.md` explains how to redo the Google Cloud, Play Console and GitHub setup. It is public: keep account details out of it.

## Working Rules

- Keep changes scoped to the layer that owns the behavior.
- Move pure calculations into `domain` or Wear `logic` before reusing them from UI or repositories.
- Preserve existing test style when reorganizing.
- Prefer small focused files with one obvious subject over phase- or plan-history test names.
- Before opening a PR, run the focused tests for the touched area, then the broader phone or Wear commands above.
