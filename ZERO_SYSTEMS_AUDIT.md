# ZERO SYSTEMS AUDIT

**Phase:** 1 — Audit & Planning Only  
**Repository:** Zero Launcher (`/data/data/com.termux/files/home/Zero-Launcher`)  
**Scope:** Full technical inventory of existing systems, storage, security boundaries, build/test readiness, reusable building blocks, and Phase 11 UI preservation boundaries prior to implementing Phases 2–11.

---

## 1. Current Architecture Overview

Zero Launcher is a multi-module Android project built on Gradle (`settings.gradle`, `build.gradle`, `app_pojavlauncher/build.gradle`) with Android Gradle Plugin `8.7.2`, `compileSdk = 34`, `minSdkVersion 21`, `targetSdkVersion 34`, Java 8 source/target compatibility (`JavaVersion.VERSION_1_8`), NDK `27.3.13750724` (`app_pojavlauncher/src/main/jni/Android.mk`), and `applicationId "com.zerolauncher.app"` (`namespace 'net.kdt.pojavlaunch'`).

### Modules (`settings.gradle`)
- `:app_pojavlauncher` — main Android application (Kotlin not configured; pure Java + AndroidX + Material3 + NDK/JNI).
- `:jre_lwjgl3glfw` (`:lwjgl-3.3.3`, `:lwjgl-3.4.1`, `:lwjgl-3.4.2`) — LWJGL3 GLFW Java/native bridge JARs bundled into assets.
- `:arc_dns_injector` — DNS agent JAR bundled into assets.
- `:methods_injector_agent` — Java agent JAR bundled into assets.
- `:forge_installer` — Forge installer helper JAR bundled into assets.

### Multi-Process Model (`app_pojavlauncher/src/main/AndroidManifest.xml`)
The app deliberately runs across isolated Android processes:
1. `:launcher` (default `<application android:process=":launcher">`) — `TestStorageActivity`, `LauncherActivity`, `RuntimeSetupActivity`, `ServerHubActivity`, `CrashActivity`, `ProfileLogActivity`, `CustomControlsActivity`, `ImportControlActivity`, `ProgressService`.
2. `:game` — `MainActivity` and `GameService` (runs the JVM + Minecraft + GL/Vulkan native loop).
3. `:gui_installer` — `JavaGUILauncherActivity` (mod installer GUI execution).
4. `:crash` — `FatalErrorActivity`.

**Architectural implication:** Any shared data written or read by both `:launcher` and `:game` (diagnostics events, active profile snapshots, shared settings, sync locks) cannot rely on standard `MODE_PRIVATE` `SharedPreferences` caching across processes; it requires atomic file I/O with locks, SQLite WAL with explicit single-writer/cross-process semantics, or explicit bundle extras at launch time.

### Storage Layout (`Tools.java`, `PojavApplication.java`, `MultiRTUtils.java`)
- `Tools.DIR_CACHE` — app cache dir (covers `profile_bg_cache` in `ProfileGifSupport`).
- `Tools.DIR_DATA` — `ctx.getFilesDir().getParent()`.
  - `Tools.MULTIRT_HOME` = `DIR_DATA + "/runtimes"` (installed Java runtimes managed by `MultiRTUtils`).
  - `Tools.DIR_ACCOUNT_NEW` = `DIR_DATA + "/accounts"` (per-account JSON files managed by `MinecraftAccount` / `PojavProfile`).
  - `DIR_DATA + "/skins/"` — `<username>_skin.png` and `<username>_metadata.json`.
  - `DIR_DATA + "/performance/launch_diagnostics.txt"` — written per launch by `LaunchDiagnostics`.
  - `ctx.getFilesDir()/gl_breadcrumb.txt` — native GL init phase breadcrumb checked in `PojavApplication.onCreate()`.
  - `ctx.getFilesDir()/cs_shared_state.json` (+ `.lock`, `.bak`) — `CrossProcessState` JSON guarded by `FileLock`.
- `Tools.DIR_GAME_HOME` — `ctx.getExternalFilesDir(null)` on Android 10+ (API 29+), or `/games/Amethyst` on older SDKs.
  - `Tools.DIR_GAME_NEW` = `DIR_GAME_HOME + "/.minecraft"` (`launcher_profiles.json`, `versions/`, `libraries/`, `assets/`, `crash-reports/`, `mods/`, `resourcepacks/`, `shaderpacks/`, `options.txt`).
  - `DIR_GAME_HOME + "/profile_logs/<sanitizedKey>/latestlog.txt"` — managed by `ProfileLogStore`.
  - `Tools.CTRLDEF_FILE` / `Tools.CTRLMAP_PATH` / `Tools.DIR_CURSORS` — touch control JSON layouts and custom cursor bitmaps.

---

## 2. Inventory of Existing Capabilities Mapped to Planned Zero Systems

### A. Zero Profiles (Phases 3–4)
**Existing implementation:**
- `LauncherProfiles` (`net.kdt.pojavlaunch.value.launcherprofiles`) reads/writes `<DIR_GAME_NEW>/launcher_profiles.json` using `Tools.GLOBAL_GSON` (`MinecraftLauncherProfiles`), with strict + lenient JSON recovery, corrupt backup (`launcher_profiles.json.corrupt-<ts>.bak`), invalid-entry purging, `ProfileOrderManager`, and `sProfileUpdateListeners`.
- `MinecraftProfile` models `name`, `type`, `created`, `lastUsed`, `icon`, `background`, `lastVersionId`, `gameDir`, `javaDir`, `javaArgs`, `logConfig`, `logConfigIsXML`, `pojavRendererName`, `controlFile`, `resolution[]`, `favorite`, `favoriteOrder`, `normalOrder`, plus helper checks (`isOptiFine()`, `isVanilla()`, `DEFAULT_VERSION = "1.21.11"`).
- `ProfileEditorFragment` handles profile editing, version/runtime/renderer selection, mod/resource/shaderpack imports, and `MCOptionUtils` reads/writes `options.txt`.
- `LaunchSnapshot` captures immutable per-launch fingerprints (`versionId`, `runtimeName`, `rendererId`, `accountName`, `accountType`, `controlFileFingerprint`, `modDirectoryFingerprint` via SHA-256).

**Gaps vs Phase 3–4 Requirements:**
- No schema-versioned portable `.zprofile` archive format (lightweight config/mod-manifest vs full archive including safe user assets/worlds).
- No profile categories (`Complete`, `Configuration-only`, `Modpack/reference`, `Custom`).
- No path-traversal archive validation or pre-apply validation report for `.zprofile` imports.
- No persisted revision history, revision diff/compare, selective merge with explicit conflict choices, or atomic backup-and-rollback on failed profile application.
- Residual default `MinecraftProfile.background` points to `"res:cs_default_profile_bg"` (`ProfileGifSupport`).

### B. Zero Sync (Phases 5–6)
**Existing implementation:**
- No local peer-to-peer device pairing, device trust registry, sync manifests, SHA-256 resumable local-network transport, or sync conflict resolution currently exists.
- Reusable local primitives already present: `Tools.GLOBAL_GSON`, `DownloadUtils` (pattern for streamed/segmented byte transfers), `LaunchSnapshot.sha256`, Android permissions `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE_DATA_SYNC` (`ProgressService`).
- Existing `CsFirebaseMessagingService` handles optional push notifications/topics, not user data sync.

**Gaps vs Phase 5–6 Requirements:**
- Requires trusted paired-device store (explicit user confirmation / pairing code or QR payload), revocation, and unauthenticated peer rejection.
- Requires category-filtered export/sync manifests (profiles, control layouts, cursor/theme settings, launcher preferences; optional worlds/mods) with explicit secret exclusion (never `DIR_ACCOUNT_NEW` JSONs or auth tokens).
- Requires local-network transport + resumable chunk/SHA-256 verification + path-traversal rejection + binary-safe conflict resolution (never merging binary Minecraft world data) + pre-sync summary + sync history + rollback.

### C. Zero Diagnostics (Phases 7–8)
**Existing implementation:**
- `PojavApplication.onCreate()` checks `gl_breadcrumb.txt` for native GL init crashes, queues `CsNotifier.queueBootNotice(...)`, and sets `Thread.setDefaultUncaughtExceptionHandler` writing `latestcrash.txt`.
- `Logger` provides JNI log hook (`appendToLog`, `begin`, `setLogListener`) feeding `LoggerView` in `:game`.
- `ProfileLogStore` maintains one `latestlog.txt` per profile key (`profile_logs/<sanitizedKey>/latestlog.txt`); `ProfileLogActivity` displays zoomed logs and supports clipboard/file share and optional `mclo.gs` upload.
- `CrashAnalyzer` runs deterministic offline pattern triage across 13 failure categories (`Memory`, `Java runtime`, `Mod dependency`, `Mod conflict`, `Binary incompatibility`, `Missing library`, `Graphics renderer`, `Native component`, `Native crash`, `Mod recursion`, `Storage`, `Account`, `Android memory pressure`, `Java exception`) with regex culprit hints and confidence scores.
- `CrashActivity` presents diagnosis, fixes, raw log, copy/share, and `mclo.gs` upload.
- `LaunchDiagnostics` writes `<DIR_DATA>/performance/launch_diagnostics.txt` covering presentation chain (`options.txt` vsync/maxFps, `PREF_FORCE_VSYNC`, Zink/GL4ES env vars).
- `PerformanceEngine` coordinates `DeviceCapability`, `PerformancePolicy`, `SchedulingPolicy`, `ThermalGovernor`, and `FrameSampleCollector`.

**Gaps vs Phase 7–8 Requirements:**
- No unified structured event store (`timestamp`, `component`, `severity`, `eventId`, `message`, metadata, `sessionId`, `profileKey`, optional stack trace) with bounded retention and non-blocking async buffered persistence across `:launcher` and `:game`.
- No explicit Launch Timeline stage model (preflight -> runtime/asset verification -> JVM args -> renderer init -> game process start -> exit/crash classification).
- No unified Environment Inspector / pre-launch health check engine (storage writability, available JRE vs target MC version, renderer library readiness, invalid control/profile references, low-memory risk) or Repair Center with preview + backup + rollback.
- `CrashActivity` / `ProfileLogActivity` log copy/share/upload paths currently lack a centralized deterministic **secret/token/path redaction pipeline** before saving or sharing diagnostic bundles.

### D. Zero Extensions (Phase 9)
**Existing implementation:**
- `ThemeManager` manages 6 compiled `@StyleRes` presets (`PRESETS` array) and background gradient preference (`enable_bg_gradient`).
- `CustomControls` stores versioned JSON control layouts (`version = 8`, buttons, drawers, joysticks).
- `CursorManager` / `CursorCustomizationFragment` manage cursor bitmaps, glow/opacity/scale/hotspot prefs, and hardcoded `CursorPack` items.
- `Tools` supports importing `.jar` mod installers and `.zip`/`.mrpack` modpacks, and `customctrl` `.json` files via `ImportControlActivity`.

**Gaps vs Phase 9 Requirements:**
- No `.zex` package archive specification, manifest validator, semver/launcher compatibility checking, dependency resolution, lifecycle store (install, enable, disable, update, uninstall, rollback), tamper/digest verification, failure isolation/safe-mode disable, or read-only host SDK contract.
- Must strictly enforce **declarative-only** extension payloads (themes/color tokens, control layouts, cursor presets, declarative preference/rule packs) with zero arbitrary JS/Kotlin/Java bytecode/native `.so` execution.

### E. Build, Dependencies & Test Harness Audit
**Verified findings in `app_pojavlauncher/build.gradle`:**
- Libraries present: `gson:2.10.1`, `commons-io:2.14.0`, `commons-compress:1.24.0`, `commons-codec:1.15`, `exp4j:0.4.8`, `jdom2:2.0.6.1`, `tukaani:xz:1.8`, `androidx.preference:1.2.0`, `androidx.core:1.13.1`, `androidx.constraintlayout:2.1.4`, `androidx.viewpager2:1.1.0-beta01`, `material:1.12.0`, Firebase BOM `32.8.1` (`firebase-database`, `firebase-messaging`).
- **Missing unit test configuration:** `app_pojavlauncher/build.gradle` currently has **no** `testImplementation` dependencies (e.g., `junit:junit:4.13.2`), and `app_pojavlauncher/src/test/java/net/kdt/pojavlaunch/ExampleUnitTest.java` does not exist. Adding offline/standard JVM JUnit 4 tests in Phase 2 will require adding `testImplementation 'junit:junit:4.13.2'` and Android/org.json test support as appropriate.
- **CI Workflow (`.github/workflows/build.yml`):** Currently runs `./gradlew assembleDebug --no-daemon --stacktrace` on pushes/PRs to `main`/`master`/`develop`, but does **not** run `./gradlew testDebugUnitTest` yet (can be extended in Phase 2/10 if permitted, or run explicitly).
- **Environment Blocker Observed During Phase 1:** Tool shell execution (`run_command`) currently fails in this host environment with `fork/exec /data/data/com.termux/files/usr/glibc/lib/ld-linux-aarch64.so.1: invalid argument.` Phase 1 (audit & documentation) requires no shell builds or code edits, but Phase 2+ compilation and unit test execution cannot run locally until `run_command` execution is restored.

### F. UI Architecture & Phase 11 Boundary
**Strictly Protected Home Page (DO NOT MODIFY in Phase 11):**
- `net.kdt.pojavlaunch.fragments.LauncherHomeFragment` (`2,279` lines)
- `app_pojavlauncher/src/main/res/layout/fragment_launcher_home.xml` (`929` lines)
- Visual design system already established in `res/values/colors.xml`: Obsidian/Violet palette (`zero_bg = #09090B`, `zero_surface = #18181B`, `zero_border = #27272A`, `zero_accent = #7C3AED`, `zero_accent_light = #A78BFA`, `zero_accent_dark = #6D28D9`, `zero_text_primary = #FFFFFF`, `zero_text_secondary = #A0A5B0`) and `@font/zero_display`.

**Non-Home UI Inventory Targeted for Phase 11 Full Redesign (preserving backend logic):**
- Root activity shell & navigation dock outside Home (`LauncherActivity`, `activity_pojav_launcher.xml`, `include_lh_dock.xml`)
- Settings hierarchy (`LauncherPreferenceFragment`, `PreferenceCategory`/pages, adapters, `QuickSettingSideDialog`)
- Cursor studio (`CursorCustomizationFragment` / `fragment_cursor_customization.xml`)
- Profile/Instance editor & management (`ProfileEditorFragment`, `RightPaneHomeFragment`, dialogs/creation sheets)
- Account authentication & management (`SelectAuthFragment`, `LocalLoginFragment`, `MicrosoftLoginFragment`, `ElybyLoginFragment`, `mcAccountSpinner`)
- Mod/Resource browser (`ModsSearchFragment`, `DownloadListFragment`)
- Controls & Gamepad editors (`CustomControlsActivity`, `GamepadMapperFragment`)
- Server Hub (`ServerHubActivity`)
- Diagnostics/Crash/Log/About screens (`CrashActivity`, `ProfileLogActivity`, `AboutFragment`, `RuntimeSetupActivity`, `CsNotifier`, alert/bottom sheets)

---

## 3. Security, Privacy & Stability Boundaries

1. **Authentication Secret Isolation (Hard Rule):**
   - `MinecraftAccount` files under `Tools.DIR_ACCOUNT_NEW` contain `accessToken`, `clientToken`, `msaRefreshToken`, `xuid`, and `expiresAt`.
   - Zero Profiles (`.zprofile` exports/revisions), Zero Sync manifests/transfers, Zero Diagnostics logs/reports, and Zero Extensions **must never** read, embed, transmit, or log credentials, session tokens, CurseForge API keys (`getCFApiKey()`), FCM tokens, or private auth payloads.
2. **Archive & Path Safety:**
   - Every ZIP/archive extractor and sync receiver (`.zprofile`, `.zex`, Zero Sync file drops) must canonicalize target paths (`file.getCanonicalPath()`) and reject `..`, absolute paths, symlink escapes, oversized decompressed entries (zip-bomb caps), and invalid filenames before writing any byte outside the sandboxed staging directory.
3. **Code Execution Prohibition in Extensions:**
   - `.zex` packages must be strictly declarative JSON + static validated assets (e.g. PNG/WebP/colors/control layouts). Reject `.dex`, `.jar`, `.class`, `.so`, `.sh`, or script payloads during validation and installation.
4. **JNI & Native Stability:**
   - Never rename Java classes or packages referenced by `app_pojavlauncher/src/main/jni/` or `@Keep` JNI callbacks (`Logger`, `JREUtils`, `CallbackBridge`, `MainActivity`, `MinecraftProfile`, `MinecraftAccount`).
5. **Offline-First Guarantee:**
   - All four Zero Systems operate 100% locally offline (or strictly over user-authorized local LAN/Wi-Fi for Zero Sync) without paid APIs, paid SDKs, subscriptions, or mandatory cloud accounts.
