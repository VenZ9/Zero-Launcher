# ZERO LAUNCHER — PHASE 1 REPOSITORY AUDIT & ARCHITECTURE ANALYSIS

**Repository:** `https://github.com/VenZ9/Zero-Launcher`  
**Local Checkout:** `/data/data/com.termux/files/home/Zero-Launcher` (`HEAD` `f6ba426`, working tree clean prior to this report)  
**Scope:** Strictly read-only inspection and baseline build/test diagnostics. No source code, UI, Gradle configuration, or branding was altered in Phase 1.

---

## 1. Executive Summary of the Architecture

`Zero-Launcher` is currently a rebranded downstream fork of **CS Launcher Plus** (derived from **PojavLauncher** and **Amethyst**), implemented as an **8-module Gradle 8.13 project** targeting Android (`compileSdk 34`, `minSdk 21`, `targetSdk 34`) using **pure Java 8** (`sourceCompatibility` / `targetCompatibility = 1.8`, **zero Kotlin files**).

### Key Architectural Pillars
- **Multi-Module Build ([settings.gradle](settings.gradle), [build.gradle](build.gradle), [app_pojavlauncher/build.gradle](app_pojavlauncher/build.gradle)):**
  - Android application module `:app_pojavlauncher` (`namespace 'net.kdt.pojavlaunch'`, `applicationId "com.cslaucher.plus"`, `versionCode 10010000`, `semVer = "3.1.0"`, AGP `8.7.2`, Google Services plugin `4.4.2`, `ndkVersion "27.3.13750724"` with `ndkBuild` via [Android.mk](app_pojavlauncher/src/main/jni/Android.mk)).
  - Seven pure-Java 8 helper/agent subprojects compiled into `app_pojavlauncher/src/main/assets/components/`: `:jre_lwjgl3glfw`, `:jre_lwjgl3glfw:lwjgl-3.3.3`, `:jre_lwjgl3glfw:lwjgl-3.4.1`, `:jre_lwjgl3glfw:lwjgl-3.4.2`, `:arc_dns_injector`, `:methods_injector_agent` (`asm:9.9` + Shadow `9.2.2`), and `:forge_installer` (`org.json:json:20230618`).
- **UI Framework:** **100% Android XML layouts** (`178` files in `layout/` and `layout-land/`) with `Material3` (`Theme.Material3.Dark.NoActionBar`), `ConstraintLayout`, `RecyclerView`, `ViewPager2`, `DrawerLayout`, custom Canvas/OpenGL views, and `findViewById`. **Zero Jetpack Compose, ViewBinding, or DataBinding.**
- **4-Process Runtime Split ([AndroidManifest.xml](app_pojavlauncher/src/main/AndroidManifest.xml)):**
  - `:launcher` (default): [PojavApplication](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/PojavApplication.java), launcher UI, auth, mod browsers, and [ProgressService](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/services/ProgressService.java).
  - `:game`: [MainActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java) and [GameService](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/services/GameService.java) hosting the JVM and OpenGL/Vulkan render surface.
  - `:gui_installer`: [JavaGUILauncherActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/JavaGUILauncherActivity.java) running Swing modloader installers via Caciocavallo AWT.
  - `:crash`: [FatalErrorActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/FatalErrorActivity.java).
- **Persistence & Background Work:**
  - **Zero Room or SQLite databases** in app code (only Firebase RTDB SDK disk persistence enabled in `FirebaseSyncManager`).
  - **22+ `MODE_PRIVATE` `SharedPreferences` stores** led by `"cslauncher_settings"`, plus a `FileLock`-synchronized JSON bridge (`cs_shared_state.json` via [CrossProcessState](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/prefs/CrossProcessState.java)) shared safely between `:launcher` and `:game`.
  - **Zero `WorkManager`, `AsyncTask`, or `OkHttp`**: concurrency relies on `ThreadPoolExecutor` (`PojavApplication.sExecutorService` and subsystem pools), `HandlerThread`s, `HttpURLConnection`, and foreground services.
- **Clean-Checkout & Baseline Gaps:**
  - `app_pojavlauncher/google-services.json` is missing while `com.google.gms.google-services` is applied unconditionally; `.gitmodules` lists 4 submodules (`MobileGlues`, `SDL`, `sdl2-compat`, `fs-manager-udroid`) with no gitlinks in the index; `jniLibs/arm64-v8a/`, most renderer `.so`s, `libopenal.so`, LWJGL native bundles, bundled JRE `.tar.xz` archives, and `libs/ltw-release.aar` are absent; **0 unit or instrumented tests** exist; and `.github/` CI workflows were deleted prior to `HEAD`.
  - **No Rust engine (`Horizon`) exists in-tree**, despite claims in [README.md](README.md).

### Gradle Dependencies Summary ([app_pojavlauncher/build.gradle](app_pojavlauncher/build.gradle))
- **AndroidX & UI:** `material:1.12.0`, `constraintlayout:2.1.4`, `core:1.13.1`, `drawerlayout:1.2.0`, `viewpager2:1.1.0-beta01`, `palette:1.0.0`, `preference:1.2.0` *(unused by `LauncherPreferenceFragment`)*, `portrait-sdp`, `portrait-ssp`, `ExtendedView:1.0.0`, `checkerboarddrawable:1.0.2`, `android-gif-drawable:1.2.28`, `androidsvg-aar:1.4`.
- **Firebase:** `firebase-bom:32.8.1` (`firebase-database`, `firebase-messaging`).
- **Utilities, Native & Input:** `gson:2.10.1`, `commons-io:2.14.0`, `commons-compress:1.24.0`, `commons-codec:1.15`, `exp4j:0.4.8`, `jdom2:2.0.6.1`, `xz:1.8`, `htmlcleaner:2.6.1`, `javax.annotation-api:1.3.2`, `android_gamepad_remapper:2.0.3`, `virtual-joystick-android:1.14`, `bytehook:1.0.9` (via `prefab`), `touchcontroller:proxy-client-android:0.0.4`, `jna:5.13.0@aar`.

---

## 2. Screen and Navigation Inventory

### 2.1 Activities (`15` Manifest-Declared + `2` Non-Manifest Subclasses)
Checked against [AndroidManifest.xml](app_pojavlauncher/src/main/AndroidManifest.xml):

| Activity | Process | Role / Launch Flags & Theme |
|---|---|---|
| [TestStorageActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/TestStorageActivity.java) | `:launcher` | `MAIN` / `LAUNCHER` entry point; checks legacy storage permission (`maxSdkVersion 28`) and routes to launcher or missing-storage screen |
| [MissingStorageActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MissingStorageActivity.java) | `:launcher` | Terminal prompt when game storage is unreachable |
| [LauncherActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java) | `:launcher` | Main launcher host (`adjustPan`); hosts `R.id.container_fragment`, left dock (`include_lh_dock.xml`), launch overlay (`screen_opening_game.xml`), and `welcome_back_overlay` |
| [RuntimeSetupActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/multirt/RuntimeSetupActivity.java) | `:launcher` | First-run / manual JRE download and extraction screen |
| [ServerHubActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/servers/ServerHubActivity.java) | `:launcher` | Featured/custom server hub with live ping and quick-play launch |
| [ShortcutActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/shortcuts/ShortcutActivity.java) | `:launcher` | Pinned home-screen shortcut trampoline (`ShortcutTrampolineTheme`, `noHistory`) |
| [MainActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java) | `:game` | Full-screen Minecraft runtime (`singleTop`); owns `MinecraftGLSurface`, `Touchpad`, `TouchCharInput`, drawer menu, and side quick-settings |
| [JavaGUILauncherActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/JavaGUILauncherActivity.java) | `:gui_installer` | AWT/Swing installer window host (`AWTCanvasView`, `AWTInputBridge`) |
| [CustomControlsActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/CustomControlsActivity.java) | `:launcher` | On-screen button, joystick, drawer, FPS readout, and command-macro HUD editor |
| [ImportControlActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/ImportControlActivity.java) | `:launcher` | `exported="true"`, `singleInstance`; handles `VIEW`/`SEND` `.json` control layout imports |
| [ProfileLogActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/ProfileLogActivity.java) | `:launcher` | Live/saved per-profile log viewer with mclogs upload |
| [CrashActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/CrashActivity.java) | `:launcher` | Game crash viewer paired with `CrashAnalyzer` |
| [FatalErrorActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/FatalErrorActivity.java) | `:crash` | Uncaught launcher crash dialog (`Theme.Material3.Dark.Dialog`) |
| [ShowErrorActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/ShowErrorActivity.java) | `:launcher` | Modal error dialog activity |
| [ExitActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/ExitActivity.java) | `:launcher` | Non-zero JVM exit dialog |
| *(Non-manifest)* [BaseActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/BaseActivity.java) | — | Abstract shared base activity (`LocaleUtils`, notch/immersive setup) |
| *(Non-manifest)* [SDLActivity](app_pojavlauncher/src/main/java/org/libsdl/app/SDLActivity.java) | — | Upstream SDL host class (unused in manifest; native `.so`s absent) |

**Other Manifest Components:** `PojavApplication`, `FolderProvider` (`DocumentsProvider`), `androidx.core.content.FileProvider` (`res/xml/file_paths.xml`; duplicate `res/xml/provider.xml` also present), `ShortcutPinReceiver` (`net.kdt.pojavlaunch.action.SHORTCUT_PINNED`), `ProgressService`, `GameService`, `CsFirebaseMessagingService`, and `<queries>` for `net.kdt.pojavlaunch.ffmpeg`.

### 2.2 Navigation Pattern & Fragments (`49` Fragment Classes + `6` `DialogFragment`s)
There is **no Jetpack Navigation component**. `LauncherActivity` routes via `ExtraCore` event listeners (`ExtraConstants`) and `FragmentTransaction` replacements inside `R.id.container_fragment` rooted at `LauncherHomeFragment` (`"ROOT"`), flanked by a persistent left dock (`include_lh_dock.xml`: Home, Cursor, Controls → `CustomControlsActivity`, About, Settings). Legacy Pojav two-pane `MainMenuFragment` and `RightPaneHomeFragment` are bypassed, though several fragments still check `instanceof MainMenuFragment`.

- **Home & Legacy Navigation (`3`):** `LauncherHomeFragment` (active root), `MainMenuFragment` *(legacy)*, `RightPaneHomeFragment` *(legacy)*.
- **Authentication (`5`):** `SelectAuthFragment`, `MicrosoftLoginFragment`, `LocalLoginFragment`, `ElybyLoginFragment`, `ElybyBrowserFragment`.
- **Profiles & Instance Creation (`5`):** `ProfileTypeSelectFragment`, `ProfileEditorFragment`, `VersionCreateFragment`, `InstancePickerFragment`, `ModpackCreateFragment`.
- **Mod Loaders (`7`, incl. `1` abstract):** `FabriclikeInstallFragment` *(abstract)*, `FabricInstallFragment`, `QuiltInstallFragment`, `ForgeInstallFragment`, `NeoForgeInstallFragment`, `OptiFineInstallFragment`, `BTAInstallFragment`.
- **Mods, Resource/Shader Packs & Worlds (`13`, incl. `1` abstract + `DownloadTabAdapter`):** `ModVersionListFragment` *(abstract)*, `ManageModsFragment`, `ModInstallFragment`, `ModsSearchFragment`, `SearchModFragment`, `ModDetailFragment`, `ModVersionPickerFragment`, `ModCopyTargetFragment`, `DownloadListFragment`, `CurseForgeWorldsFragment`, `DatapackBrowserFragment`, `WorldManagerFragment`, `WorldDetailFragment` (+ `DownloadTabAdapter` `FragmentStateAdapter`).
- **CS Client (`5`):** `CsClientPickerFragment`, `CsClientVersionsFragment`, `CsClientInstallFragment`, `CsClientBuilderFragment`, `FastClientLoadingFragment`.
- **Customization, Utilities, Settings & Info (`11`):** `SkinLibraryOverviewFragment`, `SkinManagerFragment`, `CapeBrowserFragment`, `ShortcutManagerFragment`, `ShortcutIconPickerFragment`, `GamepadMapperFragment`, `CursorCustomizationFragment`, `LauncherPreferenceFragment` *(extends `Fragment`, not `PreferenceFragmentCompat`)*, `FileSelectorFragment`, `AboutFragment`, `InfrawirePartnerFragment`.
- **`DialogFragment`s (`6`):** `VersionPickerDialog`, `ModVersionSheet`, `CsClientPromoDialog`, `CreationTypeDialog`, `PlusWelcomeDialog`, `ResourceBrowserDialog` (in-game overlay browser).
- **Other Dialogs & Side Sheets:** `CapePreviewDialog` (`Dialog`), `SideDialogView` hierarchy (`QuickSettingSideDialog`, `EditControlSideDialog`, `ColorSelector`), and custom dialog/sheet wrappers (`CsConfirmDialog`, `CsPickerSheet`, `VersionSelectorDialog`, `ServerPlayDialog`, `CsHistorySheet`, `MultiRTConfigDialog`, `McAtlasPickerDialog`, `LifecycleAwareAlertDialog`).

### 2.3 Themes, Styles, Resources & Assets
- **Themes & Colors ([styles.xml](app_pojavlauncher/src/main/res/values/styles.xml)):** Obsidian/platinum `AppTheme` (`#0B0B0E` bg, `#FFFFFF`/`#D0D0D0` accents), `CsAlertDialog`, `AppWindowAnimations`, `SettingsFullScreenTheme`, `ShortcutTrampolineTheme`, plus `styles_cs.xml`, `styles_aura.xml`, `styles_pe4.xml`, `infrawire.xml`, `plus_welcome.xml`, `colors.xml`, `colors_cs.xml`, `csp_aura.xml`, and `ic_launcher_background.xml` (`#FFFFFF`). `LauncherActivity.java:682-683` forces `R.style.AppTheme` and clears `launcher_theme` / `enable_bg_gradient` prefs, disabling `ThemeManager` presets (`MidnightBlue`, `ForestGreen`, `Crimson`, `Amethyst`, `Arctic`, `.Gradient`).
- **Custom Views:** `CsBlockLogoView`, `SkinGLRenderer`, `SkinHead3DRenderer`, `PremiumPlayButtonView`, `RuntimeRingView`, `ControlButton`, `PulseOrbitView`, `ShimmerOverlay`, `LoadingDots`, `BootLogOverlay`, `LaunchStageView`, `MinecraftGLSurface`, `Touchpad`, `TouchCharInput`, `DrawerPullButton`, `HotbarView`, `LoggerView`, `AWTCanvasView`, `mcAccountSpinner`.
- **Resources & Localization:** `1,275` files in `drawable*`; `res/font/{minecraftia.ttf, noto_sans_bold.ttf}`; `res/raw/cs_default_profile_bg.gif`; `53` `values*` dirs (`values`, `values-land`, `values-h420dp`, `50` locale dirs — out of sync with `39` entries in `assets/language_list.txt`); `137` `HardcodedText` usages in XML layouts.
- **Bundled Assets (`app_pojavlauncher/src/main/assets/`):** `about_en.txt`, `amethyst.png`, `default.json`, `language_list.txt`, `launcher_profiles.json` (`1.21.11`), `options.txt`, `resolv.conf`, `font/LICENSE_OFL.txt`, `licenses/ANGLE_LICENSE`, and `components/{arc_dns_injector, authlib-injector, caciocavallo, caciocavallo17, cs_client, forge_installer, lwjgl3/{3.3.3,3.4.1,3.4.2}, methods_injector_agent, security}`.

---

## 3. Java & Native/Rust Engine Integration Map

### 3.1 Rust Engine Status (Verified Absent)
- **Zero Rust code exists in this repository:** file scans across the entire repository found zero `Cargo.toml`, zero `.rs` files, zero `CMakeLists.txt`, and zero Rust/`.hmod`/Horizon runtime references in Java or JNI.
- [README.md](README.md) documents "CS Rust Edition / CS Engine (Horizon)" as a separate external repo (`https://github.com/craftstudioteam/cs-rust-edition-`).

### 3.2 Java Engine Launch & Helper Modules
1. **Launch Sequence:** `LauncherActivity` runs [MinecraftDownloader](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/tasks/MinecraftDownloader.java) & [NewJREUtil](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/NewJREUtil.java) → launches [MainActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java) (`:game`) and kills `:launcher` → `MainActivity` binds `GameService`, creates [MinecraftGLSurface](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MinecraftGLSurface.java) (`SurfaceView` if `PREF_USE_ALTERNATE_SURFACE && !"opengles3_desktopgl_zink_kopper"`, else `TextureView`), registers `ANativeWindow` via `JREUtils.setupBridgeWindow(surface)`, and spawns `"JVM Main thread"` → `MainActivity.runCraft()` → [Tools.launchMinecraft](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/Tools.java) → [JREUtils.launchJavaVM](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java) (`dlopen`s renderer & JRE `.so`s, sets env vars, `chdir`) → [VMLauncher.launchJVM](app_pojavlauncher/src/main/java/com/oracle/dalvik/VMLauncher.java) → `libjli.so:JLI_Launch` ([jre_launcher.c](app_pojavlauncher/src/main/jni/jre_launcher.c)).
2. **AWT Swing Installer Flow ([JavaGUILauncherActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/JavaGUILauncherActivity.java)):** Renders Swing via `AWTCanvasView` (`720x600` polling `JREUtils.renderAWTScreenFrame()`) + `AWTInputBridge`, Caciocavallo bootclasspath/agent (`caciocavallo` / `caciocavallo17`), optional `pro-grade.jar` (`java_sandbox.policy`), and `forge_installer.jar`.
3. **Helper / Agent Subprojects:**
   - `:jre_lwjgl3glfw`: merges LWJGL `3.3.3`, `3.4.1`, `3.4.2` into `assets/components/lwjgl3/<ver>/` with Android `GLFW`, `CallbackBridge`, `GLCapabilities`, `PojavRendererInit`. *(Note: `3.4.2` is built into assets, but `Tools` and `AsyncAssetManager` only select `3.3.3` or `3.4.1`.)*
   - `:methods_injector_agent`: always loaded via `-javaagent`; runs `ALC10Injector`, `VeilImguiOverrideDisable`, and `ASM5OverrideInjector`. *(Legacy `lwjgl2_methods_injector.jar` also sits unused in assets.)*
   - `:arc_dns_injector`: loaded when `PREF_ARC_CAPES` is enabled (`=23.95.137.176`); binds `s.optifine.net` in `InetAddress` cache.
   - `:forge_installer`: AWT `WINDOW_EVENT_MASK` listener auto-clicking Forge/OptiFine GUI buttons + `ProfileFixer`.
   - `authlib-injector.jar` (prebuilt): injects Yggdrasil endpoints for Ely.by and offline `LocalYggdrasilServer`.
4. **JRE & LWJGL Native Assets Gap:** `NewJREUtil` defines `Internal-17/21/25` and `External-8/17/21/25` (downloading from `AngelAuraMC/angelauramc-openjdk-build`), while [AsyncAssetManager](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/tasks/AsyncAssetManager.java) expects `components/jre` and `components/lwjgl-{3.3.3,3.4.1}-natives/<abi>/`. **None** of those JRE tarballs or LWJGL native `.so` directories exist in-tree.

### 3.3 Native Libraries, Submodules & JNI Boundaries ([Android.mk](app_pojavlauncher/src/main/jni/Android.mk), [Application.mk](app_pojavlauncher/src/main/jni/Application.mk))
- **`.gitmodules` & Submodule State:** Declares 4 submodules (`MobileGlues`, `app_pojavlauncher/src/main/jni/SDL`, `app_pojavlauncher/src/main/jni/sdl2-compat`, `fs-manager-udroid`), **none** of which exist on disk or have `160000` gitlinks in the git index.
- **`Android.mk` Targets (`APP_ABI := armeabi-v7a arm64-v8a x86 x86_64`, Gradle default `abiFilters "arm64-v8a", "armeabi-v7a"`):**
  1. `libpojavexec.so`: core JVM launcher, `environ.c` (`POJAV_ENVIRON` ring buffer `EVENT_WINDOW_SIZE=8000` + `@CriticalNative`), `input_bridge_v3.c`, `egl_bridge.c`, `ctxbridges/*` (`gl_bridge.c`, `osm_bridge.c`, `egl_loader.c`, `osmesa_loader.c`, `swap_interval_no_egl.c`), `stdio_is.c` (stdout/stderr pipe redacting `"Session ID is"`), `jvm_hooks/*`, `driver_helper/nsbypass.c`, `bigcoreaffinity.c`.
  2. `libexithook.so`: ByteHook hooks for `exit`, `chmod`/`fchmod` (API < 29), `SDL_InitSubSystem`, and `atexit`.
  3. `liblinkerhook.so` (`driver_helper/hook.c`, `-z global`): Android linker namespace bridge for Turnip/Mesa.
  4. `libpojavexec_awt.so` (`awt_bridge.c`) & `libawt_xawt.so` (`awt_xawt/xawt_fake.c`) + fake `libawt_headless.so` deleted at `Android.mk:90`.
- **Prebuilt `jniLibs/` Reality:** Only `armeabi-v7a/` (`libmobileglues.so`, `libtwitchsdk.so`, `libunpack200.so`), `x86/` (`libmobileglues.so`, `libunpack200.so`), and `x86_64/` (`libmobileglues.so`, `libunpack200.so`) exist in-tree. **`jniLibs/arm64-v8a/` is completely absent**, and **none** of `libgl4es_115.so`, `libng_gl4es.so`, `libltw.so`, `libOSMesa*.so`, `libEGL_mesa.so`, `libglxshim.so`, `libvulkan_freedreno.so`, `libSDL2.so`, `libSDL3.so`, `libopenal.so`, or `libzstd-jni-1.5.7-6-dhcompat.so` are in-tree.

#### Key JNI Symbol Mappings
| Native Library | Java `native` Declarations | Native Counterparts |
|---|---|---|
| `libpojavexec.so` | `com.oracle.dalvik.VMLauncher.launchJVM` | `Java_com_oracle_dalvik_VMLauncher_launchJVM` (`jre_launcher.c:184`) |
| `libpojavexec.so` | `net.kdt.pojavlaunch.utils.JREUtils.{chdir,dlopen,setLdLibraryPath,setupBridgeWindow,releaseBridgeWindow,setupExitMethod}`, `Logger.{begin,appendToLog,setLogListener}`, `FpsCounter.{nativeGetFps,nativeGetTotalPresents}`, `Tools$SDL.initializeControllerSubsystems`, `CriticalNativeTest.testCriticalNative` | `Java_net_kdt_pojavlaunch_*` (`utils.c`, `egl_bridge.c`, `stdio_is.c`, `input_bridge_v3.c`) + `RegisterNatives` (`dvm_testCriticalNative`) |
| `libpojavexec.so` | `org.lwjgl.glfw.{CallbackBridge,GLFW}` (30+ input/cursor/clipboard/gamepad methods; note `CallbackBridge.nativeSendData` has no C counterpart), `PojavRendererInit.nativeInitGl4esInternals`, `VK.getVulkanDriverHandle` | `RegisterNatives` (`{critical,noncritical}_*`), `Java_org_lwjgl_*`, `JavaCritical_org_lwjgl_*` (`input_bridge_v3.c`, `gl_bridge.c`, `egl_bridge.c`) |
| `libpojavexec.so` | *(JVM hooks registered in `JNI_OnLoad`)* `UNIXProcess`/`ProcessImpl.forkAndExec`, `DynamicLinkLoader.ndlopen`, `SharedLibraryUtil.getLibraryPath` | `RegisterNatives` (`jni/jvm_hooks/*.c`) |
| `libexithook.so` | `net.kdt.pojavlaunch.utils.JREUtils.initializeHooks` | `Java_net_kdt_pojavlaunch_utils_JREUtils_initializeHooks` (`native_hooks/exit_hook.c:79`) |
| `libpojavexec_awt.so` & `libawt_xawt.so` | `JREUtils.renderAWTScreenFrame`, `AWTInputBridge.{nativeSendData,nativeClipboardReceived,nativeMoveWindow}`, Caciocavallo `CTCClipboard`/`CTCDesktopPeer`, `java.awt.*`/`sun.awt.*` | `jni/awt_bridge.c`, `jni/awt_xawt/xawt_fake.c` |
| *(Missing `.so`s)* | `org.libsdl.app.{SDLActivity (43), SDLControllerManager (10), HIDDeviceManager (8), SDLAudioManager (3), SDLInputConnection (2)}` | Uninitialized `SDL` (`libSDL3.so`) & `sdl2-compat` (`libSDL2.so`) submodules |

### 3.4 Renderer Matrix ([JREUtils](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java), [egl_bridge.c](app_pojavlauncher/src/main/jni/egl_bridge.c))
Renderers are selected per-profile (`MinecraftProfile.pojavRendererName`), not in global settings:

| Renderer ID | UI Label | Native Library | Bridge / Config | In-Tree Status |
|---|---|---|---|---|
| `opengles2` *(also `opengles2_5`, `opengles3`)* | Holy GL4ES (<1.21.4) | `libgl4es_115.so` | `gl_bridge`, `LIBGL_ES=2` | **Missing in-tree** |
| `opengles3_KW` | Krypton Wrapper | `libng_gl4es.so` | `gl_bridge`, `LIBGL_ES=2` (also `dlopen` fallback) | **Missing in-tree** |
| `opengles_mobileglues` | MobileGlues (1.17+) | `libmobileglues.so` | `gl_bridge`, `MobileGlues/config.json` | **`armeabi-v7a`/`x86`/`x86_64` only (NO `arm64-v8a`)** |
| `opengles3_ltw` | LTW (GLES 3, 1.17+) | `libltw.so` | `gl_bridge`, `LIBGL_ES=3` | **Missing in-tree** |
| `opengles3_desktopgl_zink_kopper` | Zink (Vulkan) | `libglxshim.so`, `libEGL_mesa.so`, `libOSMesa.so` | `gl_bridge` + Turnip (`nsbypass.c`), forced `TextureView` | **Missing in-tree** |
| `gallium_freedreno` / `gallium_panfrost` | Freedreno / Panfrost | `libOSMesa_8.so` / `libOSMesa_2300d.so` | `GALLIUM_DRIVER=freedreno\|panfrost` | **Missing in-tree + broken in `egl_bridge.c` / `osmesa_loader.c`** |
| `vulkan_zink` *(legacy)* / `opengles3_virgl` *(removed)* | — | `libOSMesa.so` / *(none)* | Migrated to Kopper / only dead `VTEST_SOCKET_NAME` refs | N/A |

---

## 4. Feature Inventory & Authentication Workflows

### 4.1 Authentication & Account Management
- **Microsoft OAuth (`MicrosoftLoginFragment` → [MicrosoftBackgroundLogin](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/authenticator/microsoft/MicrosoftBackgroundLogin.java)):**
  - Embedded `WebView` (`client_id=00000000402b5328`, redirect `ms-xal-00000000402b5328...`; **no device-code or external-browser flow**).
  - Pipeline: `login.live.com/oauth20_token.srf` → `user.auth.xboxlive.com/user/authenticate` (XBL) → `xsts.auth.xboxlive.com/xsts/authorize` (XSTS) → `api.minecraftservices.com/authentication/login_with_xbox` (hardcoded 24h `expiresAt`) → `entitlements/mcstore` & `minecraft/profile`. Auto-refreshes expired tokens in `mcAccountSpinner.performLogin()`.
- **Ely.by (`ElybyLoginFragment` + `ElybyBrowserFragment`):** POSTs credentials to `https://authserver.ely.by/auth/authenticate`; launches with `authlib-injector.jar=https://authserver.ely.by`. **No token refresh.**
- **Local / Offline (`LocalLoginFragment` + [OfflineYggdrasilServer](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/yggdrasil/OfflineYggdrasilServer.java)):** `[a-zA-Z0-9_]{3,16}`, deterministic UUID encoding Steve/Alex model parity (`LocalUuidUtils`). Launches `LocalYggdrasilServer` (ephemeral RSA-2048 HTTP server on `127.0.0.1`) + `authlib-injector.jar` to serve custom local skins/capes.
- **Persistence & Skins/Capes:** Accounts are saved as plaintext JSON at `DIR_DATA/accounts/<username>.json` (`PojavProfile` tracks active username in `SharedPreferences("pojav_profile")`). [SkinResolver](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/skins/SkinResolver.java), [MinecraftSkinUploader](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/skins/MinecraftSkinUploader.java), `SkinSlotStore`, and [CapeRepository](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/capes/CapeRepository.java) handle skins and capes.

### 4.2 Content, Loaders, Multiplayer, Data & Background Work
- **MC Versions & Downloads:** `piston-meta.mojang.com/mc/game/version_manifest_v2.json` (24h cache), optional BMCLAPI mirror (`DownloadMirror`), SHA-1 verified multi-threaded `MinecraftDownloader` (8–14 threads, 4 MB+ Range `.csdl` resume via `DownloadUtils`), isolated instances under `.minecraft/custom_instances/<name>/`.
- **Mod Loaders:** Fabric (`meta.fabricmc.net/v2`), Quilt (`meta.quiltmc.org/v3`), Forge (`maven.minecraftforge.net`), NeoForge (`maven.neoforged.net`), OptiFine (`optifine.net/downloads` scraper), BTA (`downloads.betterthanadventure.net`), and custom installer JAR probing (`JarProbe`).
- **Modrinth & CurseForge:** [ModrinthApi](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/modloaders/modpacks/api/ModrinthApi.java) (`api.modrinth.com/v2`: search, `.mrpack`, SHA-1 `ModUpdateChecker`) and [CurseforgeApi](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/modloaders/modpacks/api/CurseforgeApi.java) (`api.curseforge.com/v1`, `CURSEFORGE_API_KEY` / `curseforge_key.txt` fallback `"DUMMY"`). Includes in-game `ResourceBrowserDialog`, `ManageModsFragment`, `DatapackBrowserFragment`, `CurseForgeWorldsFragment`, and `WorldOps` (NBT scan/backup/import/export).
- **Multiplayer & Server Hub:** [ServerHubActivity](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/servers/ServerHubActivity.java), [FeaturedServers](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/servers/FeaturedServers.java), `ServerStore` (in `CrossProcessState`), `ServerListSync` (`servers.dat`), `ServerPinger` + `SrvResolver` (`1.1.1.1`/`8.8.8.8`/`9.9.9.9` DNS SRV), launching via `--quickPlayMultiplayer` / `--server`+`--port`.
- **Other Custom Subsystems:**
  - **CS Client (`csclient/`):** Isolated Fabric profile bundling core JAR + Fabric API (`P7dR8mSH`) + Modrinth mods *(currently broken due to V1/V2 asset mismatch)*.
  - **Firebase RTDB/FCM & Remote Config:** [FirebaseSyncManager](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/remote/FirebaseSyncManager.java) (`/announcements`, `/notifications`, `/settings`, `/update` + in-app APK updater), [CsFirebaseMessagingService](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/remote/CsFirebaseMessagingService.java), dormant `RemoteConfigManager` + [remote/config.json](remote/config.json).
  - **Custom Controls, Shortcuts & Performance:** `ChatCommandEngine` macros, `ControlFps`, `CursorManager`, `GamepadMapStore`, `TouchControllerUtils`, `ShortcutRegistry`, and `PerformanceEngine` (ADPF API 31+, thermal governor, G1GC tuning).
  - **Background Services & Storage:** `ProgressService` (`dataSync`), `GameService` (`specialUse`), `PojavApplication.sExecutorService` (`"CSL-Worker"`), `CrossProcessState` (`cs_shared_state.json`), and `22+` `SharedPreferences` files (`"cslauncher_settings"`, `"pojav_preferences_draft"`, `"pojav_profile"`, `"csl_*"`, `"cs_*"`, etc.). External `.minecraft` lives at `getExternalFilesDir(null)` on API 29+ (`Environment.getExternalStorageDirectory()/games/Amethyst` on API < 29).
- **README vs Code Discrepancy:** `README.md` advertises **CS Rust Edition (Horizon)**, **CS Friends**, **e4mc multiplayer relay**, **Built-in Voice Chat** (only `RECORD_AUDIO` permission & unused launcher helper exist), and **CSGE**, none of which exist in Java/JNI code. `FastClientHelper` is disabled in code.

---

## 5. Branding-Removal & Upstream Attribution Inventory

**Zero Launcher / VenZ9 references currently in-repo:** Only `git remote -v` (`https://github.com/VenZ9/Zero-Launcher.git`). Zero references in code, XML, resources, or docs.

### 5.1 CS Launcher / Craft Studio Branding (Rebrand Targets)
| Area | Exact Locations |
|---|---|
| **Gradle, App ID & Signing** | [settings.gradle](settings.gradle#L17) (`rootProject.name='CSLauncherV2'`), [app_pojavlauncher/build.gradle](app_pojavlauncher/build.gradle#L76-L145) (`applicationId "com.cslaucher.plus"`, `storageProviderAuthorities`, `shareProviderAuthority`, `app_name`/`app_short_name` `"CS Launcher Plus"`, committed `release.keystore` alias/password `"cslauncher"`/`"cslauncher2026"`). |
| **UI Layouts, Drawables & Strings** | [fragment_launcher_home.xml](app_pojavlauncher/src/main/res/layout/fragment_launcher_home.xml) (`cs_logo`, `"CS LAUNCHER PLUS"`, `ic_flag_india`, `"MADE IN INDIA"`), [view_logger.xml](app_pojavlauncher/src/main/res/layout/view_logger.xml) (`CsBlockLogoView`, `"CS LAUNCHER"`, `"PLUS  •  CRAFT STUDIO"`), [fragment_about.xml](app_pojavlauncher/src/main/res/layout/fragment_about.xml) (`CRAFT STUDIO`, `ROHIT_45`, `NOT DANGER`, `MINER_ADI`, `ENDER`, `cs_team_*.png`), `activity_basemain.xml`, `activity_crash.xml`, `fragment_local_login.xml`, `dialog_cs_client_promo.xml`, `dialog_creation_type.xml`, `fragment_cs_client_*.xml`, `res/raw/cs_default_profile_bg.gif`, `47` XML files across `43` `values*` dirs mentioning `"CS Launcher"` (`19` `values*` dirs define `app_name`), `strings.xml:585` (`cs_cli_ascii_logo`). |
| **Java, Services & Partner Content** | `Tools.APP_NAME` (`"CS LAUNCHER PLUS"` → `-Dnet.minecraft.clientmodname`), [CsLinks.java](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/CsLinks.java), `TouchControllerUtils` (`"CS Launcher"` socket), [FeaturedServers.java](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/servers/FeaturedServers.java#L67) (`play.indianpvp.fun:19015`), `AboutFragment`, `BootLogOverlay`, `CrashActivity`, `ProfileLogActivity`, `PojavApplication`, `FolderProvider`, `LoggerView`, `CsClient*`, `InfrawirePartner*` + `values/infrawire.xml`, `PlusWelcomeDialog`. |
| **Prefs, Remote Endpoints & Docs** | `"cslauncher_settings"` in `12` `.java` files (`LauncherPreferences`, `SettingsSaveManager`, `SharedSettings`, `SettingsMetaStore`, `FirebaseSyncManager`, `TutorialEngine`, `LocaleUtils`, `LauncherPreferenceFragment`, `MainActivity`, `PlusWelcomeDialog`, `ResourceBrowserDialog`, plus `CrossProcessState` Javadoc), `"cs_shortcuts"`, `"cslauncher_capes_meta"`, `"cs_runtime_stats"`, `"csl_*"`, `"cs_updater"`, `cs_shared_state.json`; [FirebaseSyncManager](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/remote/FirebaseSyncManager.java#L111) (`cs-launcher-v3-default-rtdb.asia-southeast1.firebasedatabase.app`); [RemoteConfigManager](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/launch/RemoteConfigManager.java#L40-L43) (`PAPA20000/CSL`); [README.md](README.md), [NOTICE](NOTICE), [dataremoval.md](dataremoval.md), [PHASE9_PLAN.md](PHASE9_PLAN.md), `PRIVACY_POLICY_*`, `GPLAY_PRIVACY_POLICY`, `remote/`. |

### 5.2 Upstream Licenses, Attribution & Coupled Identifiers (PRESERVE / HANDLE WITH CARE)
- **Legal & License Obligations (MUST PRESERVE):**
  - [LICENSE](LICENSE) (**GPLv3**) and [NOTICE](NOTICE) (Craft Studio copyright © 2026 `ROHIT_45` / Craft Studio Development Group + PojavLauncher Team / PojavLauncher Contributors attribution under **GPLv3**). Note: `README.md:171` erroneously claims **LGPL v3**, conflicting with `LICENSE`, `NOTICE`, and `strings.xml:338` (**GPLv3**). Zero Launcher must preserve GPLv3 licensing and upstream PojavLauncher + Craft Studio attributions alongside Zero Launcher's own copyright.
  - Third-party attributions & policies: `strings.xml:324-342` (`cs_about_pojav_*`, `cs_about_amethyst_*`, `cs_about_legal_text`), `assets/about_en.txt`, `assets/licenses/ANGLE_LICENSE`, `assets/font/LICENSE_OFL.txt`, `assets/components/security/java_sandbox.policy`, `drawable-nodpi/{pojav_logo.png,amethyst_logo.png}`, `assets/amethyst.png`.
- **JNI- & Engine-Coupled Namespaces (DO NOT BLINDLY RENAME):**
  - `namespace 'net.kdt.pojavlaunch'` and `net/kdt/pojavlaunch/` Java classes are coupled to `Java_net_kdt_pojavlaunch_*` `JNIEXPORT` symbols and `FindClass` calls in `src/main/jni/*.c` and `proguard-rules.pro`. Because `applicationId` is already separate from `namespace`, Zero Launcher can rebrand `applicationId` cleanly without breaking JNI.
  - Fixed JRE/LWJGL/SDL namespaces (`com.oracle.dalvik.VMLauncher`, `org.lwjgl.*`, `org.libsdl.app.*`, `net.java.openjdk.cacio.ctc.*`, `com.github.caciocavallosilano.cacio.ctc.*`, `java.awt.*`, `sun.awt.*`) and env keys (`AMETHYST_RENDERER`, `POJAV_ENVIRON`, `POJAV_NATIVEDIR`, `POJAVEXEC_EGL`, `POJAV_LOAD_TURNIP`) must stay aligned across Java, C, and `:jre_lwjgl3glfw`.
  - User-data compatibility keys: `Tools.DIR_GAME_HOME` (`games/Amethyst` on API < 29), `Tools.LAUNCHERPROFILES_RTPREFIX` (`"amethyst://"`), `ShortcutPinReceiver` (`net.kdt.pojavlaunch.action.SHORTCUT_PINNED`), `<queries> net.kdt.pojavlaunch.ffmpeg`.
- **Residual Upstream UI Text:** `29` `values*` dirs still contain `Pojav`/`PojavLauncher`, `values/strings.xml:531` (`"Pojav Modpack Installer"`), `fragment_version_picker.xml:74` (`ic_pojav_full`).

---

## 6. Technical Risks & Likely Regression Areas

### Critical (Build, Packaging & Core Launch Failures)
1. **Broken Clean-Checkout Android Build & Committed Signing Keystore ([app_pojavlauncher/build.gradle](app_pojavlauncher/build.gradle)):** Applies `com.google.gms.google-services` with **no `google-services.json`**; `release` buildType omits `shareProviderAuthority` `resValue` (breaking resource linking in release); `app_pojavlauncher/release.keystore` and fallback passwords (`cslauncher` / `cslauncher2026`) are committed in git.
2. **Broken `cs_client` Asset Naming & SHA-256 Verification:** [CsClientCatalog](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/csclient/CsClientCatalog.java#L40-L42), [manifest.json](app_pojavlauncher/src/main/assets/components/cs_client/manifest.json), and [SHA256SUMS.txt](app_pojavlauncher/src/main/assets/components/cs_client/SHA256SUMS.txt) expect `cs-client-V1+{1.21.11,26.1,26.2}.jar` (`feabbf0d...`, `a7547442...`, `8c1f9a45...`), whereas disk holds `cs-client-V2+*.jar` (`e06fe877...`, `eb9ea534...`, `b2d55771...`) → `MainActivity.runCraft()` and `CsClientManagedFiles` throw `RuntimeException("Unable to verify bundled CS Client")`.
3. **Missing Native Binaries & Uninitialized Submodules:** No `arm64-v8a` `.so`s in `jniLibs/`, no renderers except non-arm64 `libmobileglues.so`, no `libopenal.so`, no `libSDL2.so`/`libSDL3.so`, no `lwjgl-*-natives/`, no bundled JRE `.tar.xz` archives, no `libs/ltw-release.aar`, and 4 `.gitmodules` entries lack gitlinks.
4. **Build Mutating Git-Tracked Assets:** `mergeDebugAssets` / `mergeReleaseAssets` overwrite git-tracked JARs under `app_pojavlauncher/src/main/assets/components/`.

### High (Security & Data Integrity)
5. **Unverified In-App APK Self-Updater ([FirebaseSyncManager](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/remote/FirebaseSyncManager.java#L346-L455)):** Downloads APKs from Firebase RTDB `/update` (with user-editable `PREF_URL`) and invokes Android installer with **no SHA-256 or signing-certificate check**.
6. **OAuth / Session Token Exposure:** [MicrosoftBackgroundLogin](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/authenticator/microsoft/MicrosoftBackgroundLogin.java#L148-L270) logs raw OAuth codes, refresh tokens, and MSA/XBL/XSTS/MC access tokens via `Log.i(...)`; account JSONs store all tokens unencrypted.
7. **Zip Slip Vulnerabilities:** [ZipUtils](app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/ZipUtils.java#L47), `ModInstallFragment.java:982`, and `ModDownloadHelper.java:142` extract ZIP entries without `getCanonicalPath()` traversal validation (unlike `WorldOps.unzipWorld()`).
8. **Fail-Open Hash Checks:** `Tools.compareSHA1()` (`Tools.java:1515-1530`) returns `true` on `IOException` or `sourceSHA == null`; `NewJREUtil` downloads external JRE archives without checksum verification.

### Medium–High (Functional Bugs & Rebrand Hazards)
9. **Non-Owning Microsoft Account Bug (`MicrosoftBackgroundLogin.java:97-125`):** `!doesOwnGame` skips populating account fields on `acc = new MinecraftAccount()`, **but `acc.save()` at L120 still executes unconditionally** with `acc.username == null`, writing `accounts/null.json`.
10. **Broken `ServerHubActivity.launch()` (`ServerHubActivity.java:276-295`):** Starts `MainActivity` directly, skipping `LauncherActivity` asset/JRE checks, `EXTRA_ACCOUNT_NAME`, and `:launcher` cleanup.
11. **Broken China Mirror Setting:** `LauncherPreferenceFragment` (`L704,884`) saves `downloadSource="china"` while `DownloadMirror` (`L127`) checks `"bmclapi"`, falling back to Mojang URLs.
12. **Native Bridge & Mod Loader Bugs:**
    - `gallium_freedreno` / `gallium_panfrost` never initialize `br_init` in `egl_bridge.c:167-180` and `osmesa_loader.c:24` ignores `libOSMesa_8.so`/`libOSMesa_2300d.so`; `egl_bridge.c:161-180,213` lacks NULL checks on `getenv`.
    - `gl_bridge.c:119` sleeps `usleep(750000)` on surface swap; Kopper Zink breaks on `SurfaceView`.
    - `forge_installer`'s [ProfileFixer](forge_installer/src/main/java/git/artdeell/installer_agent/ProfileFixer.java#L25-L28) calls `minecraftProfiles.getJSONObject(profileName)` instead of `profilesArray`, leaving `oldProfile = null`.
    - `NeoForgeInstallFragment` (`L109-112`) runs without `forge_installer.jar`; `VersionCreateFragment.neoforgeToMcVersion()` (`L1085-1095`) and `ProfileDetection.MC_VERSION_PATTERN` mis-map `26.x` MC versions; `ManageModsFragment.onCheckUpdate()` passes `p.lastVersionId`/`p.type` to `ModUpdateChecker`; `CurseforgeApi.createInfo()` returns `null` for Quilt; `SkinAnalyzer.validate()` rejects HD skins despite scaling support.
13. **Rebranding & Migration Traps:** Renaming `"cslauncher_settings"` without migration drops settings; `LauncherActivity:682-683` wipes `ThemeManager` presets; `137` `HardcodedText` XML strings obstruct localization; `enable_audio`/`launcher_volume`/`use_opensles` prefs are dead UI controls; conflicting Discord invites (`3` distinct invites) and websites (`3` distinct URLs) plus `3.1.0` vs `1.6` vs `v1.0.0` version strings appear across Java, XML, and `README.md`.

---

## 7. Recommended Implementation Sequence for Phases 2–8

1. **Phase 2 — Build Baseline, Dependencies, CI & Secrets Hygiene:** Decouple/remove unconditional `google-services` requirement, remove committed `release.keystore` & hardcoded passwords, fix `release` `shareProviderAuthority`, establish reproducible native/submodule/asset provisioning (fixing `merge*Assets` tracked-file mutation), assign Zero Launcher `applicationId` while preserving `namespace 'net.kdt.pojavlaunch'`, and stand up GitHub Actions CI + initial `src/test` JUnit harness.
2. **Phase 3 — Security Hardening & Critical Bug Fixes:** Remove token logging & encrypt stored auth tokens, fix `!doesOwnGame` `null.json` save, remove or verify/sign the in-app APK updater, fix ZipSlip & `Tools.compareSHA1` fail-open behavior, resolve `cs_client` V1/V2 manifest/hash mismatch (or remove CS Client), and fix `DownloadMirror`, `ProfileFixer`, and `ServerHubActivity.launch()`.
3. **Phase 4 — Rebranding, Legal/Attribution & Storage Migration:** Migrate `"cslauncher_settings"` / `"cs_*"` / `"csl_*"` prefs and `cs_shared_state.json` safely, remove Craft Studio / Infrawire / `play.indianpvp.fun` / `PAPA20000/CSL` / `cs-launcher-v3` RTDB endpoints, align `README.md` with reality & GPLv3, and preserve `LICENSE` (GPLv3) and upstream PojavLauncher + Craft Studio attributions in `NOTICE` and About UI.
4. **Phase 5 — Zero Launcher Design System & Core UI Redesign:** Externalize all `137` hardcoded XML strings, sync `assets/language_list.txt` (`39` → `50` locales), restore or rebuild theming (`LauncherActivity` / `ThemeManager`), and implement Zero Launcher visual identity across icons, home, auth, settings, and about screens.
5. **Phase 6 — Engine, Renderer & Native Integration Stabilization:** Provision/build `arm64-v8a` renderers, `libopenal.so`, and LWJGL `3.4.2` natives; fix `egl_bridge.c` (`gallium_*` & null `getenv`) and `osmesa_loader.c`; wire or remove dead audio preferences.
6. **Phase 7 — Mod Loaders, Content & Multiplayer Polish:** Fix `ManageModsFragment` update checks, `26.x` NeoForge/profile detection, `NeoForgeInstallFragment` agent args, `CurseforgeApi` Quilt support, `SkinAnalyzer` HD validation, and clean CurseForge key configuration.
7. **Phase 8 — Automated Test Coverage & Release Readiness:** Add unit/integration tests for JSON/profile parsing, ZipSlip checks, auth/storage migration, and modloader version resolution, plus multi-ABI (`arm64-v8a`, `armeabi-v7a`) APK verification.

---

## 8. Build and Test Results

### 8.1 Host Environment Observed
- **OS/Arch:** `Linux localhost 4.19.157-perf+ #1 SMP PREEMPT aarch64 Android` (Termux)
- **JDK:** `openjdk version "17.0.21.1"` (`JAVA_HOME=/data/data/com.termux/files/usr/lib/jvm/java-17-openjdk/`)
- **Present:** `git`, `python3`, `curl`, `wget`, `make`, `clang`, `gcc`, system `gradle` (`9.9.3`)
- **Missing:** `ANDROID_HOME` and `ANDROID_SDK_ROOT` unset; `local.properties` absent; `adb`, `sdkmanager`, `ndk-build`, `cmake`, `ninja`, `cargo`, `rustc`, `aapt2` not found (`NOT FOUND`); `git submodule status` empty.

### 8.2 Verified Command Executions
| Command | Exit Code | Observed Result |
|---|---|---|
| `bash gradlew --version --no-daemon` | `0` | Gradle `8.13` wrapper initialized on JDK `17.0.21.1`. |
| `bash gradlew tasks --no-daemon` | `1` | Failed configuring `:app_pojavlauncher`: `SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local properties file...` (also logged `git describe --tags` failure → `v3.1.0`, CurseForge key `"DUMMY"`, ProGuard+debuggable warning). |
| `bash gradlew assembleDebug --no-daemon` | `1` | Failed identically on missing Android SDK location. |
| `bash gradlew testDebugUnitTest --no-daemon` | `1` | Failed identically on missing Android SDK location. |
| `bash gradlew :arc_dns_injector:test :forge_installer:test :methods_injector_agent:test --no-daemon` | `0` | `BUILD SUCCESSFUL` — `:compileJava` passed for all 3 subprojects; all 3 `:test` tasks reported `NO-SOURCE`. |
| `bash gradlew :jre_lwjgl3glfw:lwjgl-3.3.3:test :jre_lwjgl3glfw:lwjgl-3.4.1:test :jre_lwjgl3glfw:lwjgl-3.4.2:test --no-daemon` | `0` | `BUILD SUCCESSFUL` — `:compileJava` passed for all 3 LWJGL subprojects (with unchecked warnings); all 3 `:test` tasks reported `NO-SOURCE`. |
| `git -C /data/data/com.termux/files/home/Zero-Launcher status -s` | `0` | Clean working tree prior to writing `AUDIT_REPORT.md`. |

### 8.3 Verified vs Inferred / Unverified Boundary
- **Verified:** All 6 pure-Java subprojects compile cleanly under JDK 17 (`source/targetCompatibility = 1.8`); 0 unit or instrumented test sources exist anywhere in the repo; `:app_pojavlauncher` fails Gradle configuration on this Termux host because no Android SDK is installed.
- **Inferred / Unverified (requires Android SDK 34 + NDK `27.3.13750724`):** Even with an Android SDK present, `:app_pojavlauncher` compilation is expected to fail until `app_pojavlauncher/google-services.json` (or `google-services` plugin removal) is resolved and release builds define `shareProviderAuthority`. Native `.so` linking (`Android.mk`) and on-device APK runtime were not verified.
