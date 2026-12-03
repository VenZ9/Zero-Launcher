# Phase 9 — Zero Extensions: Secure Foundation and Declarative Extensions

## Objective
Implement a deliberately restricted extension foundation. Prioritize safe, declarative extensions before arbitrary executable plugins.

## Tasks
1. Define and document a versioned `.zex` package format with a validated manifest, assets, optional declarative UI/theme data, and declared capabilities.
2. Manifest fields should include stable extension ID, name, version, developer, description, minimum/maximum supported launcher versions where relevant, dependencies, permissions/capabilities, entrypoint/type, and package metadata.
3. Implement package validation, compatibility checks, dependency resolution, install, enable/disable, update, uninstall, and rollback.
4. Add an extension manager showing developer, version, compatibility, permissions, installed size, status, and changelog when available.
5. Support local package installation first. Design a free static catalogue/repository format that could be hosted on a public Git repository, but do not make catalogue hosting mandatory.
6. Add an initial extension type limited to declarative themes, layouts/configuration, or other narrowly scoped data-driven contributions.
7. Define a small, versioned SDK contract for safe capabilities such as read-only profile information, notifications, navigation contributions, and diagnostics summaries. Implement only APIs that are required and safe.
8. Enforce capability/permission checks. Extensions must not receive unrestricted filesystem access, account tokens, passwords, or arbitrary access to private app data.
9. Verify package integrity and, where repository signing is implemented, verify signatures against trusted keys. Do not pretend a checksum alone proves publisher identity.
10. Contain malformed packages and extension failures so they cannot crash the launcher or corrupt core data.
11. Add tests for invalid manifests, path traversal, dependency cycles, incompatible versions, permissions, package tampering, install/update/rollback, and failure containment.

## Important security rule
Do not execute arbitrary JavaScript, Kotlin, native code, scripts, or downloaded binaries merely because they are inside a `.zex` archive. A JavaScript engine is not automatically a secure sandbox. Any future executable extension runtime requires a separate threat model, isolation design, permission model, and explicit review.

## Constraints
- No paid marketplace, paid SDK, required backend, or API-key dependency.
- Do not weaken Android app security or request broad permissions without a demonstrated need.
- Keep extension functionality optional; the launcher must work normally with zero extensions installed.

## Completion criteria
The launcher can safely install/manage supported declarative extensions locally, enforce their declared capabilities, and recover from invalid or incompatible packages.
