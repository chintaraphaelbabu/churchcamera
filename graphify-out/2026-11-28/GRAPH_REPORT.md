# Graph Report - churchcamera  (2026-11-28)

## Corpus Check
- Corpus is ~22,580 words - fits in a single context window. You may not need a graph.

## Summary
- 520 nodes · 904 edges · 31 communities (12 shown, 19 thin omitted)
- Extraction: 94% EXTRACTED · 6% INFERRED · 0% AMBIGUOUS · INFERRED: 54 edges (avg confidence: 0.88)
- Token cost: 0 input · 0 output

## Community Hubs (Navigation)
- OBS Relay Server
- Camera Session Controller
- Network & Relay Discovery
- Project Documentation
- Main Activity & UI Screen
- Bridge Data Models
- OBS Relay Dependencies
- UI Permission & Selection
- Bridge HTML & Local Server
- Focus Rail Controls
- Top Strip UI Controls
- Connection Details Drawer
- Vertical Slider Component
- Foreground Service
- Bottom Strip Controls
- Figma Design Assets
- Camera Screen Composables
- Overlay Control Component
- Rail Type Enum
- App Theme
- OBS Lua Plugin
- Known Problems
- Relay Environment Vars

## God Nodes (most connected - your core abstractions)
1. `RelayManager` - 34 edges
2. `CameraSessionController` - 20 edges
3. `BridgeState` - 17 edges
4. `LocalBridgeServer` - 17 edges
5. `CameraScreen()` - 16 edges
6. `ChurchCam Project Overview` - 14 edges
7. `collectDiagnostics()` - 11 edges
8. `evaluateTally()` - 11 edges
9. `BridgeSettings` - 10 edges
10. `startAdmin()` - 9 edges

## Surprising Connections (you probably didn't know these)
- `OBS Tally Relay README` --semantically_similar_to--> `Tally Setup HOWTO`  [INFERRED] [semantically similar]
  obs-relay/README.md → HOWTO.md
- `WebSocket Tally Push Protocol` --semantically_similar_to--> `Tally States (PROGRAM/PREVIEW/IDLE)`  [INFERRED] [semantically similar]
  obs-relay/README.md → HOWTO.md
- `ChurchCam Project Overview` --semantically_similar_to--> `Android Webcam Bridge README (StreamCam Pro)`  [INFERRED] [semantically similar]
  README.md → android-webcam-bridge/README.md
- `Half-Duplex Audio Design` --semantically_similar_to--> `Audio Intercom (Push-to-Talk)`  [INFERRED] [semantically similar]
  android-webcam-bridge/README.md → README.md
- `Relay Admin Panel` --semantically_similar_to--> `Admin Panel UI (index.html)`  [INFERRED] [semantically similar]
  README.md → obs-relay/admin/index.html

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **OBS Tally Pipeline** — readme_obs_websocket_v5, obs_relay_readme_relay_js, obs_relay_readme_websocket_tally_push, howto_tally_states, obs_relay_admin_index_tally_visualization [EXTRACTED 0.95]
- **Android App Core Architecture** — readme_bridgeviewmodel, readme_camerasessioncontroller, readme_localbridgeserver, readme_relaymanager, readme_foreground_service [EXTRACTED 0.95]
- **Relay Discovery Mechanisms** — readme_ssid_relay_discovery, readme_udp_broadcast_discovery, howto_phone_registration [INFERRED 0.85]
- **Figma UI Icon Set** — figma_assets_add_circle, figma_assets_arrow, figma_assets_edit_icon, figma_assets_minus, figma_assets_plus [INFERRED 0.85]
- **App Branding Icons** — icon, android_webcam_bridge_app_src_main_res_drawable_app_icon [INFERRED 0.75]

## Communities (31 total, 19 thin omitted)

### Community 0 - "OBS Relay Server"
Cohesion: 0.07
Nodes (42): adminClients, collectDiagnostics(), connectLoop(), connectOnce(), DEVICE_GC_AGE_MS, DEVICE_STALE_MS, devices, DEVICES_FILE (+34 more)

### Community 2 - "Network & Relay Discovery"
Cohesion: 0.10
Nodes (4): findLocalIpv4Address(), RelayDiscovery, RelayManager, WebSocketListener

### Community 3 - "Project Documentation"
Cohesion: 0.07
Nodes (42): Android Webcam Bridge README (StreamCam Pro), Android App Architecture, Lossless Digital Zoom, Figma Design Link, Heartbeat Mechanism, Phone Registration Flow, Tally Setup HOWTO, Tally States (PROGRAM/PREVIEW/IDLE) (+34 more)

### Community 5 - "Bridge Data Models"
Cohesion: 0.08
Nodes (14): BridgeSettings, DetectedFace, formatShutter(), LensInfo, ResolutionPreset, P1080, P1440, P4K (+6 more)

### Community 7 - "OBS Relay Dependencies"
Cohesion: 0.10
Nodes (24): dependencies, express@^4.18.2, node-fetch@^2.6.7, obs-websocket-js@^5.0.0, ws@^8.21.1, description, devDependencies, eslint@^10.7.0 (+16 more)

### Community 10 - "Focus Rail Controls"
Cohesion: 0.18
Nodes (4): focusDistanceLabel(), FocusRail(), VerticalSlider(), ZoomRail()

### Community 11 - "Top Strip UI Controls"
Cohesion: 0.22
Nodes (9): BridgeState, CircleButton(), InfoBadge(), PttButton(), StatusBadge(), TopInfoBar(), TopStrip(), Android App Icon (+1 more)

### Community 14 - "Connection Details Drawer"
Cohesion: 0.19
Nodes (4): ConnectionDetailsDrawer(), ConnectionField(), FrameRateSelector(), LensSelector()

### Community 18 - "Figma Design Assets"
Cohesion: 0.32
Nodes (8): Add Circle Icon (SVG), Arrow Icon (SVG), Edit Icon (SVG), Figma Design Mockup, Minus Button Icon (SVG), Plus Button Icon (SVG), Preview Background Image, Figma UI Design Assets

### Community 19 - "Camera Screen Composables"
Cohesion: 0.29
Nodes (3): CameraScreen(), SelectionTray(), SettingsTray()

### Community 20 - "Overlay Control Component"
Cohesion: 0.33
Nodes (5): OverlayControl, ISO, RESOLUTION, SHUTTER, WB

### Community 21 - "Rail Type Enum"
Cohesion: 0.40
Nodes (5): RailType, FOCUS, ISO, SHUTTER, ZOOM

## Knowledge Gaps
- **30 isolated node(s):** `IDLE`, `PREVIEW`, `PROGRAM`, `P720`, `P1080` (+25 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 216 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **19 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `RelayManager` connect `Network & Relay Discovery` to `Bridge Data Models`, `Relay Manager & Coroutines`, `Bridge ViewModel & Audio`?**
  _High betweenness centrality (0.098) - this node is a cross-community bridge._
- **Are the 2 inferred relationships involving `RelayManager` (e.g. with `BridgeViewModel.kt` and `RelayDiscovery`) actually correct?**
  _`RelayManager` has 2 INFERRED edges - model-reasoned connections that need verification._
- **What connects `IDLE`, `PREVIEW`, `PROGRAM` to the rest of the system?**
  _30 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `OBS Relay Server` be split into smaller, more focused modules?**
  _Cohesion score 0.06823529411764706 - nodes in this community are weakly interconnected._
- **Why does `BridgeState` connect `Top Strip UI Controls` to `Main Activity & UI Screen`, `Bridge Data Models`, `Bridge HTML & Local Server`, `Connection Details Drawer`, `Bottom Strip Controls`, `Rail Type Enum`?**
  _High betweenness centrality (0.088) - this node is a cross-community bridge._
- **Are the 8 inferred relationships involving `CameraScreen()` (e.g. with `BottomStrip()` and `ConnectionDetailsDrawer()`) actually correct?**
  _`CameraScreen()` has 8 INFERRED edges - model-reasoned connections that need verification._
- **Should `Camera Session Controller` be split into smaller, more focused modules?**
  _Cohesion score 0.057624113475177305 - nodes in this community are weakly interconnected._