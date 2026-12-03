# Phase 2 — Shared Foundations and Data Contracts

## Objective
Build the minimal shared foundations required by Zero Profiles, Zero Sync, Zero Diagnostics, and Zero Extensions, based on the approved Phase 1 audit.

## Before coding
Read `ZERO_SYSTEMS_AUDIT.md`, `ZERO_IMPLEMENTATION_ROADMAP.md`, and `ZERO_ARCHITECTURE.md`. Re-check the current repository state. Follow existing architecture and conventions. If a planned component already exists, reuse it rather than creating a duplicate.

## Tasks
1. Establish clear module/service boundaries for the four Zero systems.
2. Define versioned data contracts and stable identifiers for:
   - Profiles and profile revisions.
   - Sync devices, manifests, file entries, and conflict records.
   - Diagnostic events, launch sessions, and reports.
   - Extension manifests, permissions, compatibility, and lifecycle state.
3. Implement only the shared persistence and serialization infrastructure genuinely needed. Prefer the project's existing database/preferences layer; otherwise use a lightweight local format such as SQLite and versioned JSON.
4. Define a common result/error model and structured operation logging so failures are observable.
5. Add schema versioning, validation, migration hooks, and safe handling of malformed or older data.
6. Add tests for serialization, validation, migrations, identifiers, and error handling.
7. Document the contracts and how later phases must use them.

## Constraints
- Offline-first. No mandatory backend, cloud account, paid API, API key, or subscription.
- No unnecessary framework or dependency additions.
- Do not change the existing Minecraft launch pipeline.
- Do not store passwords, Microsoft session tokens, or other authentication secrets in profile/sync data.
- Preserve existing user data and backward compatibility.
- Keep UI changes minimal; add only the navigation/service hooks required for these systems.

## Completion criteria
Shared contracts are documented, persistence is versioned, tests pass, and existing launcher behavior remains intact. Do not begin feature implementation from later phases in this phase.
