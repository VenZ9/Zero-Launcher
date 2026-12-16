# Zero Launcher X - 200 Feature Matrix

Status legend: **EXISTS** = already in the codebase (skipped), **NEW** = added by Zero Launcher X, **PARTIAL** = some support, **NEXT** = not implemented yet.

Summary over the 200 requested items: 136 already existed, 17 added in X, 22 partial, 25 not yet implemented.

## Control modes

- **MJ launcher controls** - the stock Java launcher touch layout.
- **Minecraft Bedrock controls** - a new Bedrock-style preset: movement joystick on the left, jump/sneak/sprint on the right, mine/use/drop cluster, inventory/chat/keyboard top-right, ESC/F3 top-left. Pick it in Settings -> Controls -> Control Mode; the previous layout is backed up first.

## Matrix

| # | Feature | Status | Evidence / note |
|---|---|---|---|
| 1 | Multiple Minecraft Instances | EXISTS | launcher_profiles.json profile map |
| 2 | Instance Cloning | NEW | Zero X Toolkit: Duplicate Active Profile |
| 3 | Instance Import/Export | EXISTS | Zero Profiles .zprofile |
| 4 | Custom Instance Icons | EXISTS | profile.icon + icon picker |
| 5 | Instance Descriptions | NEW | profile Notes field |
| 6 | Instance Tags | NEXT |  |
| 7 | Recently Played Instances | EXISTS | lastUsed sorting |
| 8 | Playtime Tracking | NEW | PlaytimeStore, Home/editor/summary |
| 9 | Per-Instance Game Directories | EXISTS | profile.gameDir |
| 10 | Per-Instance Java Configuration | EXISTS | javaDir/javaArgs per profile |
| 11 | Automatic Instance Backups | PARTIAL | auto world backup; full instance zip not yet |
| 12 | Instance Repair Tool | NEW | Repair Launcher Profiles |
| 13 | Instance Storage Analyzer | EXISTS | StorageAnalyzerFragment |
| 14 | Instance Duplication Detection | NEW | Find Duplicated Instances |
| 15 | Instance Version Migration | NEXT |  |
| 16 | Vanilla Version Installer | EXISTS | MinecraftDownloader |
| 17 | Fabric Installer | EXISTS | Fabriclike installer |
| 18 | Forge Installer | EXISTS | forge_installer + Java GUI |
| 19 | NeoForge Installer | EXISTS | forge_installer |
| 20 | Quilt Installer | EXISTS | CreationTypeDialog |
| 21 | OptiFine Installer | EXISTS | OptiFineDownloadTask |
| 22 | Snapshot Support | EXISTS | Mojang version manifest |
| 23 | Legacy Version Support | EXISTS | legacy launch paths |
| 24 | Custom Version JSON Support | EXISTS | VersionCreateFragment |
| 25 | Version Compatibility Checker | EXISTS | LaunchFlightCheck |
| 26 | Mod Loader Compatibility Detection | EXISTS | ProfileDetection |
| 27 | Version Manifest Browser | PARTIAL | version list UI |
| 28 | Offline Version Management | EXISTS | local profiles |
| 29 | One-Tap Version Switching | EXISTS | profile editor picker |
| 30 | Version Comparison Tool | NEXT |  |
| 31 | Smart FPS Optimizer | EXISTS | PerformanceEngine |
| 32 | Adaptive FPS Controller | EXISTS | ADPF SchedulingPolicy |
| 33 | Entity Culling | NEXT | mod-level, not a launcher setting |
| 34 | Particle Optimizer | NEXT | mod-level |
| 35 | Chunk Loading Optimizer | NEXT | mod-level |
| 36 | Memory Monitor | EXISTS | HUD memory chip |
| 37 | Smart RAM Allocation | EXISTS | HardwareRamUtils/JvmPolicy |
| 38 | Garbage Collection Optimizer | EXISTS | JvmPolicy |
| 39 | CPU Thread Management | EXISTS | SchedulingPolicy |
| 40 | Render Distance Optimizer | PARTIAL | manual in MinecraftOptionsDialog |
| 41 | Simulation Distance Optimizer | PARTIAL | manual in MinecraftOptionsDialog |
| 42 | Dynamic Resolution Scaling | EXISTS | resolutionRatio + FSR |
| 43 | V-Sync Controller | EXISTS | force_vsync |
| 44 | FPS Limiter | NEW | in-game FPS cap cycle + maxFps option |
| 45 | Frame Pacing Optimizer | EXISTS | ADPF target |
| 46 | Texture Resolution Optimizer | PARTIAL | FSR upscaling |
| 47 | Animation Optimizer | NEXT |  |
| 48 | Biome Blend Optimizer | NEXT |  |
| 49 | Cloud Rendering Controller | NEXT |  |
| 50 | Performance Presets | EXISTS | perf_presets panels |
| 51 | Multiple Renderer Support | EXISTS | renderer_values |
| 52 | Renderer Downloader | NEXT | renderers are bundled |
| 53 | Renderer Version Management | PARTIAL | bundled versions |
| 54 | Renderer Compatibility Checker | EXISTS | Tools.checkRendererCompatible |
| 55 | Renderer-Specific Settings | EXISTS | mg_renderer_setting_* |
| 56 | OpenGL ES Configuration | EXISTS | LIBGL_ES |
| 57 | Vulkan Renderer Integration | EXISTS | Zink path |
| 58 | Zink Integration | EXISTS |  |
| 59 | LTW Support | EXISTS |  |
| 60 | MobileGlues Integration | EXISTS |  |
| 61 | Renderer Crash Detection | EXISTS | RendererSafety |
| 62 | Automatic Renderer Fallback | EXISTS | RendererSafety |
| 63 | Renderer Benchmarking | PARTIAL | advisor text, no live benchmark |
| 64 | GPU Information Dashboard | NEW | Device Report + Renderer Health |
| 65 | Renderer Profiles | EXISTS | per-profile renderer |
| 66 | Modrinth Integration | EXISTS |  |
| 67 | CurseForge Integration | EXISTS |  |
| 68 | Local Mod Installation | EXISTS |  |
| 69 | One-Tap Mod Updates | NEW | bulk Check/Install all updates |
| 70 | Mod Dependency Detection | EXISTS | ModDependencyAnalyzer |
| 71 | Mod Conflict Detection | PARTIAL | filename heuristics in Flight Check |
| 72 | Mod Compatibility Checker | EXISTS | Flight Check |
| 73 | Mod Version Management | EXISTS |  |
| 74 | Mod Categorization | EXISTS |  |
| 75 | Mod Search and Filtering | EXISTS |  |
| 76 | Mod Enable/Disable Toggle | EXISTS |  |
| 77 | Mod Installation History | NEXT |  |
| 78 | Mod Dependency Graph | EXISTS | graph button |
| 79 | Mod Backup and Restore | NEW | Backup Mods Folder (restore via file) |
| 80 | Bulk Mod Installation | EXISTS | modpack installer |
| 81 | Resource Pack Manager | EXISTS | ResourceBrowserDialog |
| 82 | Shader Pack Manager | EXISTS |  |
| 83 | Texture Pack Preview | PARTIAL |  |
| 84 | Shader Compatibility Checker | PARTIAL | Flight Check renderer hints |
| 85 | Pack Version Detection | PARTIAL |  |
| 86 | Resource Pack Prioritization | NEXT |  |
| 87 | One-Tap Pack Installation | EXISTS |  |
| 88 | Pack Import/Export | EXISTS |  |
| 89 | Custom Texture Resolution | NEXT |  |
| 90 | Pack Conflict Detection | NEXT |  |
| 91 | Java Runtime Manager | EXISTS | MultiRT |
| 92 | Multiple Java Runtime Support | EXISTS |  |
| 93 | Java Version Compatibility Detection | EXISTS | Flight Check |
| 94 | Custom JVM Arguments | EXISTS |  |
| 95 | JVM Argument Presets | EXISTS | ProfileEditor presets |
| 96 | Garbage Collector Selection | EXISTS |  |
| 97 | Heap Memory Configuration | EXISTS |  |
| 98 | Runtime Integrity Checker | NEW | Java Runtime Health |
| 99 | Java Environment Diagnostics | NEW | runtime report |
| 100 | Java Crash Reporting | EXISTS | CrashAnalyzer + crash UI |
| 101 | Custom HUD Editor | EXISTS | HUD controls |
| 102 | Drag-and-Drop Controls | EXISTS |  |
| 103 | Custom Button Sizes | EXISTS |  |
| 104 | Button Opacity Control | EXISTS |  |
| 105 | Button Positioning | EXISTS |  |
| 106 | Custom Key Mapping | EXISTS |  |
| 107 | Multi-Key Combinations | EXISTS | keycodes[4] |
| 108 | Toggle and Hold Modes | EXISTS | isToggle |
| 109 | Gesture Controls | EXISTS | disableGestures + gestures |
| 110 | Swipe Controls | EXISTS | isSwipeable |
| 111 | Custom Macros | PARTIAL | chat-command buttons, no key sequences |
| 112 | Slide-Out Control Groups | EXISTS | drawers |
| 113 | Multiple Control Profiles | EXISTS | controlmap files |
| 114 | JSON Layout Import/Export | EXISTS |  |
| 115 | Shareable Control Layouts | PARTIAL | file export/import |
| 116 | Server Manager | EXISTS | Server Hub |
| 117 | Server Ping Monitor | EXISTS |  |
| 118 | Server Latency Display | EXISTS |  |
| 119 | Custom Server Icons | EXISTS | iconBase64 |
| 120 | Server Categories | NEXT |  |
| 121 | Quick Connect | EXISTS |  |
| 122 | LAN Multiplayer Support | EXISTS | e4mc |
| 123 | e4mc Integration | EXISTS |  |
| 124 | Multiplayer Connection Diagnostics | PARTIAL | crash analyzer hints |
| 125 | Network Performance Monitor | NEXT |  |
| 126 | Server History | NEXT |  |
| 127 | Favorite Servers | NEXT |  |
| 128 | Server Status Monitoring | EXISTS |  |
| 129 | Custom DNS Configuration | EXISTS | arc_dns_injector |
| 130 | Download Mirror Selection | EXISTS | downloadSource |
| 131 | Parallel Downloads | EXISTS | turbo pool |
| 132 | Download Queue | EXISTS | ThreadPool queue |
| 133 | Download Pause/Resume | EXISTS | resume sidecar |
| 134 | Download Cancellation | EXISTS | DownloadControl |
| 135 | Download Retry | EXISTS | segment retries |
| 136 | Download Speed Display | EXISTS | SpeedCalculator |
| 137 | Download Progress Tracking | EXISTS |  |
| 138 | Wi-Fi-Only Downloads | EXISTS | DownloadThrottle |
| 139 | Download Integrity Verification | EXISTS |  |
| 140 | SHA-256 Verification | EXISTS | manifest checks |
| 141 | Automatic Dependency Downloads | EXISTS | libraries |
| 142 | Background Download Support | EXISTS | ForegroundService |
| 143 | Download History | PARTIAL | notification history sheet |
| 144 | Failed Download Recovery | EXISTS | resume state |
| 145 | Live Game Logs | EXISTS | LoggerView |
| 146 | Crash Log Analyzer | EXISTS | CrashAnalyzer |
| 147 | Crash Cause Detection | EXISTS |  |
| 148 | Mod Crash Identification | NEW | suspect mod + Disable action |
| 149 | Renderer Crash Identification | EXISTS | RendererSafety |
| 150 | Java Crash Identification | EXISTS | CrashAnalyzer |
| 151 | Memory Usage Diagnostics | EXISTS | HUD memory + OOM analysis |
| 152 | GPU Diagnostics | NEW | Renderer Health + device report |
| 153 | System Compatibility Report | NEW | Device Report |
| 154 | Log Sharing | EXISTS | mclo.gs + share |
| 155 | Crash Report Export | NEW | Crash Bundle |
| 156 | Automatic Diagnostic Collection | PARTIAL | bundle is one tap, not automatic |
| 157 | Startup Failure Detection | EXISTS | LaunchTracker |
| 158 | Dependency Verification | EXISTS | verifyManifest |
| 159 | One-Tap Diagnostic Report | NEW | Crash Bundle |
| 160 | Screenshot Manager | EXISTS | RecordingsFragment |
| 161 | Screenshot Gallery | EXISTS |  |
| 162 | Screen Recording Integration | EXISTS | ScreenCaptureService |
| 163 | Recording Quality Settings | EXISTS |  |
| 164 | Recording Resolution Settings | EXISTS | RecordingPlan |
| 165 | FPS Overlay | EXISTS | HUD chip |
| 166 | Memory Usage Overlay | EXISTS | HUD chip |
| 167 | Performance Statistics Overlay | EXISTS | thermal/keystrokes HUD |
| 168 | Screenshot Organization | PARTIAL | folder-based |
| 169 | Recording File Management | EXISTS |  |
| 170 | Custom Themes | PARTIAL | fixed Obsidian/Violet + backgrounds |
| 171 | Accent Color Selection | NEXT |  |
| 172 | Custom Launcher Backgrounds | EXISTS | profile backgrounds |
| 173 | Dynamic Game Artwork | EXISTS | animated profile backgrounds |
| 174 | Custom Instance Covers | EXISTS | background/icon |
| 175 | Dashboard Customization | PARTIAL | favorites/order |
| 176 | Custom Navigation | NEXT |  |
| 177 | Animated Interface Transitions | EXISTS | MotionTransitions |
| 178 | Compact Mode | NEXT |  |
| 179 | AMOLED Black Mode | NEXT | dark theme exists, no toggle |
| 180 | Custom Dashboard Widgets | NEXT |  |
| 181 | Complete Storage Overview | EXISTS | StorageAnalyzerFragment |
| 182 | Minecraft Directory Analyzer | EXISTS |  |
| 183 | Duplicate File Detection | NEW | Find Duplicate Files |
| 184 | Unused Library Cleanup | PARTIAL | cache cleanup |
| 185 | Cache Management | EXISTS | Clear caches |
| 186 | Mod Storage Analyzer | EXISTS |  |
| 187 | Resource Pack Storage Analyzer | EXISTS |  |
| 188 | Shader Storage Analyzer | EXISTS |  |
| 189 | Instance Storage Breakdown | EXISTS | ProfileSortMode.sizeOf |
| 190 | Backup Storage Management | PARTIAL | backup folder + world prune |
| 191 | Built-in Log Viewer | EXISTS |  |
| 192 | JVM Argument Editor | EXISTS |  |
| 193 | Environment Variable Editor | NEXT |  |
| 194 | Custom Game Arguments | EXISTS |  |
| 195 | Custom Java Executable Selection | EXISTS | MultiRT |
| 196 | Minecraft Directory Browser | EXISTS | FileBrowserActivity |
| 197 | Runtime Library Inspector | NEXT |  |
| 198 | Debug Mode | PARTIAL | log console |
| 199 | Developer Console | EXISTS | LoggerView |
| 200 | Custom Launcher Configuration | EXISTS | settings |
