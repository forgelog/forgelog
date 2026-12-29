# ForgeLog Agent Guide

## Repo Map

- `apps/android`: Phone app in Kotlin and Jetpack Compose. It replaced a React Native app and upgrades that app's database in place, so the app id, database file and shipped schema must not change.
- `apps/wearos`: Wear OS app in Kotlin and Jetpack Compose.
- `data/contracts`: Shared sync schema and fixtures. Treat this as the contract source of truth for both suites.

## Phone App

- `core`: Pure JVM module with domain logic, validation, SQLite repositories, use cases and sync payloads.
- `core/.../db/Schema.kt`: Immutable initial schema for migration 1. Add changes as new entries in `Migrations.kt`; never edit a shipped one.
- `core/.../db/repositories`: SQL lives here. `core/.../application` holds transactional use cases that coordinate repositories.
- `app`: Compose UI. Screens keep state in ViewModels and reach data through `LocalAppServices`.
- The exercise catalog is `app/src/main/assets/exercises.seed.json`.
- Watch sync: `core/sync` has the logic (`WearSyncService`); `app/.../sync` has the Play Services transport and the `WearSyncListenerService`, which applies watch data to the database before its callback returns, even with no UI. `AppContainer.onUiStarted()` starts sync and refreshes on each foreground; after that every database write that changes the routine/record/profile snapshot republishes it.

## Phone Tests

- Default to tests on a real database; `StoreRule` (core) and `AppServicesRule` (app) provide one.
- Screen tests run on Robolectric, one `<Screen>Test.kt` per screen; longer journeys go in `<Screen>FlowsTest.kt`. Prefer user-visible assertions.
- `core/src/test/resources/shipped-schema` is the schema on users' devices. Never edit it.
- Unit and screen tests: `cd apps/android && ./gradlew :core:test :app:testDebugUnitTest`.
- Release build: `cd apps/android && ./gradlew :app:assembleRelease`.
- Maestro flows live in `apps/android/.maestro`: `maestro --device <serial> test apps/android/.maestro`. They clear app data, so always pass `--device`. CI runs a smoke set on PRs and all of them on `main` and nightly.
- After changing a dependency, refresh the lock files (command in `apps/android/build.gradle.kts`).

## Wear OS Tests

- UI lives in `apps/wearos/app/src/main/java/dev/bishnoi/forgelog/wear/ui`.
- Pure Wear logic lives in `apps/wearos/app/src/main/java/dev/bishnoi/forgelog/wear/logic`.
- JVM unit tests for pure logic and sync models go in `src/test`; anything needing Room, ViewModels, or Compose goes in `src/androidTest` and runs on the Gradle managed device.
- Per-screen Compose tests live in the matching `androidTest` package.
- Shared Compose test rule extensions live in `ComposeTestHelpers.kt`.
- Unit tests: `cd apps/wearos && ./gradlew testDebugUnitTest`.
- Compose androidTest compile: `cd apps/wearos && ./gradlew compileDebugAndroidTestKotlin`.
- Full instrumented verification runs through the Gradle managed device task in CI.

## Sync Contracts

- Both apps consume the contract shape from `data/contracts`.
- When sync payloads change, update the schema, fixtures, validators, and both phone and Wear tests together.
- Keep version-skew and malformed-payload fixtures current.

## Working Rules

- Keep changes scoped to the layer that owns the behavior.
- Move pure calculations into `domain` or Wear `logic` before reusing them from UI or repositories.
- Preserve existing test style when reorganizing.
- Prefer small focused files with one obvious subject over phase- or plan-history test names.
- Before opening a PR, run the focused tests for the touched area, then the broader phone or Wear commands above.
