# Crumb

Single-user Android bookmark manager for Twitter & Reddit. Kotlin + Jetpack Compose, brutalist mono design.

## Features

- Twitter bookmark cards render images (single and 2×2 grid), inline video
  (HLS/DASH), link previews, and quoted tweets
- Full-screen zoomable image viewer
- Feed sorted by when items were saved, with an accurate saved count and per-card
  number
- Type filters (images, video, links, articles, threads, text)
- Reddit bookmarks with OAuth sign-in
- Firebase (Google) sign-in; X bookmarks are synced on the server by Cloud
  Functions and read by the app from Firestore

## Build

Prerequisites:

- JDK 17 and the Android SDK (compileSdk 36)
- `app/google-services.json` for the Firebase project `crumbs-a4fdb`
- The Web OAuth client ID that Google sign-in uses: the Type-3 (web) OAuth client
  of the Firebase project. Supply it in either way:
  - `firebase.webOauthClientId=<client id>` in `local.properties`, or
  - the `FIREBASE_WEB_OAUTH_CLIENT_ID` environment variable (the release
    workflows read the repository secret of that name).

  A missing ID fails a local debug build and every release build; a CI debug
  build only warns.

```
./gradlew :app:assembleDebug
```

Release variant (unsigned unless `SIGNING_STORE_FILE` is exported):

```
./gradlew :app:assembleRelease
```

## Test

```
./gradlew test
```

Screenshot goldens are rendered on Linux (CI runs ubuntu-24.04), so
`verifyRoborazziDebug` reports false differences on Windows and macOS. Verify
or re-record them under WSL or Linux:

```
bash scripts/verify-goldens-linux.sh
bash scripts/record-goldens-linux.sh
```

Cloud Functions (in `functions/`):

```
cd functions && npm ci && npm run lint && npm test
```

Instrumentation tests (require a running emulator):

```
./gradlew :app:connectedDebugAndroidTest
```

Release-cleanliness gate (confirms `DebugDataInjector` is excluded from release APK):

```
./gradlew :app:verifyReleaseDebugInjectorAbsent
```

## End-to-end (Maestro)

Prereqs:

- Android Studio + AVD profile `Medium_Phone_API_36`
- [Maestro CLI](https://docs.maestro.dev/getting-started/installing-maestro) ≥ 2.4
- [lazylogcat](https://github.com/parfenovvs/lazylogcat) for filtered log capture

Run (Windows):

```
pwsh scripts/run-maestro.ps1
```

Run (macOS / Linux / Git Bash):

```
bash scripts/run-maestro.sh
```

Either script boots the AVD, installs `app-debug.apk`, captures package-scoped logs to `build/maestro-logs/<timestamp>.log`, runs the seeded, session-free smoke set (seven flows), and stops the emulator.

Manual fallback (with the emulator already running):

```
./gradlew :app:installDebug
maestro test maestro/happy_path.yaml maestro/long_press.yaml maestro/filter_overlay.yaml maestro/sync_error.yaml maestro/search_screen.yaml maestro/thread_detail.yaml maestro/thread_flag.yaml
```

The other flows in `maestro/` are not in the smoke set: they need a signed-in
session (for example `sign_in_google.yaml`, `connect_x_blocking.yaml`,
`pull_to_refresh.yaml`) or a particular seed (`debug_action=seed_*`, for example
`pending_delete_swipe.yaml`, `upgrade_install.yaml`).

Flows depend on the debug-only `DebugDataInjector`, which seeds the Room database with fake bookmarks and tags when launched with `debug_action=seed`. The injector lives in `app/src/debug/` and is excluded from release builds by AGP source-set rules.

## Backend (Cloud Functions)

Bookmark sync runs server-side in `functions/` (TypeScript, Firebase Functions
Gen 2, region europe-west2): a twice-daily scheduled poll plus an on-demand
refresh, writing each user's bookmarks under `users/{uid}/` in Firestore.

- Deploy a function with its codebase-qualified name, for example
  `firebase deploy --only functions:crumb-oauth:triggerPoll --project crumbs-a4fdb`.
- Before deploying `firestore.rules`, the allowlist document
  `config/allowed_emails` (`{ emails: { "<verified email>": true } }`) must exist,
  or every client read is denied.
- `scripts/verify-function-iam.sh <uid>` audits the runtime service account of
  every deployed function.

## Project layout

- `app/` — Compose app, NavHost, screens
- `core/designsystem/` — brutalist design system (theme + components + layouts)
- `core/data/` — cross-module data types
- `core/pref/` — DataStore-backed preferences (auth tokens)
- `core/models/` — shared data classes
- `feature/twitter/`, `feature/reddit/` — provider integrations + per-feed view models
- `functions/` — Cloud Functions: X OAuth, bookmark poll, link enrichment, backfills
- `iframely/` — the self-hosted link-preview service (Cloud Run image)
- `firebase.json`, `firestore.rules`, `firestore.indexes.json` — Firebase config
- `scripts/` — Maestro runners, Linux golden scripts, operator scripts
- `maestro/` — end-to-end flows

## Documentation

- [Understanding how Twitter bookmark cards get their data](docs/twitter-bookmark-rendering.md)
  — design rationale for timestamps, feed sort, media, quoted tweets, and link previews
- [CHANGELOG](CHANGELOG.md) — notable changes by release
