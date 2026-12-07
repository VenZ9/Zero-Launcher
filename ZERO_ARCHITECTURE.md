# Zero Launcher Architecture

This document describes the **current** implementation of Zero Launcher: the runtime model, the modules that ship, the rendering pipeline, the CI pipeline, and the UI design system. It replaces the earlier phase-planning documents.

---

## 1. Tech Stack

| Layer | Technology |
|---|---|
| Language | Java 8 (`sourceCompatibility` / `targetCompatibility` 1.8) |
| UI | Android Views / AppCompat, custom Obsidian design system |
| Android SDK | `compileSdk 34`, `targetSdk 34`, `minSdk 21` |
| Native | C / C++ via JNI (`app_pojavlauncher/src/main/jni/`) |
| NDK | `27.3.13750724` |
| Build | Gradle 8.13, Android Gradle Plugin 8.7.2 |
| Renderers | MobileGlues, ANGLE, LTW, Zink (Mesa), GL4ES / Krypton Wrapper |
| CI | GitHub Actions (`.github/workflows/build.yml`) |

Application ID: `com.zerolauncher.app` (debug: `com.zerolauncher.app.debug`).
Java package / JNI namespace: `net.kdt.pojavlaunch` (kept compatible with upstream PojavLauncher).

---

## 2. Process Model

The app uses Android's multi-process isolation to keep the launcher responsive and to survive game crashes:

| Process | Component | Responsibility |
|---|---|---|
| `:launcher` | Application default, `LauncherActivity`, fragments | Home, instance management, settings, profiles, sync, downloads |
| `:game` | `MainActivity`, `GameService` | Hosts the JVM, Minecraft, the GL surface, and in-game overlays |
| `:crash` | `FatalErrorActivity` | Isolated crash reporting so a dead game process can still surface a report |
| `:gui_installer` | `JavaGUILauncherActivity` | Runs Forge / NeoForge installer GUIs in a separate process |

Cross-process state is passed through `SharedSettings` / `CrossProcessState` and file-backed storage, never by mutating `SharedPreferences` from two processes at once.

---

## 3. Module Map

All Zero subsystems live under `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/`.

### Kept modules

```
zero/
├── core/          # storage, logging, errors, JSON, SQLite schema, safety helpers
├── profiles/      # Zero Profiles: model, revisions, merge, archive, linking
└── sync/          # Zero Sync: pairing, manifest, LAN transport, diff/merge
```

- **`zero.core`** — `ZeroStorageRoots`, `ZeroJsonStore` / `ZeroJsonEnvelope` (atomic versioned JSON), `ZeroDatabaseHelper` / `ZeroDatabaseSchema` (SQLite WAL), `ZeroOperationLog`, `ZeroError` / `ZeroResult`, `ZeroArchiveSafety` (path-traversal, credential filtering, executable blocking), `ZeroSecretRedactor`.
- **`zero.profiles`** — `ZeroProfileManager`, `ZeroProfileData`, `ZeroProfileGson`, `ZeroProfileValidator`, `ZeroProfileRevisionService`, `ZeroProfileMergeService`, `ZProfileArchiveService` (`.zprofile` import/export), `ZeroProfileLinkService`, `AndroidProfileBridge`.
- **`zero.sync`** — `ZeroSyncPairingService` (ephemeral PIN/QR, AES-GCM/HMAC), `ZeroSyncManifestBuilder`, `ZeroLocalSyncServer` / `ZeroLocalSyncClient`, `ZeroSyncDiffEngine`, `ZeroSyncConflictResolver`, `ZeroSyncMigrationEngine`, `ZeroSyncAndroidBridge`.

### Removed modules

**Zero Extensions and Zero Diagnostics have been removed.** Their feature packages (`zero/extensions/`, `zero/diagnostics/`), UI entry points, settings categories, dialogs, and services no longer exist and are not part of the launch path.

> Legacy note: two schema-contract files (`core/contracts/ExtensionContracts.java` and `core/contracts/DiagnosticsContracts.java`) still exist because `ZeroSystemServices` declares their interfaces. No implementation, UI, or runtime service consumes them; they are inert and kept only so the shared contract file compiles.

---

## 4. Rendering Pipeline

### Renderer selection

`Tools.LOCAL_RENDERER` holds the active renderer id for the current profile. `Tools.getCompatibleRenderers(context)` returns the renderers the device can actually initialise; the Profile Editor only exposes that list. Typical ids include:

`opengles2`, `opengles3`, `opengles3_KW`, `opengles3_ltw`, `opengles_mobileglues`, `opengles3_desktopgl_zink`, `opengles3_desktopgl_zink_kopper`, `vulkan_zink`, `gallium_freedreno`, `gallium_panfrost`.

`JREUtils.loadGraphicsLibrary()` maps the id to a native library (`libgl4es_115.so`, `libng_gl4es.so`, `libltw.so`, `libmobileglues.so`, `libOSMesa.so`, `libglxshim.so`, …) and `dlopen`s it. If the chosen library cannot be loaded, the launcher falls back to the Krypton Wrapper; the fallback load is checked, and a second failure is routed to `RendererSafety.handleNativeFailure(...)` instead of continuing with a broken renderer.

### Renderer Safe Mode (`RendererSafety.java`)

- **Counter** — `renderer_crash_count_<profileKey>_<renderer>` in `LauncherPreferences.DEFAULT_PREF`.
- **Increment** — `Tools.launchMinecraft(...)` records the attempt with `commit()` immediately before `JREUtils.launchJavaVM(...)`, so a native-only crash is still counted on the next launch.
- **Prompt** — `MainActivity.runCraft(...)` calls `RendererSafety.maybeSwitchRenderer(...)` after resolving the renderer. At `CRASH_THRESHOLD = 2`, an alert asks whether to switch. **Yes** writes the safe renderer into `MinecraftProfile.pojavRendererName`, persists the profile, clears the streak, and launches with the new renderer. **No** keeps the renderer for this attempt and clears the streak.
- **Safe renderer order** — the first compatible, different renderer from `opengles2` → `opengles3_KW` → `opengles3_ltw` → `opengles_mobileglues`; if none differ, the current renderer is retried.
- **Reset** — clean JVM exit (`exitCode == 0`) in `JREUtils`, and any manual renderer change in `ProfileEditorFragment`, clear the streak.
- **Native fallback** — `JREUtils` wraps `VMLauncher.launchJVM(...)`, and `MinecraftGLSurface.realStart(...)` wraps `JREUtils.setupBridgeWindow(...)`. A throwable records a strike, switches the profile to a compatible renderer, and shows a "reopen the game" dialog instead of letting the process die silently.

### e4mc LAN hosting (`JREUtils.java`)

`MinecraftProfile.enableE4mc` is an opt-in per-profile flag. During JVM argument assembly, `JREUtils`:

1. Copies the bundled `components/e4mc-agent/MasterixE4mcAgent.jar` from assets to `DIR_DATA/e4mc-agent.jar` when missing.
2. Adds `-javaagent:<DIR_DATA>/e4mc-agent.jar` to the JVM arguments.
3. Treats any copy/injection failure as non-fatal: it is logged and the game launches without LAN hosting.

This runs alongside the always-on `methods_injector_agent.jar` and the optional `authlib-injector` agents.

---

## 5. CI Pipeline

`.github/workflows/build.yml` runs on pushes to `main`, `master`, and `develop`, on pull requests, and on manual dispatch.

| Step | What it does |
|---|---|
| Checkout | Clones with recursive submodules (SDL, sdl2-compat, LTW) |
| JDK 17 | Temurin 17 |
| Android SDK | `platform-tools`, `platforms;android-34`, `build-tools;34.0.0`, `ndk;27.3.13750724`, `ndk;28.2.13676358`, `cmake;3.22.1` |
| Gradle cache | `gradle/actions/setup-gradle@v4` |
| Build Zero Launcher APK | `:app_pojavlauncher:assembleDebug -PkeepX86=true` |
| Decode Keystore | `echo "${{ secrets.KEYSTORE_BASE64 }}" \| tr -d '\r\n' \| base64 --decode > app_pojavlauncher/zero-release.keystore`, then verifies the file is non-empty |
| Build Release APK | `:app_pojavlauncher:assembleRelease -PkeepX86=true` with `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` from Secrets |
| Upload APK | Uploads `debug/*.apk` and `release/*.apk` as the `ZeroLauncher-APKs` artifact |

`app_pojavlauncher/build.gradle` defines `signingConfigs.release` from those environment variables (or `SIGNING_*` / Gradle properties) and applies it only when the keystore exists and all credentials are present. With secrets configured, the output is a signed `ZeroLauncher-<version>-release.apk`; without them, the build falls back to an unsigned release APK. Release type uses `minifyEnabled true` with `proguard-rules.pro`.

---

## 6. UI Design System

### Visual direction

**Obsidian Studio & Electric Violet** — deep matte obsidian surfaces, crisp 1dp structural hairlines, calm hierarchy, high-contrast white type, and Electric Violet reserved for active state, focus, and primary actions.

### Color tokens

| Token | Value | Usage |
|---|---|---|
| `zero_bg` | `#09090B` | Canvas / screen background |
| `zero_surface` | `#18181B` | Cards, rails, sheets |
| `zero_surface_elevated` | `#202026` | Elevated interactive surfaces |
| `zero_border` | `#27272A` | 1dp structural hairlines |
| `zero_accent` | `#7C3AED` | Primary brand / active state |
| `zero_accent_light` | `#A78BFA` | Soft highlight, eyebrows, mono values |
| `zero_accent_dark` | `#6D28D9` | Pressed / container violet |
| `zero_text_primary` | `#FFFFFF` | Primary text |
| `zero_text_secondary` | `#A0A5B0` | Summary / helper text |
| Muted caption | `#71717A` | Captions |
| Healthy | `#10B981` | Success / ready (tint `#1A10B981`) |
| Warning | `#F59E0B` | Caution (tint `#1AF59E0B`) |
| Error | `#EF4444` | Critical (tint `#1AEF4444`) |

### Shape, spacing, elevation

- Major cards/panels: `16dp` radius, `1dp` `#27272A` border on `#18181B`; hierarchy from contrast and borders, not heavy shadows.
- Action pills / ghost buttons: `12dp` radius, tactile press feedback.
- Primary buttons: violet gradient `#7C3AED` → `#6D28D9`, `12dp` radius, bold white label.
- Dialogs / bottom sheets: `#18181B`, `20–24dp` radius, `1dp` border.
- Spacing scale: `4dp` micro, `8dp` row gap, `12dp` card gap, `16dp` section padding, `20–24dp` screen gutter.

### Typography (`@font/zero_display`)

- Eyebrow: `10sp` uppercase, `0.16` letter spacing, `#A78BFA`.
- Screen title: `20–24sp` bold `#FFFFFF`.
- Section title: `13sp` bold `#FFFFFF`, `0.06` letter spacing.
- Setting title: `15sp` `#FFFFFF`.
- Summary/helper: `12.5sp` `#A0A5B0`, `2dp` line spacing.
- Technical/numeric (`-Xmx`, coordinates): monospace `11–12sp` `#A78BFA`.

### Layout and motion

- Landscape-first and portrait-capable: fixed navigation rail + detail pane on large screens; category pills + search + grouped cards on compact screens.
- All motion respects `MotionSpeed.isEnabled()`; reduced-motion mode settles directly into the final alpha/scale state with no off-screen clipping.
