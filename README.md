# ChurchCam

ChurchCam turns Android phones into remotely controlled camera bridges for OBS Studio. A phone captures video with CameraX, serves an authenticated MJPEG stream directly to OBS, and receives tally and director-audio messages through a Node.js relay. The relay does not proxy video.

This repository is an active open-source project. The implementation and tests are the source of truth. Performance and production-readiness claims are intentionally limited to behavior verified by the checked-in code and automated tests.

## What is implemented

- Android CameraX capture with resolution, frame-rate, lens, focus, ISO, shutter, white balance, exposure compensation, zoom, focus peaking, and ML Kit face tracking controls
- Authenticated phone dashboard, state API, settings API, tally API, MJPEG stream, and audio SSE/HTTP endpoints
- Node.js relay with OBS WebSocket v5 integration, authenticated registration and heartbeat APIs, tally WebSocket delivery, DNS-SD advertisement, UDP discovery fallback, and a browser admin panel
- Automatic OBS Browser Source matching by phone callback hostname, with manual source-name fallback
- Push-to-talk audio between the phone, browser dashboard, and relay-connected phones
- JVM unit tests for Android helpers and deterministic Node.js relay unit/smoke tests

## Architecture

```mermaid
flowchart LR
    Phone[Android Bridge\nCameraX + Compose\nLocalBridgeServer]
    Relay[Node.js Relay\nOBS integration + tally\nregistration + audio]
    OBS[OBS Studio\nBrowser Sources\nobs-websocket v5]
    Operator[Operator browser\nphone dashboard]
    Admin[Relay admin browser]

    Phone -->|direct authenticated MJPEG| OBS
    Phone -->|Bearer HTTP register/ping\n/tally WebSocket| Relay
    Relay -->|obs-websocket v5| OBS
    Operator -->|tokenized HTTP/SSE controls| Phone
    Admin -->|Bearer API + SSE| Relay
    Relay -->|tally + director audio| Phone
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for component boundaries, data flows, and trust boundaries.

## Prerequisites

- Android Studio with Android SDK API 37 and a physical Android device with a camera
- JDK 17 for the Android build
- Node.js 22 and npm 10 or newer for the relay
- OBS Studio with obs-websocket v5 enabled
- A network where the phone can reach the relay and OBS can reach the phone. Guest Wi-Fi and client isolation can require manual IP entry.

## Build the Android app

```bash
cd android-webcam-bridge
./gradlew assembleDebug --no-daemon
```

Install `app/build/outputs/apk/debug/app-debug.apk` on the phone. Release builds require signing properties supplied outside the repository. See [android-webcam-bridge/README.md](android-webcam-bridge/README.md).

## Run the relay

Create a strong relay token and keep it private.

```bash
cd obs-relay
npm ci
export RELAY_AUTH_TOKEN="$(openssl rand -hex 32)"
npm start
```

PowerShell equivalent:

```powershell
cd obs-relay
npm ci
$env:RELAY_AUTH_TOKEN = (openssl rand -hex 32)
npm start
```

Open `http://localhost:3000` and enter the same token in the admin page. The static page can load without a token, but API requests and the event stream require the Bearer token. The relay exits when no token is configured unless `RELAY_ALLOW_INSECURE=true` is explicitly set for local tests.

TLS is optional for local development. For a secure LAN deployment, configure an operator-managed PKCS#12 file with `TLS_PFX` and a unique `TLS_PASSWORD`. Generated certificates and passwords must stay outside the repository. The phone can also serve HTTPS on port 8788 using its per-install AndroidKeyStore certificate.

## Connect a phone to OBS

1. Open ChurchCam and grant camera and microphone permissions.
2. Open the phone's Connection Details drawer and copy the authenticated dashboard and OBS stream URLs. Treat the tokenized URLs as credentials.
3. In OBS, enable the obs-websocket v5 server on its configured port.
4. Add an OBS Browser Source using the complete phone stream URL, including `?token=...`. OBS connects directly to the phone at `/stream.mjpg`.
5. In the phone dashboard Relay section, enter the relay URL and the same `RELAY_AUTH_TOKEN`, then save. The app registers and heartbeats with the relay and maintains the tally WebSocket.
6. Switch OBS scenes and confirm the phone border changes to PROGRAM, PREVIEW, or IDLE.

Relay discovery uses DNS-SD `_churchcam._tcp` where Android network services support it, with UDP broadcast on port 9999 and an SSID-aware cache as fallbacks. Manual relay IP entry is the reliable option on isolated networks.

## Test and lint

Relay checks are deterministic and do not require OBS.

```bash
cd obs-relay
npm ci
npm run lint
npm test
npm audit --omit=dev --audit-level=high
```

Android checks require API 37 and JDK 17.

```bash
cd android-webcam-bridge
./gradlew ktlintTestSourceSetCheck lintDebug testDebugUnitTest assembleDebug --no-daemon
```

Run both groups with `./scripts/reproducible-smoke.sh`. CI runs the same commands. The main-source Android ktlint task is currently advisory because the existing Compose/UI source has known style violations.

## Continuous integration

Every pull request and push to `main` runs the locked relay install, ESLint, deterministic relay unit and smoke tests, Android test-source ktlint, Android lint, JVM unit tests, and a debug APK build. See [docs/CI.md](docs/CI.md) for exact commands and local prerequisites. Main-source ktlint remains advisory because the existing Compose/UI source has known style violations.

## Troubleshooting

- **Relay exits at startup**. Set `RELAY_AUTH_TOKEN`. Use `RELAY_ALLOW_INSECURE=true` only for a local test process.
- **Phone cannot register**. Confirm the phone can reach the relay host and that the phone's relay token exactly matches `RELAY_AUTH_TOKEN`. Client isolation often blocks discovery and direct callbacks.
- **OBS shows no video**. Use the full tokenized phone stream URL, confirm OBS can reach the phone IP, and check the phone dashboard's connected-client count.
- **Tally remains IDLE**. Verify the relay is connected to OBS, the Browser Source URL uses the phone's callback hostname, and the admin card shows an AUTO match or a correct manual Source Name.
- **Dashboard returns 401**. Re-copy the URL from Connection Details. The phone's per-install access token is required for dashboard, API, stream, and audio endpoints.
- **Android build cannot find SDK**. Install API 37 and set `ANDROID_HOME` or `android-webcam-bridge/local.properties` locally. Do not commit `local.properties`.
- **Background streaming stops**. Android process death, OEM battery policies, missing notification permission, and camera HAL behavior can stop a foreground stream. See [android-webcam-bridge/problems.md](android-webcam-bridge/problems.md).

## Security model and limitations

- Relay API and SSE requests use `Authorization: Bearer <RELAY_AUTH_TOKEN>` unless insecure mode is explicitly enabled.
- Relay tally WebSockets authenticate a token and an already registered device id.
- Phone dashboard, control, stream, and audio endpoints use a per-install access token in the URL. Anyone who obtains a tokenized URL can view and control that phone.
- LAN connectivity is a trust boundary. Tokens do not provide user accounts, role separation, certificate pinning, or internet-facing hardening.
- The default phone callback is plain HTTP on the local network. Relay HTTPS and phone HTTPS require operator-managed trust decisions for self-signed certificates.
- The phone local server bounds request lines, targets, headers, active connections, and inbound audio payloads. This limits resource abuse but does not provide user accounts or internet-facing hardening.
- MJPEG is bandwidth-heavy and there is no adaptive quality or H.264/WebRTC transport.
- Relay and Android process lifecycles depend on the host OS, network, OBS availability, and device camera capabilities.

Read the full [known limitations](android-webcam-bridge/problems.md). Do not treat ChurchCam as a v1.0 production broadcast system until the release checklist is complete.

## Project layout

```text
android-webcam-bridge/   Android Kotlin/Compose app and JVM tests
obs-relay/               Node.js relay, admin UI, Lua launcher, and tests
docs/                    Architecture, maintainer plan, and CI guidance
scripts/                 Reproducible local checks
.github/workflows/       CI, release verification, and security workflows
```

## Demo workflow

For a short demonstration, run the relay with a token, install the debug APK, open the phone dashboard, copy its authenticated stream URL into an OBS Browser Source, then set the relay host and token on the phone. Register a second phone to show automatic source matching and multiple-device tally. Toggle Program and Preview scenes in OBS while recording the phone border and relay admin cards. This workflow demonstrates implemented behavior without claiming a latency target.

## CV-ready project description

ChurchCam is an open-source Android-to-OBS camera bridge. It combines a CameraX phone app, an authenticated local MJPEG server, and a Node.js relay integrated with obs-websocket v5 to provide remote camera controls, automatic source matching, real-time tally delivery, and push-to-talk intercom across a local network. The repository includes deterministic relay protocol tests, focused Android JVM tests, reproducible build scripts, CI, security checks, and documented operational limits.

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md), use a feature branch, keep commits focused, run the relevant checks, and open a pull request targeting `main`. Never commit tokens, passwords, certificates, generated artifacts, or machine-specific paths.
