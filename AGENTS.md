# AGENTS.md — enfilade-mobile

Native Android client for **enfilade** (`Kotlin`, `Jetpack Compose`, `AndroidX Media3`).

## Rules
- Never import code from sibling repos via `../`. Follow `enfilade-spec` `/api/v1`.
- Keep `QueueEngine.kt` pure Kotlin (unit-testable without Android/Robolectric).
- Keep `EnfiladeMediaService` using `MediaLibraryService` so background playback, audio focus, lock-screen controls, and **Android Auto** work out of the box.
- Never log passwords, access tokens, or `?st=` stream tokens.
- Never commit `local.properties`, keystores, or APKs.

## Commits
Use Conventional Commits (`feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`).
