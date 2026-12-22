# Security scanning

The repository runs CodeQL for Java/Kotlin and JavaScript, GitHub dependency review for pull requests, npm production dependency audit, and an advisory TruffleHog scan for verified secrets.

The secret scan is advisory because this repository's history contains old development certificate and signing artifacts that cannot be removed without rewriting history. Those credentials must be considered compromised and rotated before any release. New credentials must never be committed. The release checklist also requires a clean working tree with no generated certificates, private keys, tokens, passwords, or machine-specific paths.
