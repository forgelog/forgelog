# ForgeLog Agent Guide

## Repo Map

- `apps/mobile`: Expo React Native app in TypeScript.
- `apps/android`: Native Android rewrite of `apps/mobile` in Kotlin and Jetpack Compose. Not yet the shipped app; watch sync is verified on a Galaxy S23 Ultra and a Galaxy Watch (SM-R925F). Same app id, database file and schema as `apps/mobile`.
- `apps/wearos`: Wear OS app in Kotlin and Jetpack Compose.
- `data/contracts`: Shared sync schema and fixtures. Treat this as the contract source of truth for both suites.
- `apps/mobile/modules/wear-sync`: Expo native bridge for phone-to-watch sync.

## Mobile Layers

- `src/domain`: Pure logic with no persistence, navigation, or React dependencies.
- `src/db`: SQLite setup, versioned schema migrations, seed data, and persistence types.
- `src/db/schema.ts`: Immutable initial schema for migration 1. Add future changes as new entries in `src/db/index.ts`.
- `src/db/repositories`: SQL-backed repository APIs. Keep SQL details here.
- `src/application`: Transactional use cases that coordinate repositories.
- `src/screens`: React Native UI and navigation-facing screen behavior.
- `src/components`: Shared UI primitives used across screens.
- `src/navigation`: Root navigator and tab setup.
- `src/theme`: Theme context and color tokens.
- `src/sync`: Transport payloads, sync orchestration, and payload validation.
- `src/validation`: Input parsing and sanitization helpers.
- `src/test-utils`: Shared test helpers. Do not place helpers under `__tests__`.

## Mobile Tests

- Default to real in-memory DB tests for new behavior. `__mocks__/expo-sqlite.js` uses `better-sqlite3`.
- Screen files default to one `<Screen>.test.tsx` per screen.
- When both mocked legacy and real DB navigation-flow styles exist for the same screen, keep the mocked file as `<Screen>.test.tsx` and name the real DB file `<Screen>.flows.test.tsx`.
- Do not mix hoisted `jest.mock()` screen tests with real DB flow tests in the same file.
- Prefer user-visible assertions over repository mock-call assertions in new screen coverage.
- Tests live in a sibling `__tests__` directory next to the code they cover.
- Use `src/test-utils/db.ts`, `src/test-utils/render.tsx`, and `src/test-utils/async.ts` for helpers shared by multiple tests.
- Contract fixtures in `data/contracts/fixtures` and the `validatorDrift` guard are the interim protection until schema codegen exists.
- Maestro E2E flows live in `.maestro`. `pnpm run test:e2e` runs them locally; CI runs the smoke set on PRs and the full set nightly.

## Mobile Commands

- `cd apps/mobile && pnpm test`
- `cd apps/mobile && pnpm run typecheck`
- `cd apps/mobile && pnpm run lint`
- `cd apps/mobile && pnpm run test:e2e`
- `cd apps/mobile && pnpm test --ci --coverage`
- `cd apps/mobile && pnpm run check:coverage`

## Native Android App

- `core`: Pure JVM module with domain logic, validation, SQLite repositories, use cases and sync payloads.
- `app`: Compose UI. Screens keep state in ViewModels and reach data through `LocalAppServices`.
- Watch sync: `core/sync` has the logic (`WearSyncService`); `app/.../sync` has the Play Services transport and the `WearSyncListenerService`, which applies watch data to the database before its callback returns, even with no UI. `AppContainer.onUiStarted()` starts sync and refreshes on each foreground; after that every database write that changes the routine/record/profile snapshot republishes it.
- Until it replaces `apps/mobile`, schema migrations and behavior changes must land in both apps.
- The exercise catalog is packaged from `apps/mobile/src/db/exercises.seed.json`.
- Tests: `cd apps/android && ./gradlew :core:test :app:testDebugUnitTest`.
- Release build: `cd apps/android && ./gradlew :app:assembleRelease`.
- The Maestro flows in `apps/mobile/.maestro` also run against this app. They clear app data, so always pass `--device`.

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
- When sync payloads change, update the schema, fixtures, validators, and both mobile and Wear tests together.
- Keep version-skew and malformed-payload fixtures current.

## Working Rules

- Keep changes scoped to the layer that owns the behavior.
- Move pure calculations into `domain` or Wear `logic` before reusing them from UI or repositories.
- Preserve existing test style when reorganizing; do not convert mocked tests to real DB tests as part of a file move.
- Prefer small focused files with one obvious subject over phase- or plan-history test names.
- Before opening a PR, run the focused tests for the touched area, then the broader mobile or Wear commands above.
