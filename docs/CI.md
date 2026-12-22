# Continuous integration

Pull requests and pushes to `main` run the relay and Android checks in `.github/workflows/ci.yml`.

## Relay job

The job uses Node.js 22, installs the locked dependency graph with `npm ci`, then runs:

```sh
cd obs-relay
npm run lint
npm test
```

The test command runs deterministic unit tests and a local smoke test. It does not require an OBS instance.

## Android job

The job uses the Gradle wrapper with JDK 17 and runs:

```sh
cd android-webcam-bridge
./gradlew ktlintTestSourceSetCheck lintDebug testDebugUnitTest assembleDebug --no-daemon
```

The debug APK is uploaded as a workflow artifact on success. Android reports are uploaded when a check fails. The main-source ktlint task remains advisory until the existing Compose/UI violations are addressed in a focused change.

## Reproducing checks locally

Install Node.js 22 and an Android SDK with API 37, then run the commands above. `npm ci` must be used instead of `npm install` so the checked-in `package-lock.json` is authoritative. Do not commit `local.properties`, SDK paths, build outputs, or certificates.
