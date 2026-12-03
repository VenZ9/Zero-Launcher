# Phase 4 — Zero Profiles: Revisions, Comparison, and Recovery

## Objective
Complete the advanced profile workflow: revision history, comparison, selective application, and recovery.

## Tasks
1. Add revision snapshots for profile-owned configuration. Record timestamp, revision ID, schema version, and a concise change summary.
2. Show revision history and allow users to inspect differences between two revisions.
3. Support restoring a selected revision with a preview of what will change.
4. Add profile comparison for environment and configuration differences, including Minecraft version, loader, Java reference, JVM args, renderer, mods, resource references, controls, and supported settings.
5. Add selective application/merge where settings can be safely merged. For conflicts, show the conflicting values and require a user choice.
6. Support cloning a profile with independent profile configuration. If an instance is cloned, use the existing instance manager and ensure mutable files are not unintentionally shared.
7. Add backup/rollback around profile application and restoration. A failed operation must not leave a partially applied profile.
8. Add tests for revision creation, diff accuracy, restore, merge conflicts, rollback, and clone independence.
9. Update `ZERO_ARCHITECTURE.md` and user-facing help.

## Safety and correctness
- Do not claim that two profiles are compatible unless compatibility checks support that conclusion.
- Do not merge binary worlds or arbitrary files as if they were text settings.
- Do not overwrite instance data without a preview and explicit confirmation.
- Preserve unknown fields when safely possible so newer profile data is not destroyed by an older app version.

## Completion criteria
Profile revisions and comparison work reliably, restore is recoverable, and all operations are covered by tests. Do not implement device synchronization yet.
