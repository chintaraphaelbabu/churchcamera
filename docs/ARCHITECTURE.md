# ChurchCam architecture

## Runtime components

```mermaid
flowchart TB
    subgraph Android[Android phone]
      VM[BridgeViewModel\nState + lifecycle coordinator]
      Camera[CameraSessionController\nCameraX capture + analysis]
      Local[LocalBridgeServer\nHTTP + MJPEG + SSE]
      RelayMgr[RelayManager\nregistration + heartbeat + tally WS]
      UI[Compose dashboard]
      VM --> Camera
      VM --> Local
      VM --> RelayMgr
      UI --> VM
    end

    subgraph Desktop[Streaming computer]
      Relay[relay.js\nExpress + WebSocket + discovery]
      Store[devices.json\natomic local persistence]
      OBS[OBS Studio\nobs-websocket v5]
      Admin[admin/index.html]
      Relay --> Store
      Relay <--> OBS
      Admin --> Relay
    end

    Camera -->|JPEG frames| Local
    Local -->|authenticated direct stream| OBS
    RelayMgr -->|HTTP register/ping| Relay
    Relay -->|tally/audio WebSocket| RelayMgr
    UI -->|tokenized HTTP/SSE| Local
```

## Boundaries

- `BridgeViewModel` owns process-lifetime state and coordinates camera, local server, relay, audio, and network callbacks.
- `CameraSessionController` owns CameraX binding, frame analysis, JPEG encoding, focus peaking, white balance, and face detection.
- `LocalBridgeServer` is a hand-written socket server. It serves the phone dashboard, JSON state/settings/tally endpoints, direct MJPEG frames, and phone audio SSE/HTTP endpoints. Phone routes require the per-install access token. Request lines, targets, headers, active connections, and inbound audio are bounded, and incomplete request headers time out.
- `RelayManager` owns relay discovery, registration, heartbeat, SSID cache, and tally/audio WebSocket reconnect behavior.
- `relay.js` owns OBS connection state, device records, source matching, tally decisions, admin HTTP/SSE, relay WebSocket authentication, and discovery advertisement. It never proxies phone video.

## Main data flows

1. CameraX produces analysis frames. The controller encodes one JPEG and publishes it to the local server.
2. OBS connects directly to `/stream.mjpg?token=...` on the phone.
3. The phone registers its callback URL with the relay and sends a heartbeat every ten seconds.
4. The relay discovers OBS Browser Source URLs and matches a source hostname to the phone callback hostname. A manual source name remains the fallback.
5. OBS scene events cause the relay to calculate PROGRAM, PREVIEW, or IDLE and send a tally message to the authenticated phone WebSocket.
6. Phone audio is exposed to browser clients through SSE. Director audio is sent through the relay WebSocket to connected phones.

## Trust boundaries

- Phone tokenized URLs grant access to the phone dashboard, controls, stream, and audio. They must be treated as credentials.
- Relay bearer tokens grant relay administration and tally identity. The current model has one shared token and no roles.
- The default callback and relay discovery paths are local-network protocols. TLS is optional and self-signed certificates require explicit operator trust.
- `devices.json` contains device names, callback URLs, timestamps, and telemetry. It is local runtime state and must remain untracked.

## Evidence and limits

The relay unit tests and smoke test exercise helper behavior, validation, authentication, device persistence, tally decisions, multiple devices, audio broadcast, stale-device boundaries, and socket replacement. Android tests cover pure settings/math helpers. There is no automated physical-camera, OBS-backed, mobile-network, or end-to-end latency test in this repository.
