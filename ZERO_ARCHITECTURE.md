# ZERO ARCHITECTURE

**Phase:** 2 Shared Foundations Implemented  
**Status:** Phase 2 (`net.kdt.pojavlaunch.zero.core` & `contracts`) implemented; Phases 3–11 pending in sequence

---

## 1. Architectural Principles

1. **Preserve Upstream Compatibility:** Keep `namespace 'net.kdt.pojavlaunch'`, `MainActivity`, `MinecraftProfile`, `MinecraftAccount`, `Logger`, `JREUtils`, and all JNI bindings (`app_pojavlauncher/src/main/jni/`) binary- and name-compatible.
2. **Offline-First, Zero Cost:** No paid APIs, subscriptions, proprietary cloud backends, or required remote accounts across any Zero System.
3. **Process-Safe Persistence:** Account for Android's multi-process split (`:launcher`, `:game`, `:gui_installer`, `:crash`). Never mutate `SharedPreferences` across processes without `CrossProcessState` or file-locked/WAL persistence.
4. **Adapter-Over-Rewrite:** Wrap and adapt existing singletons (`LauncherProfiles`, `MCOptionUtils`, `MultiRTUtils`, `CrashAnalyzer`, `ProfileLogStore`, `ThemeManager`, `CustomControls`, `CursorManager`) rather than breaking existing launcher save formats or duplicate logic.
5. **Security by Default:** Strict secret redaction (`accessToken`, `msaRefreshToken`, `clientToken`, `xuid`, API keys), ZIP path-traversal sanitization, size quotas, and declarative-only `.zex` extensions.

---

## 2. Package & Module Topology

All new core subsystems live under `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/` with clear unidirectional dependencies (`ui` -> `feature packages` -> `core` -> `existing launcher adapters`):

```
net.kdt.pojavlaunch.zero/
├── core/
│   ├── ZeroError.java              // Typed error codes + redacted messages
│   ├── ZeroResult.java             // Explicit Ok/Err outcome wrapper
│   ├── ZeroId.java                 // Prefixed UUIDs, safe slugs, SHA-256 & SemVer checks
│   ├── ZeroSecretRedactor.java     // Deterministic token/header/account-path scrubber
│   ├── ZeroArchiveSafety.java      // Path-traversal guard, credential filter, exec blocker, SHA-256
│   ├── ZeroOperationLog.java       // Bounded redacted operation logger + Logcat/sink bridge
│   ├── ZeroJsonEnvelope.java       // Versioned outer JSON envelope
│   ├── ZeroJsonMigrator.java       // Contiguous v(n)->v(n+1) JSON migration steps
│   ├── ZeroJsonStore.java          // Atomic .tmp/.bak versioned JSON persistence
│   ├── ZeroDatabaseSchema.java     // Pure-Java DDL & migration planner for zero_systems.db
│   ├── ZeroDatabaseHelper.java     // WAL SQLiteOpenHelper delegating to ZeroDatabaseSchema
│   ├── ZeroStorageRoots.java       // Sandboxed DIR_DATA/zero storage path resolver
│   └── contracts/
│       ├── ProfileContracts.java   // Zero Profiles & revisions (schema v1)
│       ├── SyncContracts.java      // Zero Sync devices, manifests, entries, conflicts (schema v1)
│       ├── DiagnosticsContracts.java // Events, launch timeline sessions, reports (schema v1)
│       ├── ExtensionContracts.java // Declarative .zex manifests & lifecycle (schema v1)
│       ├── ZeroContractValidator.java // Centralized validation & security enforcement
│       └── ZeroSystemServices.java // Service interfaces + thread-safe Registry
├── profiles/                       // Phases 3–4 (Implemented)
│   ├── ZeroProfileData.java        // Portable model, overviews, full comparison & unknown-field store
│   ├── ZeroProfileGson.java        // TypeAdapterFactory preserving unknown fields across versions
│   ├── ZeroProfileValidator.java   // Pre-apply runtime/version/renderer/dependency/security checks
│   ├── ZeroProfileManager.java     // CRUD, clone, compare, snapshot capture/list, v0->v1 migration
│   ├── ZeroProfileRevisionService.java // History, revision diffs, restore previews & rollback
│   ├── ZeroProfileMergeService.java// Selective safe config merge, conflict UI decisions, no binary merge
│   ├── ZProfileArchiveService.java // .zprofile export/import (lightweight & full, path-safe, no secrets)
│   ├── ZeroProfileLinkService.java // Bridges LauncherProfiles/instances with reversible backups
│   ├── AndroidProfileBridge.java   // Android LauncherProfiles/MultiRT/MCOptionUtils adapter
│   └── ZeroProfileDialogHelper.java// Guided Profile Studio dialog for Phases 3–4 flows
├── sync/                           // Phases 5–6 (Implemented)
│   ├── ZeroSyncTransport.java      // Abstract local/offline transport boundary (cloud-extensible later)
│   ├── ZeroSyncPairingService.java // Ephemeral QR/PIN pairing, AES-GCM/HMAC-SHA256, rename/disconnect/revoke
│   ├── ZeroSyncManifestBuilder.java// Category manifest index with SHA-256 & strict secret exclusion
│   ├── ZeroLocalSyncServer.java    // Encrypted temporary LAN TCP responder
│   ├── ZeroLocalSyncClient.java    // Authenticated resumable chunk client
│   ├── ZeroSyncDiffEngine.java     // Three-way baseline/local/remote manifest change detection
│   ├── ZeroSyncConflictResolver.java // Keep/Incoming/Compare/Safe-Merge (blocks binary world merges)
│   ├── ZeroSyncMigrationEngine.java// Delta transfer, conflict-gated commit, rollback & history
│   ├── ZeroSyncAndroidBridge.java  // Android category/storage mapping (no credential paths)
│   └── ZeroSyncDialogHelper.java   // Guided Zero Sync wizard, device manager & sync help
├── diagnostics/                    // Phases 7–8 (Implemented)
│   ├── ZeroDiagnosticsStore.java   // Bounded async JSONL event store, query/filter, redaction & retention
│   ├── ZeroLaunchTimelineService.java // Stage timeline (PREFLIGHT..CRASHED) + failure stage linkage
│   ├── ZeroDiagnosticsLogBridge.java  // Hooks ZeroOperationLog, Logger (:game spool) & Env snapshot
│   ├── ZeroDiagnosticsDialogHelper.java // Guided event, timeline, health, repair & report preview UI
│   ├── ZeroEnvironmentInspector.java  // Java, arch, exec bit, JVM flags, renderer, mods & storage checks
│   ├── ZeroFailureAnalyzer.java    // Offline evidence-backed classifier (never infers crash on exit code alone)
│   ├── ZeroRepairCenter.java       // Preview -> backup -> confirm -> execute -> rollback safe repairs
│   └── ZeroDiagnosticReportService.java // Mandatory-preview sanitized report export & path redaction
└── extensions/                     // Phase 9 (Implemented)
    ├── ZeroExtensionModels.java    // Versioned .zex manifest, trust status, static Git catalogue, theme specs
    ├── ZexPackageService.java      // Path-safe .zex ZIP validator, executable blocker, SHA-256 & ECDSA/RSA sig check
    ├── ZeroExtensionResolver.java  // Launcher/API bounds, SemVer deps & cycle detection
    ├── ZeroExtensionManager.java   // Local install/enable/disable/update/rollback & quarantine containment
    ├── ZeroExtensionHostSdk.java   // Capability-checked read-only v1 SDK (zero secret/FS leakage)
    └── ZeroExtensionDialogHelper.java // Guided .zex Manager UI & SAF package installer
```

---

## 3. Data Storage Architecture

### Database (`DIR_DATA/zero_systems.db`, SQLite WAL via `ZeroDatabaseHelper`)
Normalized, schema-versioned tables for queryable metadata, history, and auditability:
- `schema_meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)`
- `profile_revisions(revision_id TEXT PRIMARY KEY, profile_key TEXT NOT NULL, schema_version INTEGER NOT NULL, created_at INTEGER NOT NULL, summary TEXT NOT NULL, bundle_type TEXT NOT NULL, snapshot_path TEXT NOT NULL, sha256 TEXT NOT NULL)`
- `sync_devices(device_id TEXT PRIMARY KEY, display_name TEXT NOT NULL, public_key_fingerprint TEXT NOT NULL, paired_at INTEGER NOT NULL, last_sync_at INTEGER, trusted INTEGER NOT NULL)`
- `sync_history(sync_id TEXT PRIMARY KEY, device_id TEXT NOT NULL, direction TEXT NOT NULL, status TEXT NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER, categories TEXT NOT NULL, bytes_transferred INTEGER NOT NULL, summary_json TEXT)`
- `diagnostic_events(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, session_id TEXT, profile_key TEXT, process_name TEXT NOT NULL, component TEXT NOT NULL, severity TEXT NOT NULL, event_id TEXT NOT NULL, message TEXT NOT NULL, metadata_json TEXT, stack_trace TEXT)`
- `launch_timelines(session_id TEXT PRIMARY KEY, profile_key TEXT NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER, outcome TEXT NOT NULL, exit_code INTEGER, stages_json TEXT NOT NULL)`
- `extensions(ext_id TEXT PRIMARY KEY, version TEXT NOT NULL, type TEXT NOT NULL, state TEXT NOT NULL, installed_at INTEGER NOT NULL, manifest_json TEXT NOT NULL, prev_version TEXT, package_sha256 TEXT NOT NULL)`

### File Artifacts (`DIR_DATA/zero/`)
- `zero/profiles/revisions/<profile_key>/<revision_id>.zprofile`
- `zero/profiles/backups/` (temporary atomic rollback snapshots prior to apply/merge/repair)
- `zero/sync/staging/<sync_id>/` (verified SHA-256 incoming payloads before atomic commit)
- `zero/extensions/installed/<ext_id>/<version>/` and `zero/extensions/rollback/<ext_id>/`
- `zero/diagnostics/exports/` (user-triggered sanitized diagnostic bundles)
### Optional native renderers
- Renderer packages belong under the launcher's private renderer storage and must be activated only after version, file-pair, ABI, Android API, and integrity checks pass.
- ANGLE 2.1.1 is bundled as ABI-specific `jniLibs` pairs for MobileGlues. The EGL/GLES pair is exposed from `ApplicationInfo.nativeLibraryDir`; MobileGlues receives that directory through `MG_ANGLE_DIR` on Android API 26+. Older Android receives an empty override because the bundled GLES library needs `libnativewindow.so` (API 26+).
- ANGLE is optional and remains subject to device Vulkan support and MobileGlues policy. The MobileGlues companion app still needs an upstream Zero package allowlist/visibility change. LTW's current upstream loader uses system `libEGL.so`, so Zero does not claim ANGLE support through LTW. See `ZERO_ANGLE_INTEGRATION.md` for binary provenance, ABI hashes, compatibility, initialization tests, and known issues.

---

## 4. Security & Privacy Boundaries

| Boundary | Rule | Enforcement Mechanism |
|---|---|---|
| Account Credentials | `DIR_ACCOUNT_NEW/*.json` (`accessToken`, `clientToken`, `msaRefreshToken`, `xuid`) never leaves account subsystem | Exclusion whitelist in `ProfileArchiveService` & `SyncManifest`; `ZeroSecretRedactor` scrubbing on diagnostics |
| Path Traversal / Zip Slip | No archive or sync transfer may write outside intended destination directory | `ZeroArchiveSafety.resolveSafeChild(baseDir, entryName)` canonical check + size cap |
| Extension Sandboxing | No executable code (`.dex`, `.jar`, `.class`, `.so`, `.sh`, JS/Kotlin) | Extension MIME/magic-byte & entry allowlist in `ExtensionSecurityGuard`; only declarative JSON + safe images |
| Local Sync Trust | No anonymous push/pull over LAN | Mutual pairing confirmation token + `trusted = 1` check in `PairingManager` |
| Diagnostic Sharing | Secrets, home directory paths, tokens, and API keys scrubbed before copy/upload/export | Mandatory pass through `ZeroSecretRedactor` in `DiagnosticReportBuilder`, `CrashActivity`, `ProfileLogActivity` |
| Home Page Immutability (Phase 11) | `LauncherHomeFragment` and `fragment_launcher_home.xml` remain completely untouched | Dedicated navigation adapter boundary only if needed; zero layout/style/animation edits to Home |

---

## 5. Multi-Process Coordination Strategy

- `:launcher` owns `ZeroDatabaseHelper` writes for Profiles, Sync, and Extensions.
- `:game` must log diagnostic events and launch-timeline updates **asynchronously and non-blockingly**:
  - `:game` appends JSON-lines telemetry to a bounded lock-protected staging spool (`DIR_DATA/zero/diagnostics/game_spool.jsonl`, rotated cleanly with max entry size) rather than blocking render/game threads on SQLite locks.
  - `:launcher` ingests/merges the `:game` spool on resume/timeline read and enforces retention caps (`diagnostic_events` max rows & age).
- Shared runtime/HUD preferences continue flowing through `SharedSettings` / `CrossProcessState` (`cs_shared_state.json`).
