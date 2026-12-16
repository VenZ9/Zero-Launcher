# ANGLE Bundling and Renderer Integration

Status: ANGLE 2.1.1 libraries are bundled for four Android ABIs. MobileGlues in-process borrowing is wired for ABIs where Zero also packages the MobileGlues backend (armeabi-v7a, x86, and x86_64). This checkout has no arm64-v8a `libmobileglues.so`, so ARM64 can load the bundled ANGLE libraries but cannot run the MobileGlues + ANGLE path. The MobileGlues companion app's Zero Launcher X discovery remains blocked by its package allowlist. LTW does not currently consume ANGLE through its upstream EGL-loading path; it must not be advertised as ANGLE-backed until a tested LTW integration is added.

## Zalith binary provenance

Zalith stores `libEGL_angle.so` and `libGLESv2_angle.so` under `ZalithLauncher/src/main/jniLibs/<abi>/`. Zero uses those same pairs from Zalith repository commit [`8f9afd894c118376177bb262527a55a68c01a32a`](https://github.com/ZalithLauncher/ZalithLauncher2/commit/8f9afd894c118376177bb262527a55a68c01a32a), signed by GitHub, with the upstream ANGLE BSD 3-Clause notice retained in `app_pojavlauncher/src/main/assets/licenses/ANGLE_LICENSE`.

The embedded ANGLE version is 2.1.1 for all pairs, but Zalith's ABI files do not all come from the same ANGLE source revision:

| ABI | ANGLE source revision in GLES binary | `libEGL_angle.so` Git blob | `libGLESv2_angle.so` Git blob |
| --- | --- | --- | --- |
| x86 | [`91deed6f2f38601a253c5fcec885f82db638f1a6`](https://github.com/google/angle/commit/91deed6f2f38601a253c5fcec885f82db638f1a6) | `adb619f01ea64aa5f3208228003e4144a2e25777` | `3707875c8aec991660633a418964cd36776ff960` |
| x86_64 | [`90a62123d7949d2db725eb4886466c386a2e1b75`](https://github.com/google/angle/commit/90a62123d7949d2db725eb4886466c386a2e1b75) | `4cc6da8e1c5c3ce99b19571bbb295cfa0a27991e` | `4afaa962de70e2227a9e9135a072b54f81d037c3` |
| arm64-v8a | [`2f91cb5f753e9cc3f8716041cc32f55d86bd23eb`](https://github.com/google/angle/commit/2f91cb5f753e9cc3f8716041cc32f55d86bd23eb) | `7e85a5dc6c6b6b16e88babc3f3f746317dbd8dcc` | `39c8a575ab1541da4f0e39f5f2dc1b0ee64a721f` |
| armeabi-v7a | [`90a62123d7949d2db725eb4886466c386a2e1b75`](https://github.com/google/angle/commit/90a62123d7949d2db725eb4886466c386a2e1b75) | `52204234276fe6d996ea5ad1d5612019c231d362` | `91d91188dc97216b19957cf34bc14006e0b0ad39` |

The Zalith repository commit binds the bytes to a reviewed source tree, and the embedded ANGLE strings tie each GLES library to an ANGLE source commit. However, the binary files were uploaded as prebuilt artifacts; the repository does not provide a reproducible build manifest or per-artifact upstream signature/checksum. The blob hashes above are Git object identities. Zero also records SHA-256 values in the CI verification step so accidental changes to the vendored files are detected. This is source and repository provenance, not a claim of a Google-produced binary release.

## ABI, Android API, dependencies, and packaging

ELF inspection confirmed the machine types match `x86`, `x86_64`, `arm64-v8a`, and `armeabi-v7a`. Each EGL/GLES pair reports ANGLE 2.1.1. Direct `DT_NEEDED` dependencies are Android system libraries only: EGL depends on `libdl.so` and `libc.so`; GLES depends on `libdl.so`, `libm.so`, `libnativewindow.so`, `liblog.so`, and `libc.so`. No extra ANGLE `.so` dependency was present in the binaries' dynamic sections. ANGLE obtains Vulkan dynamically from the Android system, so device Vulkan driver support still matters.

`libnativewindow.so` is an Android API 26 system library. Although Zero's manifest supports API 21, these binaries are only eligible to load on Android 8.0/API 26 and newer. On earlier Android versions, the MobileGlues ANGLE directory override is deliberately empty to prevent an incompatible load. Vulkan driver capabilities and ANGLE/MobileGlues behavior still vary by device and workload.

Zero's Gradle configuration already sets `jniLibs.useLegacyPackaging = true`; Android extracts packaged native libraries into `ApplicationInfo.nativeLibraryDir`. The app's default ABI filters package ARM libraries; `-PkeepX86=true` also enables x86 ABIs. The ANGLE libraries are included in the APK under the Android ABI directories and are addressed through `Tools.NATIVE_LIB_DIR` at runtime. The current MobileGlues backend files are present only for armeabi-v7a, x86, and x86_64; the missing arm64 backend is a separate packaging gap and is not filled with an unverified or mixed-version library.

## Runtime behavior found in Zalith and Zero

Zalith's native `egl_loader.c` selects `libEGL_angle.so` when `LIBGL_GLES` starts with `libGLESv2_angle.so`. Its MobileGlues renderer sets `LIBGL_ES=3` and `LIBGL_EGL=libmobileglues.so`, writes MobileGlues configuration, and sets `MG_DIR_PATH`. The game-process loader can resolve ANGLE's sonames from the launcher's native library directory. Zero uses the same EGL-loader selection and passes the native library directory as `MG_ANGLE_DIR` for MobileGlues on API 26+; older Android receives an empty override.

LTW is a separate OpenGL-core-to-GLES wrapper. Its upstream initialization code opens the literal system soname `libEGL.so` in its constructor. Zero's generic EGL bridge can select ANGLE by the `LIBGL_GLES` selector, but that alone does not redirect LTW's internal host EGL handle. Zalith's MobileGlues source does not configure LTW to use ANGLE, and its repository's ANGLE selection path is not proof of an LTW + ANGLE pairing. Therefore Zero does not claim that LTW is ANGLE-backed. A proper LTW integration needs a maintained LTW change to accept an explicit host EGL library (or equivalent supported API) and a runtime test of the combined LTW/ANGLE context. Do not change the LTW selection label or mark it active for ANGLE until that is implemented and tested.

The bundled ANGLE EGL entry point can be smoke-tested directly on x86_64, and the packaged x86_64 MobileGlues backend can be tested by loading its own EGL entry point with ANGLE enabled and confirming that the ANGLE libraries are mapped after context creation. The CI emulator does not verify the missing arm64 MobileGlues backend or physical-device Vulkan compatibility. Compilation alone does not verify either path.

## MobileGlues companion app visibility

The MobileGlues companion app currently scans a hard-coded launcher package list and needs a matching Android `<queries>` entry to see installed apps on Android 11+. It currently lists known FCL and Zalith package IDs but not Zero's `com.zerolauncher.app` or debug package `com.zerolauncher.app.debug`. Zero can expose readable ANGLE files through its `nativeLibraryDir`, but cannot make the separately installed companion app discover Zero without an upstream allowlist/visibility change (or a supported provider contract). This independent companion-app issue remains unresolved and must not be represented as solved by bundling.

## MobileGlues policy and known issues

The ANGLE toggle controls MobileGlues' policy; it does not guarantee that a compatible Vulkan driver or supported backend exists. MobileGlues can fall back to the system GLES driver. The bundled ANGLE 2.1.1 has a reported MobileGlues `glClear` crash on one Adreno 830 / Android 16 workload; disabling ANGLE avoids that report. Keep ANGLE optional and do not force it globally.

## References

- [Zalith ANGLE source directory and packaging configuration](https://github.com/ZalithLauncher/ZalithLauncher2/tree/main/ZalithLauncher/src/main/jniLibs)
- [Zalith native EGL selection](https://github.com/ZalithLauncher/ZalithLauncher2/blob/main/ZalithLauncher/src/main/jni/ctxbridges/egl_loader.c)
- [Zalith MobileGlues configuration](https://github.com/ZalithLauncher/ZalithLauncher2/blob/main/ZalithLauncher/src/main/java/com/movtery/zalithlauncher/game/renderer/renderers/MobileGluesRenderer.kt)
- [ANGLE upstream project and Android build instructions](https://github.com/google/angle) · [ANGLE BSD 3-Clause license](https://github.com/google/angle/blob/main/LICENSE)
- [Android NDK `libnativewindow` first supported API](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/main/libs/nativewindow/Android.bp)
- [LTW upstream source](https://github.com/PojavLauncherTeam/LTW)
- [MobileGlues ANGLE loader](https://github.com/MobileGL-Dev/MobileGlues/blob/main/MobileGlues-cpp/gles/loader.cpp)
- [MobileGlues companion app source allowlist](https://github.com/MobileGL-Dev/MobileGlues-plugin/blob/main/app/src/main/java/com/fcl/plugin/mobileglues/settings/AngleProvider.kt) and [package visibility declarations](https://github.com/MobileGL-Dev/MobileGlues-plugin/blob/main/app/src/main/AndroidManifest.xml)
- [Known ANGLE / Adreno 830 report](https://github.com/ZalithLauncher/ZalithLauncher2/issues/2211)
