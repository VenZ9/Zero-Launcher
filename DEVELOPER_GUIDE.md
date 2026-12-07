# Zero Launcher — Developer Guide

**Audience:** contributors working on the Android app, the JNI layer, or CI.
**Companion docs:** `README.md` (user-facing) and `ZERO_ARCHITECTURE.md` (high-level design).

All paths below are relative to the repository root. Source root:
`app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/`.

---

## 1. The "DO NOT BREAK" Files

These files carry the launch path, the native boundary, or the game process. Refactor them only with on-device testing.

| File | Why it is critical | Safe way to change it |
|---|---|---|
| `utils/JREUtils.java` | The entire JVM bootstrap: runtime layout, `LD_LIBRARY_PATH`, argument assembly, renderer `dlopen`, `-javaagent` injection, `VMLauncher.launchJVM`, exit-code handling. Also declares `native` methods (`chdir`, `dlopen`, `setLdLibraryPath`, `setupBridgeWindow`, `releaseBridgeWindow`, `initializeHooks`, `setupExitMethod`, `renderAWTScreenFrame`) bound from `jni/utils.c` and `jni/egl_bridge.c`. | Make additive changes. Never rename a `native` method. Test a real launch (debug + release/minified). |
| `Tools.java` | The god-class: `DIR_DATA`, `DIR_GAME_HOME`, `DIR_GAME_NEW`, `CTRLMAP_PATH`, `copyAssetFile`, launch argument construction, `launchMinecraft(...)`, `LOCAL_RENDERER`, `getCompatibleRenderers(...)`. Many features read these constants. | Touch narrowly and grep every caller. Keep path constants stable. |
| `MinecraftGLSurface.java` | Bridges Android's `SurfaceView` / GL surface to the native EGL layer. `realStart(...)` calls `JREUtils.setupBridgeWindow(surface)`, then starts the game thread. | Keep `setupBridgeWindow` inside the existing try/catch → `RendererSafety.handleNativeFailure(...)`. Do not do blocking work on the UI thread. |
| `MainActivity.java` | Declared as `android:process=":game"` in `AndroidManifest.xml`; it hosts the game surface, JVM, and in-game overlays. `runCraft(...)` starts the launch pipeline. | Never block the main thread. Launch work belongs on the executor/background thread. Keep `@Keep` methods intact. |

### JNI and `@Keep` rule

**Never rename JNI methods, their signatures, or `@Keep` classes.** Native code looks them up by exact name/signature. Important examples:

- `org/lwjgl/glfw/CallbackBridge.java` — input bridge; methods are `@Keep @CriticalNative` (`nativeSendKey`, `nativeSendChar`, `nativeSendCursorPos`, …).
- `net/kdt/pojavlaunch/Logger.java` — `@Keep`; `appendToLog`, `begin`, and `setLogListener` are called from native/reflection paths.
- `JAssets.java`, `JAssetInfo.java`, `JMinecraftVersionList.java`, `CriticalNativeTest.java`, `ExitActivity.java` — model/native entry points.
- `utils/JREUtils.java` — native declarations listed above.

`app_pojavlauncher/proguard-rules.pro` keeps `net.kdt.pojavlaunch.**` and `org.lwjgl.**`, but that does not protect you from renaming a method in source. The JNI symbol and the Java name must stay in sync.

---

## 2. Feature Map (Where to find things)

| Feature | Primary files | Notes |
|---|---|---|
| **Smart JVM Tuning** | `performance/JvmPolicy.java` (hardware → heap/GC flags), `utils/JREUtils.java` (`getSmartJvmArgs(...)` → `JvmPolicy.smartFlags(...)`), `performance/PerformanceEngine.java` / `PerformancePolicy.java` (session/thermal/ADPF hooks) | Explicit profile/user `-Xmx` and JVM args win; policy only fills defaults. |
| **Renderer Safe Mode** | `utils/RendererSafety.java` (counter, prompt, fallback, native failure), `Tools.java` (`LOCAL_RENDERER`, `getCompatibleRenderers`), `MainActivity.java` (`runCraft` prompt), `utils/JREUtils.java` (record/reset/fallback), `MinecraftGLSurface.java` (surface failure catch), `fragments/ProfileEditorFragment.java` (reset on manual renderer change) | Counter key: `renderer_crash_count_<profileKey>_<renderer>`. Threshold: 2 launches. |
| **e4mc LAN Hosting** | `utils/JREUtils.java` (search for `e4mc` / `-javaagent`, ~line 582), `value/launcherprofiles/MinecraftProfile.java` (`enableE4mc`), `fragments/ProfileEditorFragment.java` (toggle) | Agent JAR: `assets/components/e4mc-agent/MasterixE4mcAgent.jar`, copied to `DIR_DATA/e4mc-agent.jar`. Failures are non-fatal. |
| **Zero Profiles** | `zero/profiles/` — `ZeroProfileManager.java`, `ZeroProfileData.java`, `ZeroProfileGson.java`, `ZeroProfileValidator.java`, `ZeroProfileRevisionService.java`, `ZeroProfileMergeService.java`, `ZProfileArchiveService.java`, `ZeroProfileLinkService.java`, `AndroidProfileBridge.java` | `.zprofile` import/export; revisions and safe restore; account secrets excluded. |
| **Zero Sync** | `zero/sync/` — `ZeroSyncPairingService.java`, `ZeroSyncTransport.java`, `ZeroSyncManifestBuilder.java`, `ZeroLocalSyncServer.java`, `ZeroLocalSyncClient.java`, `ZeroSyncDiffEngine.java`, `ZeroSyncConflictResolver.java`, `ZeroSyncMigrationEngine.java`, `ZeroSyncAndroidBridge.java`, `ZeroSyncDialogHelper.java` | Offline LAN only; pairing + AES-GCM/HMAC; no cloud backend. |
| **UI / Theme** | `res/values/colors.xml` (`zero_bg`, `zero_surface`, `zero_accent`, …), `res/values/styles.xml`, `prefs/screens/LauncherPreferenceFragment.java`, `LauncherActivity` + `fragments/LauncherHomeFragment.java` | Design tokens and typography are documented in `ZERO_ARCHITECTURE.md` §6. Reuse `@color/zero_*`; do not hard-code hex values. |

---

## 3. The LWJGL Native Hazard (CRITICAL)

Minecraft on Android needs **Android-built LWJGL 3.3.3 natives**; desktop LWJGL JARs are not enough.

**Bundled location**

```
app_pojavlauncher/src/main/assets/components/lwjgl-3.3.3-natives/arm64-v8a/
├── liblwjgl.so
├── liblwjgl_opengl.so
├── liblwjgl_stb.so
├── liblwjgl_tinyfd.so
├── liblwjgl_nanovg.so
├── libfreetype.so
├── libopenal.so
├── libgl4es_114.so
├── libOSMesa.so
├── libvulkan_freedreno.so
├── libVkLayer_khronos_timeline_semaphore.so
├── libjnidispatch.so
└── libunpack200.so
```

**Runtime extraction**

`tasks/AsyncAssetManager.java` → `unpackComponents()` → `unpackLwjglNatives()`:

1. Reads `assets/components/lwjgl3/<version>/version` and compares it to
   `DIR_GAME_HOME/lwjgl3/<version>/version`.
2. Copies every file from `assets/components/lwjgl-<version>-natives/<arch>/`
   into `DIR_DATA/lwjgl-<version>-natives/<arch>/` via `Tools.copyAssetFile(...)`.
3. `JREUtils` adds `DIR_DATA/lwjgl-3.3.3-natives/<arch>` to `LD_LIBRARY_PATH`
   (`JREUtils.java`, ~line 205).

The same code also unpacks LWJGL **3.4.1** (`lwjgl-3.4.1-natives/` is generated on
demand); keep both paths working.

**Warnings**

- **Never strip these assets** from the APK, and do not let ABI filters drop the
  architecture you ship. A missing `liblwjgl.so` is an immediate game crash.
- **Do not change the extraction logic without a fresh-install test.** The version
  file can claim the natives are current while the folder is empty or corrupt
  (the "cache trap"). The current code guards this with a sentinel check on
  `liblwjgl.so` (existence + non-empty); if you modify extraction, preserve an
  equivalent check.
- To reproduce a fresh install: clear app data (or uninstall) before testing.
  Bumping the `components/lwjgl3/<version>/version` asset forces re-extraction.
- `unpackLwjglNatives()` piggybacks on the version file of the
  `components/lwjgl3/<version>` component, so a corrupted component version file
  can also trigger (or suppress) re-extraction. Keep the two in sync.

---

## 4. The Renderer Pipeline

1. **Selection** — The active profile's `MinecraftProfile.pojavRendererName` is
   resolved into `Tools.LOCAL_RENDERER`. Only renderers reported by
   `Tools.getCompatibleRenderers(context)` are selectable.
2. **Library load** — `JREUtils.loadGraphicsLibrary(activity)` maps the id to a
   native library and `dlopen`s it (directly and via `findInLdLibPath`):

   | Renderer id | Library |
   |---|---|
   | `opengles2`, `opengles2_5`, `opengles3` | `libgl4es_115.so` |
   | `opengles3_KW` | `libng_gl4es.so` (Krypton Wrapper) |
   | `opengles3_ltw` | `libltw.so` (built from `third_party/LTW`) |
   | `opengles_mobileglues` | `libmobileglues.so` |
   | `opengles3_desktopgl_zink*` | `libglxshim.so` |
   | `vulkan_zink` | `libOSMesa.so` |
   | `gallium_freedreno` / `gallium_panfrost` | `libOSMesa_8.so` / `libOSMesa_2300d.so` |
   | *unknown / unset* | `libng_gl4es.so` |

   If the chosen library fails, the launcher switches `LOCAL_RENDERER` to
   `opengles3_KW` and retries. If that fallback also fails to load, the launch is
   aborted through `RendererSafety.handleNativeFailure(...)` instead of continuing
   with a broken renderer.
3. **Monitoring** — `RendererSafety` increments a per-profile/per-renderer
   counter **before** the JVM starts (`Tools.launchMinecraft` → `recordLaunchAttempt`,
   `commit()`), so native-only crashes count. After two strikes,
   `MainActivity.runCraft(...)` prompts the player. "Yes" writes the safe renderer
   to the profile and restarts the launch with it; "No" keeps the renderer and
   clears the streak. A clean JVM exit (`exitCode == 0`) or a manual renderer
   change (`resetAllForProfile`) clears the streak.
4. **Native failures** — `JREUtils` catches throwables around
   `VMLauncher.launchJVM(...)`; `MinecraftGLSurface.realStart(...)` catches
   around `JREUtils.setupBridgeWindow(surface)`. Both route to
   `RendererSafety.handleNativeFailure(...)`, which switches the profile and asks
   the player to reopen the game.
5. **Backend binaries** — MobileGlues and ANGLE ship as prebuilts in
   `app_pojavlauncher/src/main/jniLibs/<abi>/` (`libmobileglues.so`,
   `libEGL_angle.so`, `libGLESv2_angle.so`). Other renderer libraries come from the
   native build (`libltw.so` from the LTW submodule) or the bundled native
   sources. Do not assume an ARM64 device can run every renderer; capability
   filtering is intentional.
6. **Native EGL details** — `jni/egl_bridge.c` and `jni/ctxbridges/gl_bridge.c`
   read `LIBGL_ES`, `AMETHYST_RENDERER`, `FORCE_VSYNC`, and `VULKAN_PTR`. These are
   null-checked; when `LIBGL_ES >= 3`, the bridge also requests
   `EGL_OPENGL_ES3_BIT_KHR`.

---

## 5. Process Architecture & IPC

The manifest splits the app into four processes:

| Process | Entry point | Purpose |
|---|---|---|
| `:launcher` | default application process, `LauncherActivity` | Home, profiles, settings, sync, downloads |
| `:game` | `MainActivity`, `GameService` | JVM, Minecraft, GL surface, in-game UI |
| `:crash` | `FatalErrorActivity` | Crash report UI even if `:game` died |
| `:gui_installer` | `JavaGUILauncherActivity` | Forge/NeoForge installer GUIs |

**IPC gotcha:** `SharedPreferences` are cached per process. A write in `:game`
may not be visible in `:launcher` immediately (and vice versa). Use the existing
bridges instead of writing prefs from both sides:

- `prefs/CrossProcessState.java` — cross-process state file/flags.
- `prefs/SharedSettings.java` — the mirrored settings layer.

Also keep `:game` work off the main thread; ANR behaviour there kills the game
session, not just the launcher UI.

---

## 6. CI and Release Signing

Workflow: `.github/workflows/build.yml`.

- **Triggers:** pushes to `main`, `master`, `develop`; pull requests; manual dispatch.
- **Toolchain:** JDK 17 (Temurin), Android SDK 34 / build-tools 34.0.0,
  NDK `27.3.13750724` + `28.2.13676358`, CMake 3.22.1.
- **Debug build:** `./gradlew :app_pojavlauncher:assembleDebug -PkeepX86=true`.
- **Release build:** `./gradlew :app_pojavlauncher:assembleRelease -PkeepX86=true`
  (scoped to the app module so unrelated test modules cannot fail the release job).
- **Artifact:** `ZeroLauncher-APKs`, containing both
  `app_pojavlauncher/build/outputs/apk/debug/*.apk` and
  `.../release/*.apk`.

**Signing** is configured in `app_pojavlauncher/build.gradle`
(`signingConfigs.release`) and applied only when the keystore file exists and all
credentials are present.

Required GitHub Secrets:

| Secret | Purpose |
|---|---|
| `KEYSTORE_BASE64` | Base64 of the release keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias |
| `KEY_PASSWORD` | Key password |

The workflow decodes the keystore into
`app_pojavlauncher/zero-release.keystore` (`tr -d '\r\n' | base64 --decode`, then a
non-empty check) and exports `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
and `KEY_PASSWORD` to the release step. Without secrets the build still succeeds
but produces an unsigned release APK; with secrets it produces a signed
`ZeroLauncher-<version>-release.apk`.

Release builds use `minifyEnabled true`. Any new reflection/JS/native entry point
must be added to `app_pojavlauncher/proguard-rules.pro`, or it will break only in
release builds.

---

## 7. Adding New Mods / Agents

A **mod** goes into the instance's `mods/` directory. A **JVM agent** (like e4mc)
is injected at launch and must be wired into `JREUtils`.

1. Add the JAR under the assets tree:
   `app_pojavlauncher/src/main/assets/components/<agent-name>/<Agent>.jar`.
2. In `utils/JREUtils.java`, inside the JVM argument assembly (the e4mc block
   around line 582 is the reference):
   - Copy the asset to a stable path with
     `Tools.copyAssetFile(activity, "components/<agent-name>/<Agent>.jar", Tools.DIR_DATA, "<agent>.jar", true)`.
   - Verify the file exists, then add
     `userArgs.add("-javaagent:" + jar.getAbsolutePath());`.
   - Wrap the whole block in `try/catch (Throwable)` and make failure non-fatal:
     log it and continue launching.
3. If the agent is optional per profile, add a boolean to
   `value/launcherprofiles/MinecraftProfile.java` (see `enableE4mc`) and a toggle
   in `fragments/ProfileEditorFragment.java`. Gate the injection on that field.
4. Keep ordering in mind: agents are added before the game main class/JVM args;
   `authlib-injector` and the always-on `methods_injector_agent.jar` already
   follow this pattern.
5. Test on a **fresh install** (asset copying often happens only when the target
   file is missing) and in a **minified release build** (agent classes may need
   ProGuard keep rules).

---

## Quick Gotcha Checklist

- Java 8 source/target: do not use newer language APIs in app code.
- `:game` runs `MainActivity`; never block its main thread.
- Do not rename `native` methods or `@Keep` classes.
- Do not remove `assets/components/lwjgl-3.3.3-natives/` or skip its architecture.
- Renderer changes must respect `getCompatibleRenderers(...)`.
- Cross-process prefs need `CrossProcessState` / `SharedSettings`.
- Anything reflective must be validated with `assembleRelease`, not just debug.
