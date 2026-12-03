# Phase 3 — Zero Profiles: Core Profile Management

## Objective
Implement Zero Profiles as a complete environment/configuration profile system. A profile must not simply be another name for an instance.

## Core capabilities
1. Support profile types:
   - Complete profile.
   - Configuration-only profile.
   - Modpack/reference profile.
   - Custom profile.
2. A profile should be able to describe applicable settings such as:
   - Minecraft version and loader/version.
   - Java runtime selection/reference.
   - JVM arguments and memory settings.
   - Renderer selection/reference and graphics settings.
   - Mod identifiers/versions and relevant configuration.
   - Resource packs and shader-pack references.
   - Touch controls, key bindings, and launcher-specific settings.
3. Support creating, viewing, editing, duplicating, cloning, importing, exporting, comparing, and deleting profiles.
4. Provide a profile overview showing meaningful metadata: name, description, game version, loader, renderer, runtime reference, mod count, storage estimate where available, and last-used/modified timestamps.
5. Implement a guided creation/edit flow that uses the existing UI patterns. Do not redesign the app.
6. Allow a profile to link to an existing instance or request creation of a compatible instance through the existing instance manager. Do not duplicate instance-management logic.
7. Add validation before applying a profile. Clearly report unavailable runtimes, missing dependencies, unsupported settings, or incompatible game environments.
8. Implement safe profile import/export using a versioned `.zprofile` archive (manifest + configuration + optional selected assets/references). Validate archive paths and contents; reject path traversal and malformed archives.
9. Distinguish lightweight exports (settings and references) from full exports (only user-selected files). Never include authentication credentials.
10. Add tests for create/edit/clone/import/export, invalid archives, schema migration, and linking to instances.

## Revision history
Add profile snapshots/revisions only if the data model supports them cleanly. A user must be able to inspect a revision and restore it without silently overwriting unrelated instance data.

## Constraints
- Reuse existing launcher capabilities and storage/download services.
- Never silently replace an existing instance or user configuration.
- Make destructive actions explicit and recoverable where practical.
- No paid services or external API dependency.

## Completion criteria
Users can manage profiles locally, safely import/export them, and apply a profile through existing launcher services. Existing launch and instance workflows still work.
