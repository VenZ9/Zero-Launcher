<div align="center">

# Zero Launcher X

### Premium Minecraft: Java Edition for Android

**Obsidian surfaces. Electric Violet accents. A precision-built launcher for serious mobile play.**

<br>

[![Android](https://img.shields.io/badge/Android-5.0%2B-7C3AED?style=for-the-badge&logo=android&logoColor=white)](https://github.com/VenZ9/Zero-Launcher)
[![License](https://img.shields.io/badge/License-GPL--3.0-27272A?style=for-the-badge)](LICENSE)
[![Build](https://img.shields.io/github/actions/workflow/status/VenZ9/Zero-Launcher/build.yml?style=for-the-badge&color=7C3AED&label=CI%20Build)](https://github.com/VenZ9/Zero-Launcher/actions)

</div>

---

## Overview

**Zero Launcher X** (`com.zerolauncher.x`) runs **Minecraft: Java Edition** on Android phones, tablets, and handhelds. It pairs a native ARM64 runtime with selectable graphics translation backends and a hardware-aware JVM tuner, wrapped in a dark **Obsidian / Electric Violet** interface built for touch.

Zero Launcher X is an independent open-source project. It is not affiliated with Mojang Studios or Microsoft. A valid Minecraft: Java Edition account is required to join online servers.

---

## Features

### Smart JVM Tuning
The launcher inspects the device's CPU cores, RAM, and thermal profile and derives a safe launch policy: heap sizing, garbage-collector selection, JIT code-cache limits, `ActiveProcessorCount`, and optional thermal/ADPF hints. Explicit user or profile JVM arguments always win.

### Renderer Safe Mode
Every renderer choice is tracked per profile. If Minecraft fails twice in a row with the same renderer, Zero Launcher X offers a one-tap switch to a compatible fallback (`opengles2` → `opengles3_KW` → `opengles3_ltw` → `opengles_mobileglues`). Native EGL/JVM bootstrap failures are caught before they can hard-crash the process, the profile is updated automatically, and the player is told to reopen the game. The crash streak clears on a clean exit or a deliberate renderer change.

### Discord Rich Presence
Show off your game status with dynamic Rich Presence, including the Minecraft version, playtime timer, and community links.

### Premium UI
A completely redesigned Obsidian and Electric Violet interface, including a dedicated Skin Studio.

### e4mc LAN Hosting
Enable **e4mc** per profile to host a Minecraft LAN world without port forwarding or router setup. The bundled e4mc agent is copied into the launcher data directory and injected at launch with `-javaagent`. Injection failures are non-fatal — the game still launches normally.

### ARM64 Optimization
- **MobileGlues** — OpenGL 4.x translation for modern Minecraft and Sodium/Iris modpacks.
- **ANGLE** — bundled EGL/GLES pairs used by the MobileGlues path on supported devices.
- **LTW** — lightweight OpenGL ES 3.x compatibility layer for broad GPU coverage.
- **Zink / GL4ES / Krypton Wrapper** — additional fallback paths for older devices and classic versions.

### Zero Profiles & Zero Sync
- **Zero Profiles** — portable instance snapshots, revisions, safe restore, and `.zprofile` export/import with account secrets excluded.
- **Zero Sync** — encrypted, offline LAN transfer of profiles, controls, configs, and resource packs between devices. No cloud account required.

---

## Installation

1. Download the latest signed APK from **[GitHub Releases](https://github.com/VenZ9/Zero-Launcher/releases)**.
2. Allow installation from your browser or file manager when prompted.
3. Open Zero Launcher X, sign in with Microsoft (or add a local/ Ely.by account), create an instance, and press **Play**.

**Requirements:** Android 5.0 (API 21) or newer. ARM64 devices are recommended for the MobileGlues/ANGLE path.

---

## Building from Source

**Toolchain**

| Requirement | Version |
|---|---|
| JDK | 17 |
| Android SDK | API 34 (`build-tools 34.0.0`) |
| Android NDK | `27.3.13750724` |
| CMake | `3.22.1` |
| Gradle | 8.13 (wrapper included) |

```bash
git clone --recursive https://github.com/VenZ9/Zero-Launcher-X.git
cd Zero-Launcher-X

# Debug APK
./gradlew :app_pojavlauncher:assembleDebug

# Release APK (arm64-v8a + armeabi-v7a by default; add -PkeepX86=true for x86/x86_64)
./gradlew :app_pojavlauncher:assembleRelease
```

**LWJGL natives are bundled in the repository** at
`app_pojavlauncher/src/main/assets/components/lwjgl-3.3.3-natives/`, so no separate download or extraction step is needed.

Release signing is optional for local builds. Set `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` to sign with your own keystore; CI does the same from GitHub Secrets.

The GitHub Actions workflow (`.github/workflows/build.yml`) builds **only a signed release APK**, runs R8/ProGuard minification, and uploads it as the `ZeroLauncherX-Release` artifact.

---

## License

Zero Launcher X is released under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

Built on the work of the open-source community, including **PojavLauncher**, **Amethyst**, and **CS Launcher Plus**. Renderer binaries retain their upstream licenses and notices.
