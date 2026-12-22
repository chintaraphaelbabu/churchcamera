# Contributing to ChurchCam

## Before opening a pull request

1. Read the root README, `GLOSSARY.md`, `docs/IMPLEMENTATION_PLAN.md`, and relevant known-limitations notes.
2. Create a feature branch from the current `main` branch. Do not push directly to `main`.
3. Keep the change focused and preserve existing camera and relay behavior unless the change explicitly requires otherwise.
4. Do not commit certificates, private keys, passwords, access tokens, `local.properties`, generated reports, APKs, or device data.
5. Add or update deterministic tests for behavior changes. Mark real-network or OBS-dependent tests explicitly as integration tests.
6. Run the relevant lint, unit, smoke, and build commands from the README.
7. Open a pull request with a summary, implementation details, test results, risks, and follow-up work.

## Pull request expectations

- Use a clear conventional commit subject where practical.
- Keep unrelated formatting and dependency changes out of feature PRs.
- State which findings are verified locally and which depend on CI, a physical phone, or OBS.
- Document security limitations and migration impact. Do not describe a feature as production-ready without tests or evidence.
- Review requested changes with follow-up commits on the same branch. Do not rewrite published history.

## Issue reports

Include the ChurchCam version or commit, Android model/OS, OBS version, relay environment, relevant logs with tokens and private URLs removed, reproduction steps, and expected versus actual behavior. Never paste tokenized URLs or secrets.
