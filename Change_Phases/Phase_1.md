# Phase 1 — Repository Audit and Implementation Blueprint

## Objective
Understand the existing Zero Launcher codebase before changing anything. This phase is **audit and planning only**.

## Context
Zero Launcher is a fork of CS Launcher Plus. Its existing launcher functionality is already present. Do not rebuild, replace, or duplicate existing features. Preserve the current UI and branding; this project is not a UI redesign task.

The planned additions are four integrated systems:
- **Zero Profiles** — portable, versioned Minecraft environment/configuration profiles.
- **Zero Sync** — local-first device migration and synchronization.
- **Zero Diagnostics** — unified logs, crash analysis, environment checks, and safe repair guidance.
- **Zero Extensions** — a controlled extension system and, later, a free static extension catalogue.

All systems must be usable without paid APIs, paid SDKs, subscriptions, mandatory cloud services, or API keys.

## Tasks
1. Inspect the complete repository and identify:
   - Language, build system, Android architecture, minimum/target SDK.
   - App entry points, navigation, UI structure, and existing design system.
   - Existing instance management and Minecraft launch pipeline.
   - Account/authentication handling and sensitive credential storage.
   - Download, file, archive, storage, and background-task services.
   - Java runtime management and renderer integration.
   - Existing logging, crash handling, databases, preferences, and settings.
   - Existing extension/plugin mechanisms, if any.
   - Tests, build workflows, licences, and third-party dependencies.
2. Map the safest integration points for each planned system.
3. Identify existing functionality that can be reused. Do not create parallel implementations of services that already exist.
4. Identify compatibility risks, data migration concerns, security boundaries, and Android lifecycle constraints.
5. Propose module boundaries and interfaces. Keep shared infrastructure shared.
6. Create these documents:
   - `ZERO_SYSTEMS_AUDIT.md`
   - `ZERO_IMPLEMENTATION_ROADMAP.md`
   - `ZERO_ARCHITECTURE.md`
7. In the roadmap, break the work into the ten phases described by the supplied phase documents. Adjust technical sequencing only when the repository requires it, and explain why.

## Hard constraints
- Do not modify application source code, resources, build files, or existing user data in this phase.
- Do not redesign the UI.
- Do not remove or weaken existing functionality.
- Do not add dependencies until their necessity, licence, maintenance status, Android compatibility, and free/open-source status have been checked.
- Do not introduce network services or API-key requirements.

## Completion criteria
The audit documents accurately describe the real repository, cite relevant paths/classes, identify reuse opportunities, and give a practical implementation sequence. Report blockers and unresolved questions explicitly. Stop after the audit; wait for approval before Phase 2.
