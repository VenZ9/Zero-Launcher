<div align="center">

# Zero Launcher

**Next-generation Minecraft: Java Edition launcher for Android — Obsidian design, custom renderers, and advanced JVM/Mesa engine tuning.**

<br>

[![Android](https://img.shields.io/badge/Android-5.0%2B-7C3AED?style=for-the-badge&logo=android&logoColor=white)](https://github.com/VenZ9/Zero-Launcher)
[![License](https://img.shields.io/badge/License-GPL--3.0-27272A?style=for-the-badge)](LICENSE)
[![Build](https://img.shields.io/github/actions/workflow/status/VenZ9/Zero-Launcher/android-ci.yml?style=for-the-badge&color=7C3AED&label=CI%20Build)](https://github.com/VenZ9/Zero-Launcher/actions)

</div>

---

## Overview

**Zero Launcher** (`com.zerolauncher.app`) brings full **Minecraft: Java Edition** to Android phones and tablets in a purpose-built **Obsidian & Violet** interface powered by native ARM64 runtimes, selectable graphics translation backends, and real-time diagnostics.

> You need a valid Minecraft: Java Edition account to join online servers. Zero Launcher is an independent open-source project and is not affiliated with Mojang Studios or Microsoft.

---

## Key Features

### Multi-Renderer Graphics Pipeline
Switch video renderers globally from **Settings → Display / Video & Graphics** or per-instance from **Profile Studio** and **Home Manage**:
- **MobileGlues** — OpenGL 4.x translation built for Minecraft 1.17–1.21+ and Sodium/Iris modpacks
- **LTW (ANGLE)** — OpenGL ES 3.x compatibility layer for broad GPU support
- **Vulkan Zink (Mesa Kopper)** — Desktop OpenGL 4.6 over Vulkan with Turnip / Freedreno optimizations
- **Holy GL4ES** — Lightweight OpenGL ES 2/3 pipeline for classic 1.7–1.16 instances
- **Krypton Wrapper · Turnip/Freedreno · Panfrost** — Hardware-specific GPU paths where supported

### Zero Turbo Performance Engine
- **Garbage Collector Strategies:** Choose `Auto`, `G1 Low-Pause`, `G1 Throughput`, `Generational ZGC` (Java 17/21+), or `Parallel GC` with configurable `MaxGCPauseMillis` (`20–150 ms`).
- **Heap & JIT Controls:** `-XX:+AlwaysPreTouch`, G1 String Deduplication, customizable JIT `ReservedCodeCacheSize` (`128–256 MB`), and RAM head-room sizing.
- **Mesa / Zink Driver Knobs:** Direct switches for `mesa_glthread`, `MESA_NO_ERROR`, and selectable shader disk cache limits (`Auto / Off / 64M / 128M / 256M / 512M`).
- **ADPF & Thermal Governor:** Configurable refresh cadence hint (`60–144 Hz`) for Android 12+ `PerformanceHintManager` and selectable thermal protection thresholds.

### Instance Architect & Power Tools
- Direct creation flows for **Normal Version (Vanilla / Snapshots)**, **Fabric**, **Forge**, **NeoForge**, **Quilt**, and **Modpacks (`.mrpack` / `.zip` / CurseForge / Modrinth)**.
- **Visual `options.txt` Editor:** Adjust render distance, simulation distance, max FPS, FOV, fullbright brightness boost, clouds, VSync, and entity shadows visually before launching.
- **Instance Cloning, `.zip` Backup Export & 1-Tap Log/Cache Cleaner** directly inside **Profile Studio**.
- **Mod & Resource Browser:** Unified search across Modrinth and CurseForge with one-tap FPS optimization filter chips (`Sodium`, `Lithium`, `Iris`, `FerriteCore`).

### In-Game HUD & Control Studio
- **Edge-to-Edge Control Editor:** Full unobstructed canvas for touch button, joystick, command macro, drawer group, and FPS element customization with undo/redo slideout tools.
- **Live In-Game Overlays:** Quick-settings slide drawer featuring FPS chip, memory PSS counter, **Thermal & Battery telemetry chip**, and reactive **Keystrokes + CPS overlay** (`W / A / S / D / LMB / RMB / SPACE`).
- **3D Account & Skin Studio:** Split-pane Microsoft, Ely.by, Local, and custom Yggdrasil authentication with live 3D skin & cape preview.
- **Server Hub & Smart Crash Diagnostics:** Real-time MOTD/latency pinging, live log viewer, crash analyzer, and one-click `mclo.gs` sharing.

---

## Building

Builds require Android SDK 34, JDK 17, and Android NDK (`27.3.13750724`):

```bash
./gradlew assembleDebug
```

Release builds default to `arm64-v8a` and `armeabi-v7a`; pass `-PkeepX86=true` to include `x86` / `x86_64` ABIs.

---

## Open-Source Attributions & License

Zero Launcher is licensed under the **GNU General Public License v3.0 (GPLv3)** (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

Built upon upstream open-source work by:
- **PojavLauncher** (`PojavLauncherTeam/PojavLauncher`)
- **Amethyst** (`AngelAuraMC/Amethyst-Android`)
- **CS Launcher Plus** (`Craft Studio Development Group / ROHIT_45`)
