# Phase 6 — Zero Sync: Conflict Resolution and Sync History

## Objective
Make local synchronization safe to repeat and recover from, with explicit conflict handling.

## Tasks
1. Implement change detection using versioned manifests and content hashes. Avoid retransferring unchanged files.
2. Track sync direction and provenance so the app can distinguish new, changed, deleted, and conflicting items.
3. Add conflict choices where applicable:
   - Keep this device's copy.
   - Use the incoming copy.
   - Compare and choose.
   - Selectively merge supported text/configuration formats.
4. Never silently overwrite a conflicting file or profile.
5. Treat binary data such as worlds and archives as versioned copies. Do not attempt automatic binary merging.
6. Add a pre-sync summary showing additions, updates, conflicts, and estimated transfer size.
7. Add sync history with timestamp, source/destination nickname, categories, item counts, bytes transferred, status, and recoverable error details.
8. Support retry and safe rollback/recovery where feasible. Do not claim rollback if the original data was not preserved.
9. Add device management: rename, disconnect, revoke pairing, and remove stale device records.
10. Add tests for repeat sync, no-change sync, conflict cases, interrupted transfers, retry, integrity failures, and recovery.

## Optional cloud architecture note
Keep transport and storage interfaces abstract enough that a future self-hosted or genuinely free provider could be added. Do not implement cloud sync in this phase and do not add dependencies on free-tier services. The core feature must remain fully usable offline/local-network only.

## Completion criteria
Repeated local syncs avoid unnecessary transfer, conflicts are visible and user-controlled, and interrupted operations can be safely retried. Update architecture and help documentation.
