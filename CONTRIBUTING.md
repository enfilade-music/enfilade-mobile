# Contributing to enfilade-mobile

1. Keep `QueueEngine.kt` pure Kotlin (no Android framework imports) so unit tests run fast on JVM.
2. Never import code from sibling repos via relative paths (`../`). Consume the `enfilade-spec` `/api/v1` contract.
3. Never log passwords, access tokens, or signed `?st=` stream tokens.
4. Use Conventional Commits (`feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`).
