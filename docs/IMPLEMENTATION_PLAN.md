# ChurchCam Maintainer Implementation Plan

Date: 2026-12-22

## Goal

Turn the current ChurchCam prototype into a credible, reviewable open-source project while preserving working camera, relay, tally, and intercom behavior. Every material change will be made on a feature branch and proposed through a pull request. `main` will not be pushed to or merged by this effort.

## Baseline audit

### Verified facts

- The repository default branch is `main`, currently at `352faae` (`Initialize bridge state lock before startup`).
- The repository has two primary runtime components: an Android/Kotlin/Compose app under `android-webcam-bridge` and a Node.js/JavaScript relay under `obs-relay`. It also contains an OBS Lua auto-start script and Markdown documentation.
- Existing CI is in `.github/workflows/ci.yml` and runs relay lint/tests plus Android ktlint, Android lint, unit tests, and a debug APK build. Release verification is in `.github/workflows/release.yml`.
- Relay package scripts are `npm run lint` and `npm test`. `npm test` runs `node --test test/unit.js` and `node test/smoke.js`.
- Android's documented local checks are Gradle tasks including `ktlintTestSourceSetCheck`, `lintDebug`, `testDebugUnitTest`, and `assembleDebug`.
- The relay requires `RELAY_AUTH_TOKEN` unless `RELAY_ALLOW_INSECURE=true` is set. HTTP authentication uses a Bearer token and phone WebSocket authentication uses a token message. This is verified in `obs-relay/relay.js`.
- The relay exposes HTTP, HTTPS when a PKCS#12 file is available, WebSocket, SSE, and phone registration/audio endpoints. Phone endpoints use per-install access tokens in `LocalBridgeAuthorization.kt` and `LocalBridgeServer.kt`.
- The relay currently commits `obs-relay/certs/relay.crt`, `relay.key`, and `relay.p12`. Their contents and provenance require security review before release.
- Existing relay unit and smoke tests cover several helper functions, registration validation, tally decisions, device persistence, authenticated HTTP access, and replacement WebSocket connections.
- The README describes direct phone-to-OBS MJPEG streaming, relay registration, tally, intercom, and discovery. Its final limitation statement saying that relay/phone endpoints have no authentication conflicts with the current code and is stale.
- GitHub currently shows one open pull request, `feature/intercom-camera-integration`, and recent CI runs include successful runs on `main` plus a previously failed Dependabot Android dependency run. No open issues were returned by `gh issue list`.

### Assumptions to validate

- A clean checkout has the Android SDK and required API 37 platform available in the build environment. This must be confirmed by a local Gradle run and CI.
- The committed certificate files are development-only artifacts, but this is not safe to assume until their history and fingerprints are checked. They will be treated as sensitive until proven otherwise.
- The README's endpoint and TLS descriptions reflect intended behavior, but each endpoint must be checked against route registration and authentication middleware before being called accurate.
- The current repository state is the correct baseline for all six feature branches. Branch ancestry and worktree cleanliness will be checked before each branch is created.

## Workstreams and branch boundaries

1. `chore/baseline-build-and-ci` will make Android and relay checks reproducible, improve actionable CI, and add the CI README section.
2. `test/relay-and-protocol-coverage` will add deterministic relay coverage for registration, expiry, cleanup, tally, source matching, reconnects, malformed requests, multiple devices, and authentication failures.
3. `refactor/android-state-and-camera` will make small lifecycle/state/error-handling improvements and add focused Kotlin state/settings tests without rewriting the camera pipeline.
4. `security/harden-network-endpoints` will audit and harden HTTP, WebSocket, MJPEG, SSE, registration, CORS, limits, logging, and TLS behavior, then document the real security model and limitations.
5. `docs/cv-ready-project` will rewrite project documentation, add architecture and contributor/release guidance, and keep only verified measurements.
6. `quality/reproducible-release` will add formatting/lint and scanning configuration where useful, a versioning/release policy, a reproducible smoke procedure, and a release checklist. It will not publish a release.

Each workstream must have focused commits, local test evidence, a pull request targeting `main`, and a PR description containing summary, implementation details, tests, risks, and follow-up work. Dependent PRs will link earlier PRs and remain unmerged until reviewed.

## Validation sequence

1. Capture the baseline commands and failures before changing behavior.
2. Implement the six workstreams on separate branches from the baseline default branch.
3. Run each branch's focused tests locally and open its PR.
4. Rebase or update only when needed to resolve review findings, never by rewriting published history.
5. Run the complete local suite from a clean combined checkout and inspect every PR's GitHub Actions result.
6. Review the combined diff for conflicting assumptions, duplicate logic, security regressions, and documentation drift.
7. Produce a final maintainer report that separates completed work, recommendations, verified evidence, remaining limitations, merge order, and v1.0 blockers.

## Explicit non-goals

- No direct push to `main`.
- No automatic PR merges.
- No large Android rewrite.
- No unverified production-readiness or latency claims.
- No release creation until the release checklist and required checks pass.
