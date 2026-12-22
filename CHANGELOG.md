# Changelog

All notable changes to ChurchCam are documented here. Entries follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and releases use semantic versioning where practical.

## [Unreleased]

## [1.3.1-rc.1] - 2026-12-22

### Added

- Add Android and relay CI, reproducible local checks, CodeQL analysis, dependency auditing, and release guidance.
- Add relay protocol coverage for malformed requests, authentication failures, multiple devices, reconnects, and stale-device boundaries.

### Changed

- Bound Android camera settings parsing and clear relay reconnect state after successful connections.
- Require explicit relay TLS passwords and place generated TLS material outside the repository.

### Security

- Remove tracked relay TLS certificate and private key artifacts. Historical copies remain in Git history and must be treated as compromised.
- Bound relay request and WebSocket inputs and reduce sensitive values in routine logs.

### Known limitations

- No end-to-end performance target has been measured; the phone streams MJPEG directly to OBS.
- Android process death, OEM battery policy, camera capabilities, and LAN trust configuration can affect operation.
- Rotate any active credentials derived from historical artifacts before production use.

## Release entry template

```markdown
## [x.y.z] - YYYY-MM-DD

### Added

### Changed

### Fixed

### Security

### Known limitations
```
