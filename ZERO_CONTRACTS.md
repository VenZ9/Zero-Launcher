# ZERO SHARED CONTRACTS & FOUNDATIONS (PHASE 2)

**Status:** Implemented in `net.kdt.pojavlaunch.zero.core` and `net.kdt.pojavlaunch.zero.core.contracts`  
**Schema Baseline:** Version `1` across JSON envelopes and `zero_systems.db` SQLite WAL storage.

---

## 1. Module & Service Boundaries

All Zero subsystems communicate through `ZeroSystemServices` interfaces and `ZeroSystemServices.Registry` without bypassing validation or reading internal account credentials (`Tools.DIR_ACCOUNT_NEW`):

- **Shared Core (`net.kdt.pojavlaunch.zero.core`)**
  - `ZeroError` & `ZeroResult<T>`: unified structured outcomes with automatic secret redaction in error strings.
  - `ZeroId`: prefix-typed UUID generators (`rev_`, `sync_`, `sess_`, `rep_`, `conf_`, `evt_`), filesystem-safe slug sanitization (`sanitizeSlug`), SHA-256 hex validation, and SemVer comparison.
  - `ZeroSecretRedactor`: mandatory sanitizer scrubbing `accessToken`, `clientToken`, `msaRefreshToken`, `Bearer` headers, CLI tokens, and `/accounts/*.json` paths.
  - `ZeroArchiveSafety`: path-traversal guard (`resolveSafeChild`, `isSafeRelativePath`), credential-path blocking (`isForbiddenCredentialPath`), declarative-extension executable blocking (`isForbiddenExtensionPayload`), and SHA-256 hashing.
  - `ZeroJsonEnvelope`, `ZeroJsonMigrator`, `ZeroJsonStore`: atomic versioned JSON persistence (`.tmp` -> `.bak` rotation -> primary swap -> `.bak` fallback recovery on corruption).
  - `ZeroDatabaseSchema` & `ZeroDatabaseHelper`: WAL-enabled `zero_systems.db` with transactional `schema_meta` and monotonic `+1` migrations.
  - `ZeroOperationLog`: bounded in-memory ring buffer + Logcat/sink bridge with pre-write redaction.
  - `ZeroStorageRoots`: sandboxed root path resolver under `Tools.DIR_DATA/zero/`.
- **Service Interfaces (`net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices`)**
  - `ProfilesService`, `SyncService`, `DiagnosticsService`, `ExtensionsService` registered cleanly in `ZeroSystemServices.Registry` as Phases 3–9 come online.

---

## 2. Versioned Contracts & Usage Rules for Later Phases

### A. Zero Profiles (`ProfileContracts`, `SCHEMA_VERSION = 1`)
- **`ProfileContracts.ProfileSnapshot`** (`zero.profile.snapshot`): portable instance config snapshot (`COMPLETE`, `CONFIGURATION_ONLY`, `MODPACK_REFERENCE`, `CUSTOM`), references to version, loader, renderer, runtime, memory, JVM args, control file name, content flags, and SHA-256.
- **`ProfileContracts.ProfileRevision`** (`zero.profile.revision`): immutable snapshot index entry linking `revisionId`, `profileKey`, `parentRevisionId`, `snapshotRelativePath`, and `sha256`.
- **Phases 3–4 Rules:**
  - Always validate via `ZeroContractValidator.validateProfileSnapshot` / `validateProfileRevision` before applying or exporting `.zprofile`.
  - Never include account JSONs, passwords, or OAuth tokens.

### B. Zero Sync (`SyncContracts`, `SCHEMA_VERSION = 1`)
- **`SyncContracts.SyncDevice`** (`zero.sync.device`): paired local device identity, SHA-256 key fingerprint, explicit `trusted` boolean, last endpoint, timestamps.
- **`SyncContracts.SyncManifest`** / **`SyncFileEntry`** (`zero.sync.manifest`): category-filtered file inventory with relative path, size, mtime, SHA-256, and `binary` marker.
- **`SyncContracts.SyncConflict`** (`zero.sync.conflict`): conflict record carrying `KEEP_LOCAL`, `TAKE_INCOMING`, `COMPARE`, `SAFE_MERGE`, or `UNRESOLVED`.
- **`SyncContracts.SyncHistoryRecord`**: persistent audit trail stored in `sync_history`.
- **Phases 5–6 Rules:**
  - Always validate via `ZeroContractValidator.validateSyncManifest` / `validateSyncConflict`.
  - Binary files (especially `WORLDS`) must NEVER use `SAFE_MERGE` (`ConflictResolution.isAllowedForBinary()`).
  - Reject unauthenticated peers and any `accounts/` path.

### C. Zero Diagnostics (`DiagnosticsContracts`, `SCHEMA_VERSION = 1`)
- **`DiagnosticsContracts.DiagnosticEvent`** (`zero.diagnostics.event`): structured telemetry entry (`TRACE`..`FATAL`) with process name, component, code, redacted message, redacted metadata, and optional redacted stack trace.
- **`DiagnosticsContracts.LaunchSession`** (`zero.diagnostics.session`): session outcome (`CLEAN_EXIT`, `NON_ZERO_EXIT`, `JAVA_CRASH`, `NATIVE_CRASH`, `KILLED_LOW_MEMORY`, `ABORTED_PREFLIGHT`) and ordered `LaunchStageRecord` timeline.
- **`DiagnosticsContracts.DiagnosticReport`** (`zero.diagnostics.report`): sanitized export envelope aggregating session, redacted events, and inspector findings.
- **Phases 7–8 Rules:**
  - Every event must pass `ZeroContractValidator.validateDiagnosticEvent` or `ZeroSecretRedactor` before disk persistence or report export.
  - `:game` process writes asynchronously through a non-blocking bounded spool rather than holding SQLite locks on game/render threads.

### D. Zero Extensions (`ExtensionContracts`, `SCHEMA_VERSION = 1`)
- **`ExtensionContracts.ExtensionManifest`** (`zero.extension.manifest`): declarative `.zex` package metadata (`THEME_PACK`, `CONTROL_LAYOUT`, `CURSOR_PACK`, `DECLARATIVE_CONFIG`), explicit permission list, launcher/API compatibility range, dependencies, `entryFiles[]`, and `packageSha256`.
- **`ExtensionContracts.ExtensionLifecycleRecord`** (`zero.extension.lifecycle`): installed/enabled/quarantined/rolled-back state persisted in `extensions`.
- **Phase 9 Rules:**
  - Always validate with `ZeroContractValidator.validateExtensionManifest` and verify entry files with `ZeroArchiveSafety.isForbiddenExtensionPayload`.
  - `.dex`, `.jar`, `.class`, `.so`, `.sh`, `.js`, `.kt` and script payloads are unconditionally rejected.
