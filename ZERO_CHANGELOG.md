# Zero Launcher — Architecture & Feature Changelog

## Unreleased (Phases 1–10 Engineering Foundation)

### ANGLE and MobileGlues integration
- Bundled Zalith's ANGLE 2.1.1 EGL/GLES pairs for x86, x86_64, arm64-v8a, and armeabi-v7a under the existing `jniLibs` packaging configuration; retained ANGLE's BSD 3-Clause notice and pinned source/blob/SHA-256 provenance.
- Routed MobileGlues to Zero's extracted native library directory on Android API 26+, with an explicit no-borrow override on API 21–25 because ANGLE depends on `libnativewindow.so` (first available at API 26).
- Added an Android emulator instrumentation smoke test that creates a GLES3 pbuffer through ANGLE and MobileGlues and checks that both ANGLE libraries were mapped by the MobileGlues process.
- Updated CI to verify vendored ANGLE SHA-256 checksums, run the existing JUnit suite, execute the emulator renderer test, build an APK with all four ABI filters enabled, and upload the APK artifact.
- Documented that the separate MobileGlues companion app does not yet allowlist Zero package IDs, the current packaged MobileGlues backend omits arm64-v8a, and upstream LTW opens system `libEGL.so`; ANGLE support is not claimed for these incomplete paths.

### Added
- **Zero Core Platform (`net.kdt.pojavlaunch.zero.core`)**
  - Unified storage layout (`ZeroStorageRoots`), typed `ZeroResult<T>` / `ZeroError` handling, secret-scrubbed structured `ZeroOperationLog`, `ZeroSecretRedactor`, `ZeroJsonStore` with schema migrations, `ZeroDatabaseHelper` SQLite persistence, ZIP/tar archive safety (`ZeroArchiveSafety`), and Android API 21 compatibility utilities (`ZeroIo`, `ZeroBase64`).
  - Versioned contract interfaces (`ProfileContracts`, `SyncContracts`, `DiagnosticsContracts`, `ExtensionContracts`, `ZeroSystemServices`).
- **Zero Profiles (`net.kdt.pojavlaunch.zero.profiles`)**
  - Portable profile schema (`ZeroProfileData`) with unknown-field preservation (`ZeroProfileGson`), environment preflight validation (`ZeroProfileValidator`), CRUD & search (`ZeroProfileManager`), lightweight and full `.zprofile` export/import with credential exclusion (`ZProfileArchiveService`), non-destructive instance linking & reversible backups (`ZeroProfileLinkService`), snapshot revision history & rollback (`ZeroProfileRevisionService`), and selective conflict-aware merge (`ZeroProfileMergeService`).
- **Zero Sync (`net.kdt.pojavlaunch.zero.sync`)**
  - Offline LAN pairing via short-lived verification codes (`ZeroSyncPairingService`), HMAC/token-authenticated loopback/LAN HTTP transport (`ZeroLocalSyncServer`, `ZeroLocalSyncClient`), credential/binary-safe manifest filtering (`ZeroSyncManifestBuilder`), delta change detection (`ZeroSyncDiffEngine`), explicit conflict resolution (`ZeroSyncConflictResolver`: `KEEP_LOCAL`, `TAKE_INCOMING`, `KEEP_BOTH`, `COMPARE`, `SAFE_MERGE`), resumable staged transfers, and reversible sync rollback (`ZeroSyncMigrationEngine`).
- **Zero Diagnostics (`net.kdt.pojavlaunch.zero.diagnostics`)**
  - Non-blocking asynchronous JSONL event store with secret redaction & retention caps (`ZeroDiagnosticsStore`), multi-stage launch timeline tracking (`ZeroLaunchTimelineService`), safe Pojav/MainActivity log bridge (`ZeroDiagnosticsLogBridge`), pre-launch environment inspector (`ZeroEnvironmentInspector`), evidence-driven failure analyzer (`ZeroFailureAnalyzer`), preview-and-rollback repair center (`ZeroRepairCenter`), and redacted diagnostic bundle export (`ZeroDiagnosticReportService`).
- **Zero Extensions (`net.kdt.pojavlaunch.zero.extensions`)**
  - Declarative `.zex` package format with entry/size limits, path-traversal checks, executable payload blocking, SHA-256 verification, and `SHA256withECDSA`/`RSA` signature verification (`ZexPackageService`), SemVer dependency and cycle resolution (`ZeroExtensionResolver`), quarantine & rollback lifecycle management (`ZeroExtensionManager`), and permission-scoped host SDK (`ZeroExtensionHostSdk`).
- **Verification & Build**
  - Automated JUnit 4 verification suite across `zero.core`, `zero.profiles`, `zero.sync`, `zero.diagnostics`, `zero.extensions`, and `ZeroIntegrationWorkflowsTest`.
  - Android `minSdkVersion 21` compatibility verified across all `zero/` runtime classes.
