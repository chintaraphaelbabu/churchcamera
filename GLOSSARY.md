# ChurchCam

A system that converts mobile devices into remote-controlled studio cameras for live video production in OBS Studio with real-time tally signaling, camera telemetry, and intercom communication.

## Language

### Broadcast & Tally

**Tally**:
A visual signaling convention indicating whether a camera's video feed is live, cued, or inactive in the broadcast switcher.
_Avoid_: Status indicator, camera light, state flag

**Program**:
The primary broadcast video feed currently transmitted to viewers or recorded.
_Avoid_: Live feed, on-air, main output

**Preview**:
The staged video feed in the broadcast switcher prepared for the immediate next transition.
_Avoid_: Standby feed, cued source, ready state

**Idle**:
The tally condition of an active camera whose feed is currently absent from both Program and Preview.
_Avoid_: Inactive, off-air, disconnected

**Source Name**:
The case-sensitive identifier binding an individual camera device to its corresponding video input element in the broadcast switcher.
_Avoid_: Camera ID, device label, stream alias

### Camera & Optics

**Focus Peaking**:
A real-time high-contrast edge overlay indicating planes of sharp optical focus on the camera viewfinder.
_Avoid_: Sharpness aid, focus assist, edge highlight

**Lossless Zoom**:
An in-sensor center crop that changes the field of view without software interpolation or pixel degradation.
_Avoid_: Digital zoom, sensor crop, software zoom

**Dual-Layer Zoom**:
A compound framing model combining discrete physical lens selection with continuous in-sensor digital cropping.
_Avoid_: Hybrid zoom, multi-stage zoom

**Rail**:
A dedicated vertical touch slider widget mapped to adjust a single optical or exposure parameter.
_Avoid_: Fader, slider, control bar

**Diopter**:
The unit of reciprocal focal length (m⁻¹) used to express absolute manual focus distance.
_Avoid_: Focus step, focus distance index

### Intercom & Audio

**Talkback**:
A half-duplex voice communication channel linking the broadcast director and camera operators.
_Avoid_: Intercom, voice chat, walkie-talkie

**Push-to-Talk (PTT)**:
A momentary voice transmission model that captures and sends audio exclusively while an input button is actively held.
_Avoid_: Mic toggle, voice activation, open mic

**Director Microphone**:
A broadcast audio channel routing voice from the switcher console to all connected camera phones simultaneously.
_Avoid_: Master mic, PA broadcast, intercom host

### System & Networking

**Relay**:
The central desktop coordination service bridging the broadcast switcher, director intercom, and camera devices.
_Avoid_: Server, broker, gateway, hub

**Bridge**:
The device-side service running on a camera phone that serves the video stream and processes remote camera commands.
_Avoid_: Phone app, client, daemon

**Heartbeat**:
A periodic telemetry transmission sent from a camera phone to report reachability, battery state, and network round-trip time.
_Avoid_: Ping, keepalive, health check

**SSID Cache**:
A persistent key-value store mapping Wi-Fi network identifiers (SSIDs) to their respective relay server host addresses.
_Avoid_: Network profile, Wi-Fi memory, IP cache
