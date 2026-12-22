# ChurchCam release procedure

ChurchCam releases are tagged `vMAJOR.MINOR.PATCH` from `main`. A release candidate must be reviewed and merged before the tag is created. The release workflow publishes the Android artifacts and an OBS relay archive after both verification jobs pass.

## Reproducible pre-release checks

Run these commands from a clean checkout with Node.js 22, npm 10 or newer, JDK 17, Gradle through the Android wrapper, and Android SDK API 37 configured.

```sh
./scripts/reproducible-smoke.sh
```

The script runs `npm ci`, relay lint, relay unit/smoke tests, Android test-source ktlint, Android lint, Android JVM unit tests, and a debug APK build. It does not require OBS, a physical phone, or an external network.

For a manual run:

```sh
(cd obs-relay && npm ci && npm run lint && npm test && npm audit --omit=dev --audit-level=high)
(cd android-webcam-bridge && ./gradlew ktlintTestSourceSetCheck lintDebug testDebugUnitTest assembleDebug --no-daemon)
```

## Release checklist

- [ ] PRs for the release are reviewed and merged in dependency order.
- [ ] The working tree contains no certificates, private keys, tokens, passwords, `local.properties`, generated graph output, or APK/baseline artifacts.
- [ ] The complete smoke procedure passes from a clean checkout.
- [ ] GitHub Actions CI and security jobs pass on the release commit.
- [ ] `CHANGELOG.md` has a dated entry and verified known limitations.
- [ ] Android `versionCode` and `versionName` match the intended release policy.
- [ ] Relay and Android setup instructions were tested on a clean checkout.
- [ ] Signing secrets are configured in GitHub Actions, or the release is explicitly documented as unsigned.
- [ ] A maintainer reviews the generated archives before publishing.

The workflow does not create a release until its verification jobs pass. Creating a release remains a deliberate maintainer action.
