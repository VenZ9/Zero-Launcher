# ZERO PHASE PROGRESS

**Current Phase Completed:** Phase 11 — UI Overhaul, Settings & Cursor Architecture Redesign (Home Screen Preserved) (`Change_Phases/Phase11.md`)  
**Next Phase:** All Phases 1–11 Complete (Triggering Final GitHub Actions CI & APK Build)  
**Verification Status:** **Phases 2–11 Code Complete; Local Suite Running**

---

## UI Enhancement Expansion
- **Phase 1 — Inspection:** Completed. Findings and ordered implementation sequence are recorded in [ZERO_UI_ENHANCEMENT_AUDIT.md](ZERO_UI_ENHANCEMENT_AUDIT.md).
- **Phase 2 — Dedicated Navigation:** Implemented launcher dock destinations for Zero Profiles and Extensions, routed to dedicated fragments that hand off to existing services, and removed both from Settings' root categories. `Zero Sync` and `Zero Diagnostics` remain in Settings.
- **Phase 2 Verification:** `git diff --check` passes; source review confirms Home files are untouched. Android compilation is deferred to GitHub Actions because no local Android SDK is configured.
- **Phase 3 — Extensions library/create:** Added installed extension cards with optional banner/avatar rendering, generated initial fallback, install/manage entry point, and create/preview/image selection. Creator packages are built through `ZexPackageService` and installed through `ZeroExtensionManager`; media reads have a 4 MB per-image bound and `.zex` validation remains authoritative.
- **Phase 4 — Profiles cards/switching:** Added cards for launcher instances with selected-account username and cached actual account skin head where available. The active instance is highlighted and its Switch button is disabled. Selection uses the existing selected-profile preference and spinner refresh event.
- **Phase 5 — Themes/typography:** Saved theme styles now load on activity startup and are no longer reset on every launch. Replaced launcher resource font-family references with the Android `sans` family while preserving the protected Home source/layout.
- **Phase 6 — Renderer discovery:** Settings no longer lists hard-coded renderer IDs as if available; it presents only `Tools.getCompatibleRenderers()` results. An empty early discovery result is retried later in the process. No unverified external renderer package installer or invented source was added.
- **Phase 7 — In-game panel:** Added a 1-second live FPS readout to the existing side panel using `FpsCounter`; polling stops when the panel is destroyed. Existing shared overlay toggles remain in use.
- **Phase 8 — Live logs/integration:** The existing `LoggerView` already provides the requested live batching, severity colors, search, pause/autoscroll, copy, and export controls, so its backend was retained without duplicating it. Cross-cutting validation remains pending.
- **Phase verification:** `git diff --check` passed. GitHub Actions run [#18](https://github.com/VenZ9/Zero-Launcher/actions/runs/47114467533) completed successfully: JUnit test task, debug APK build, and artifact upload all passed. The uploaded `ZeroLauncher-Debug` artifact exists (artifact ID `15725490093`; expires 2027-03-03).
- **Implementation commit:** `75788a48f7fc5b067ea98117b18d999769e52825` (including CI compile correction).

<!-- Previous audit milestone retained below for history. -->

### Initial Phase 1 Inspection Notes
- Inspected existing navigation ownership, Settings categories, Zero Profiles/Extensions services, renderer discovery/selection, theme application, in-game quick settings/HUD, and live/saved log viewers.
- Recorded reuse points, concrete risks to verify, security boundaries, and the ordered implementation sequence in [ZERO_UI_ENHANCEMENT_AUDIT.md](ZERO_UI_ENHANCEMENT_AUDIT.md).
- No feature code or Home screen files changed in this phase.

---

## Phase 1 Summary — Audit & Planning (Completed)
- Audited build system, multi-process architecture (`:launcher`, `:game`, `:gui_installer`, `:crash`), storage roots, existing profile/account/settings/diagnostics/UI components, and Phase 11 Home-preservation rules.
- Produced [ZERO_SYSTEMS_AUDIT.md](ZERO_SYSTEMS_AUDIT.md), [ZERO_IMPLEMENTATION_ROADMAP.md](ZERO_IMPLEMENTATION_ROADMAP.md), and [ZERO_ARCHITECTURE.md](ZERO_ARCHITECTURE.md).

---

## Phase 2 Summary — Shared Foundations & Data Contracts (Completed)
- **Code & Infrastructure Implemented (`app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/core/`):**
  - Core primitives & security: `ZeroError`, `ZeroResult`, `ZeroId` (including fixed `sanitizeSlug` against `..` traversal residuals), `ZeroSecretRedactor`, `ZeroArchiveSafety`, `ZeroOperationLog`, `ZeroStorageRoots`.
  - Versioned serialization, SQLite WAL schema & migrations: `ZeroJsonEnvelope`, `ZeroJsonMigrator`, `ZeroJsonStore`, `ZeroDatabaseSchema` (`zero_systems.db` schema v1 + contiguous migration planner), `ZeroDatabaseHelper`.
  - System contracts & service boundaries (`net.kdt.pojavlaunch.zero.core.contracts`):
    - `ProfileContracts` (`ProfileSnapshot`, `ProfileRevision`, schema v1)
    - `SyncContracts` (`SyncDevice`, `SyncFileEntry`, `SyncManifest`, `SyncConflict`, `SyncHistoryRecord`, schema v1, binary no-merge guard)
    - `DiagnosticsContracts` (`DiagnosticEvent`, `LaunchSession`, `LaunchStageRecord`, `DiagnosticReport`, schema v1)
    - `ExtensionContracts` (`ExtensionManifest`, `CompatibilityRange`, `ExtensionLifecycleRecord`, declarative-only `ExtensionType`, schema v1)
    - `ZeroContractValidator` (strict schema, secret-policy, path-traversal, checksum, and declarative-extension enforcement)
    - `ZeroSystemServices` (`ProfilesService`, `SyncService`, `DiagnosticsService`, `ExtensionsService`, `Registry`)
  - Unit test suite (`app_pojavlauncher/src/test/java/net/kdt/pojavlaunch/zero/core/`):
    - `ZeroIdsAndValidationTest`
    - `ZeroSerializationAndMigrationTest`
    - `ZeroDatabaseSchemaTest`
    - `ZeroResultOperationLogAndRedactionTest`
  - Build & CI configuration:
    - Added `testOptions { unitTests.returnDefaultValues = true }` and `testImplementation 'junit:junit:4.13.2'` to `app_pojavlauncher/build.gradle`.
    - Updated `.github/workflows/build.yml` to run `./gradlew testDebugUnitTest --no-daemon --stacktrace` before `./gradlew assembleDebug --no-daemon --stacktrace`.
  - Documentation:
    - Created [ZERO_CONTRACTS.md](ZERO_CONTRACTS.md) and updated [ZERO_ARCHITECTURE.md](ZERO_ARCHITECTURE.md).
  - Existing Minecraft launch pipeline, `MainActivity`, `LauncherProfiles`, and `LauncherHomeFragment` were left completely intact.

- **Actual Test Results (Phase 2):**
  - **JUnit 4 Suite (`ZeroIdsAndValidationTest`, `ZeroSerializationAndMigrationTest`, `ZeroDatabaseSchemaTest`, `ZeroResultOperationLogAndRedactionTest`):** Compiled cleanly under `javac --release 8` (against Gson `2.10.1`, JUnit `4.13.2`, Hamcrest `1.3`, and compile stubs for `androidx.annotation`/`android.util.Log`), executed with `org.junit.runner.JUnitCore`: **`OK (16 tests)`** in `0.392s` (0 failures; fixed 1 discovered bug in `ZeroId.sanitizeSlug`).
  - **Local Gradle / Android SDK:** Not runnable locally (`ANDROID_HOME` / Android SDK not installed in Termux host); full Gradle unit tests + APK build run on GitHub Actions after Phase 11 completion per workflow rules.

---

## Phase 3 Summary — Zero Profiles: Core Profile Management (Completed)
- **Code Implemented (`net.kdt.pojavlaunch.zero.profiles` & Profile Studio hook):**
  - `ZeroProfileData`: schema-v1 profile model (`COMPLETE`, `CONFIGURATION_ONLY`, `MODPACK_REFERENCE`, `CUSTOM`), metadata, graphics/keybinding maps, mod/resourcepack/shader refs, `ProfileOverview`, and `ProfileComparison`.
  - `ZeroProfileValidator`: pre-apply compatibility validator via `EnvironmentProbe` (checks missing Java runtimes, unavailable renderers, missing required mods, conflicting loaders, unsafe control paths, and leaked secrets).
  - `ZeroProfileManager`: CRUD, duplicate/independent clone, overview listing, field/mod/graphics comparison, reversible delete trash, schema `v0 -> v1` JSON migration, initial snapshot revision capture/restore, implementing `ZeroSystemServices.ProfilesService`.
  - `ZProfileArchiveService`: safe `.zprofile` ZIP export/import supporting `LIGHTWEIGHT` vs `FULL` modes, zip-bomb byte/entry limits, canonical path-traversal blocking, credential path blocking (`accounts/`), text-config redaction, and SHA-256 verification.
  - `ZeroProfileLinkService` & `AndroidProfileBridge`: links to existing `LauncherProfiles` / `MinecraftProfile` instances or creates compatible instances without duplicating instance logic; creates pre-apply reversible backups and preserves unrelated `options.txt` settings.
  - `ZeroProfileDialogHelper` + `ProfileEditorFragment` / `fragment_profile_editor.xml`: added guided "Zero Profiles (.zprofile Manager)" dialog & SAF export/import hooks without altering Home or redesigning the app.
- **Actual Test Results (Phases 2 + 3):**
  - **JUnit 4 Suite (`ZeroIdsAndValidationTest`, `ZeroSerializationAndMigrationTest`, `ZeroDatabaseSchemaTest`, `ZeroResultOperationLogAndRedactionTest`, `ZeroProfilesCoreTest`, `ZProfileArchiveAndLinkTest`):** **`OK (22 tests)`** in `0.576s` (0 failures; fixed compile check in `ZProfileArchiveService` checksum map typing).

---

## Phase 4 Summary — Zero Profiles: Revisions, Comparison, and Recovery (Completed)
- **Code & Documentation Implemented (`net.kdt.pojavlaunch.zero.profiles` & `ZERO_ARCHITECTURE.md`):**
  - `ZeroProfileGson`: custom Gson `TypeAdapterFactory` preserving unknown fields from newer schema minor revisions cleanly across read/write cycles.
  - `ZeroProfileRevisionService`: timestamped/versioned snapshot creation, revision history listing, revision-to-revision diffing, restore previews with diffs, and transactional restore with automatic safety backup and rollback on failure.
  - `ZeroProfileMergeService`: selective section merge (`RUNTIME_AND_RENDERER`, `JVM_AND_MEMORY`, `GRAPHICS_OPTIONS`, `KEYBINDINGS`, `CONTROLS_FILE`, `LAUNCHER_SETTINGS`, `MOD_REFERENCES`, `RESOURCE_AND_SHADERS`), explicit conflict surfacing requiring `KEEP_TARGET` / `TAKE_SOURCE`, and strict prohibition against binary world merging (`ensureTextMergeablePath`).
  - Enhanced `ZeroProfileData`, `ZeroProfileManager`, `ZeroProfileLinkService`, `AndroidProfileBridge` (isolated `./custom_instances/<slug>` directories for newly linked instances), and `ZeroProfileDialogHelper` (added Revisions/Diff/Restore Preview, Selective Merge conflict prompt, and Zero Profiles Help dialog).
  - Updated `ZERO_ARCHITECTURE.md` and `ZeroProfileRevisionMergeRollbackTest`.
- **Actual Test Results (Phases 2 + 3 + 4):**
  - **JUnit 4 Suite (7 test classes across `zero.core` + `zero.profiles`):** **`OK (25 tests)`** in `0.969s` (0 failures).

---

## Phase 5 Summary — Zero Sync: Local Pairing and Transfer (Completed)
- **Code Implemented (`net.kdt.pojavlaunch.zero.sync`):**
  - `ZeroSyncTransport`: local transfer abstraction separating chunked manifest/download calls from UI/storage.
  - `ZeroSyncPairingService`: short-lived local QR/URI pairing offers (`zerosync://pair?...`) with PIN verification, standard Java/Android AES-GCM + HMAC-SHA256 key protection, non-hardware random device ID + editable nickname, trusted device persistence, and immediate revocation.
  - `ZeroSyncManifestBuilder`: builds category-filtered manifests (`PROFILES`, `CONTROLS`, `CURSORS_AND_THEMES`, `LAUNCHER_SETTINGS`, `MODPACKS_AND_MODS`, opt-in `WORLDS`) while strictly excluding `accounts/`, OAuth/MSAL/cookie files, and configs containing secrets.
  - `ZeroLocalSyncServer` & `ZeroLocalSyncClient`: ephemeral local TCP transfer session with encrypted AES-GCM framing, chunked `.part` offset resume, SHA-256 checksum verification, cancellation support, source preservation, and unreachable-network diagnostics.
  - `ZeroSyncMigrationEngine`: staged download -> SHA-256 verification -> migration preview + missing dependency checks -> non-destructive apply + history persistence (`ZeroSystemServices.SyncService`).
  - `ZeroSyncAndroidBridge` & `ZeroSyncDialogHelper`: wired into Profile Studio's Zero Tools hub with sanitized settings snapshot export and local LAN UI wizard (no Home UI changes).
- **Actual Test Results (Phases 2 + 3 + 4 + 5):**
  - **JUnit 4 Suite (8 test classes across `zero.core` + `zero.profiles` + `zero.sync`):** **`OK (28 tests)`** in `1.519s` (0 failures; fixed test `ZeroResult<Void>` check).

---

## Phase 6 Summary — Zero Sync: Conflict Resolution and Sync History (Completed)
- **Code & Documentation Implemented (`net.kdt.pojavlaunch.zero.sync` & `ZERO_ARCHITECTURE.md`):**
  - `ZeroSyncDiffEngine`: three-way manifest change detection (`baseline` / `local` / `remote`) classifying `UNCHANGED`, `ADDITION`, `REMOTE_UPDATE`, `LOCAL_ONLY`, `REMOTE_DELETED`, and `CONFLICT`, skipping matching SHA-256 files cleanly, and producing a Pre-Sync Summary.
  - `ZeroSyncConflictResolver`: supports `KEEP_LOCAL`, `TAKE_INCOMING` (backing up overwritten local files first), `COMPARE` (redacted text/binary metadata preview), and `SAFE_MERGE` restricted strictly to supported text/JSON/`options.txt` configs while explicitly blocking binary/world merges.
  - `ZeroSyncMigrationEngine` & `ZeroSyncPairingService`: added delta pull (`prepareDeltaPullPlan`, `executeDeltaPull`, `commitDeltaWithResolutions`), pre-verified staging reuse on retry, truthful `rollbackAvailable` history tracking + `rollbackAppliedSync`, and device management (`renameDevice`, `disconnectDevice`, `deleteDeviceRecord`, `pruneStaleDevices`).
  - Upgraded `ZeroSyncDialogHelper` with Pre-Sync Summary confirmation, step-by-step conflict prompt, rollback picker from Sync History, and Zero Sync Help dialog. Updated `ZERO_ARCHITECTURE.md`.
- **Actual Test Results (Phases 2 + 3 + 4 + 5 + 6):**
  - **JUnit 4 Suite (9 test classes across `zero.core` + `zero.profiles` + `zero.sync`):** **`OK (30 tests)`** in `1.684s` (0 failures).

---

## Phase 7 Summary — Zero Diagnostics: Unified Logging and Launch Timeline (Completed)
- **Code & Integration Implemented (`net.kdt.pojavlaunch.zero.diagnostics` & safe lifecycle hooks):**
  - `ZeroDiagnosticsStore`: non-blocking single-daemon-thread JSONL writer with pre-persistence `ZeroSecretRedactor` scrubbing, configurable `RetentionPolicy` (max events, max bytes, max age), multi-dimensional filtering/search, redacted export formatting, cross-process `:game` spool ingestion (`game_spool.jsonl`), and `ZeroSystemServices.DiagnosticsService`.
  - `ZeroLaunchTimelineService`: tracks `PREFLIGHT` -> `RUNTIME_CHECK` -> `ASSET_CHECK` -> `JVM_START` -> `RENDERER_INIT` -> `GAME_RUNNING` -> `EXITED`/`CRASHED`, groups events coherently by stage, and links failures cleanly to the responsible stage.
  - `ZeroDiagnosticsLogBridge`: bridges `ZeroOperationLog.global()`, `PojavApplication`, and `MainActivity` `Logger.addLogListener(...)` asynchronously without duplicating log pipelines or blocking gameplay/rendering.
  - `ZeroDiagnosticsDialogHelper`: guided offline diagnostics & launch timeline inspector reachable via Profile Studio -> Zero Tools.
  - Updated `ZERO_ARCHITECTURE.md`.
- **Actual Test Results (Phases 2 + 3 + 4 + 5 + 6 + 7):**
  - **JUnit 4 Suite (10 test classes across `zero.core` + `zero.profiles` + `zero.sync` + `zero.diagnostics`):** **`OK (33 tests)`** in `2.383s` (0 failures).

---

## Phase 8 Summary — Zero Diagnostics: Environment Checks, Crash Analysis, and Reports (Completed)
- **Code & Integration Implemented (`net.kdt.pojavlaunch.zero.diagnostics`):**
  - `ZeroEnvironmentInspector`: offline health checks for Java runtime binary existence/exec bits/architecture, JVM heap/GC flag conflicts, renderer availability, loader/mod mismatches, missing mod dependencies, required libs/natives, and storage writability/free space.
  - `ZeroFailureAnalyzer`: deterministic rule-based classifier distinguishing `CLEAN_EXIT`, `USER_CANCELLED`, `LAUNCH_FAILURE`, `CONFIRMED_CRASH`, `EXTERNAL_MEMORY_KILL`, and `INDETERMINATE_NON_ZERO_EXIT` (never falsely inferring a crash from a non-zero exit code alone), separating confirmed log evidence facts from possible causes with calibrated confidence labels (`CONFIRMED`, `LIKELY`, `POSSIBLE`, `INSUFFICIENT_EVIDENCE`).
  - `ZeroRepairCenter`: preview -> confirm -> backup revision -> apply -> rollback repair engine for JVM args, compatible runtimes, and safe fallback renderers, refusing unconfirmed mutations and preventing duplicate rollbacks.
  - `ZeroDiagnosticReportService`: sanitized diagnostic report builder & exporter with mandatory pre-export preview redacting tokens, auth headers, `/accounts/` files, and private user directory paths.
  - Upgraded `ZeroDiagnosticsLogBridge` (`captureEnvironmentSnapshot`), `ZeroDiagnosticsDialogHelper` (Health, Failure Analysis, Repair Center, Report Preview/Save), and `ZERO_ARCHITECTURE.md`.
- **Actual Test Results (Phases 2 + 3 + 4 + 5 + 6 + 7 + 8):**
  - **JUnit 4 Suite (11 test classes across `zero.core` + `zero.profiles` + `zero.sync` + `zero.diagnostics`):** **`OK (37 tests)`** in `3.223s` (0 failures; ensured API 21 compatibility by replacing `String.join` in `ZeroEnvironmentInspector`).

---

## Phase 9 Summary — Zero Extensions: Secure Foundation and Declarative Extensions (Completed)
- **Code & Integration Implemented (`net.kdt.pojavlaunch.zero.extensions` & Profile Studio SAF picker):**
  - `ZeroExtensionModels`: versioned `.zex` manifest contract, `TrustStatus` (`VERIFIED_SIGNATURE` vs `UNVERIFIED_CHECKSUM_ONLY` vs `INVALID_SIGNATURE`), `StaticCatalogueIndex` for offline/Git-hosted static catalogues, and declarative theme specs.
  - `ZexPackageService`: `.zex` packager/unpacker enforcing strict entry/size caps, path-traversal checks, declarative asset allowlisting (blocking `.dex`/`.jar`/`.so`/`.js`/scripts), per-file SHA-256 tamper verification, and `SHA256withECDSA`/`RSA` signature checks.
  - `ZeroExtensionResolver`: launcher versionCode & SDK API compatibility checks, SemVer dependency validation, and cycle detection (`A <-> B`).
  - `ZeroExtensionManager`: local install, enable, disable, update with previous-version preservation, rollback, uninstall, quarantine containment (`FAILED_QUARANTINED` on broken payloads), and `ZeroSystemServices.ExtensionsService`.
  - `ZeroExtensionHostSdk`: permission-guarded v1 read-only SDK exposing sanitized profile/diagnostics summaries and redacted notices without token or filesystem leaks.
  - `ZeroExtensionDialogHelper` wired into `ZeroProfileDialogHelper` & `ProfileEditorFragment` (SAF `.zex` picker). Updated `ZERO_ARCHITECTURE.md`.
- **Actual Test Results (Phases 2 + 3 + 4 + 5 + 6 + 7 + 8 + 9):**
  - **JUnit 4 Suite (12 test classes across `zero.core` + `zero.profiles` + `zero.sync` + `zero.diagnostics` + `zero.extensions`):** **`OK (40 tests)`** in `3.314s` (0 failures).

---

## Phase 10 Summary — Cross-System Integration, Hardening & Documentation (Completed)
- **Cross-System Hardening & API 21 Verification:**
  - Added consolidated API-21-safe & JVM-safe utilities `ZeroIo` and `ZeroBase64` under `net.kdt.pojavlaunch.zero.core`, removing all Android API 26+ `java.nio.file.Files` / `java.util.Base64` dependencies from `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/`.
  - Verified zero placeholders/stubs, verified GPLv3 (`LICENSE`) and upstream `NOTICE` attributions remain intact.
- **Cross-System Integration Suite & Documentation:**
  - Added `ZeroIntegrationWorkflowsTest.java` covering all 6 end-to-end workflows (`.zprofile` export -> loopback Zero Sync -> import -> pre-apply validation -> EnvironmentInspector & redacted diagnostic report; snapshot restore leaving unrelated `options.txt` untouched; corrupt `.zex` quarantine + `ZeroOperationLog` sink capture + rollback; bidirectional conflict resolution without silent overwrite; unavailable runtime apply block; cancelled sync retry preserving source).
  - Created `ZERO_CHANGELOG.md`, `ZERO_USER_GUIDE.md`, and `ZERO_RELEASE_CHECKLIST.md`.
- **Actual Test Results (Phases 2–10 Complete):**
  - **JUnit 4 Suite (13 test classes including `ZeroIntegrationWorkflowsTest`):** **`OK (46 tests)`** in `3.941s` (0 failures, 0 skipped).
  - **CI Status:** Local JDK/JUnit verified; Android APK & `./gradlew testDebugUnitTest` CI run queued until Phase 11 completes (no intermediate pushes).

---

## Phase 11 Summary — UI Overhaul, Settings & Cursor Studio (Home Preserved) (Completed)
- **Home Screen Preservation Verified:** `LauncherHomeFragment.java` and `fragment_launcher_home.xml` remain completely unmodified (`git diff` clean).
- **Design System & Audits Created:** `ZERO_UI_AUDIT.md`, `ZERO_UI_MIGRATION.md`, `ZERO_UI_DESIGN_SYSTEM.md`, `ZERO_UI_CHANGELOG.md`, `ZeroAlertDialog` theme, and `bg_zero_*` Obsidian/Violet drawables.
- **Settings Architecture Rebuilt:** Responsive two-pane `Zero Settings Studio` (`layout` & `layout-land`), restructured 14 canonical categories, global search across all sections, Zero Profiles / Zero Sync / Zero Diagnostics / Zero Extensions integration with SAF pickers, and zero `"SOON"` placeholder boxes.
- **Cursor Studio Rebuilt:** Obsidian/Violet `CursorCustomizationFragment` with toggleable stage backdrops, fine `±1px` X/Y hotspot calibration & center controls, Electric Violet default glow, curated packs, and full pref/bitmap backwards compatibility.
- **Other Screens Unified:** Control Editor save/exit dialogs, `pk_card`, `activity_runtime_setup.xml`, and `fragment_about.xml` aligned cleanly onto Obsidian/Violet tokens with upstream attributions preserved.

---

## ANGLE / MobileGlues Follow-up — Bundled Runtime Integration
- **Provenance and compatibility:** `ZERO_ANGLE_INTEGRATION.md` records Zalith's signed repository revision, ANGLE 2.1.1 source revisions per ABI, Git blob hashes, local SHA-256 checksums, BSD 3-Clause terms, ELF dependencies, and the API 26 floor imposed by `libnativewindow.so`.
- **Bundled libraries:** Added paired `libEGL_angle.so` and `libGLESv2_angle.so` under all four supported Android ABI directories. Existing legacy JNI packaging extracts them under `ApplicationInfo.nativeLibraryDir`; CI validates checksums and builds with x86 ABIs enabled.
- **MobileGlues handoff:** MobileGlues launch environment points `MG_ANGLE_DIR` to Zero's native library directory on API 26+, and explicitly disables borrowing on older Android. The optional ANGLE policy remains a device/MobileGlues decision; CI instrumentation attempts an actual GLES3 pbuffer and confirms ANGLE libraries are mapped.
- **Separate integration limits:** The MobileGlues companion app still needs to add Zero release/debug package names to its own allowlist and Android `<queries>`. This checkout also lacks `libmobileglues.so` for arm64-v8a. LTW currently loads system EGL internally, so this change does not claim LTW + ANGLE support. No Home screen files were changed.
- **Verification:** GitHub Actions runs JUnit, emulator ANGLE/MobileGlues initialization, and APK assembly/artifact upload. Completion is pending the successful workflow run.
