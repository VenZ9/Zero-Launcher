# Zero Launcher X — Feature & Fix Pack

Zero Launcher X is the X edition of Zero Launcher: same Obsidian/Electric
Violet design system, new X identity, plus the features and fixes below.
Package id: `com.zerolauncher.x` · version 2.0.0.

## Identity
- Rebranded to **Zero Launcher X** (app name, about page, notifications,
  user agents, backup paths, README).
- New **X mark**: the Zero gateway ring with an Electric Violet X and a
  center spark; matching monochrome themed icon and regenerated legacy
  mipmaps (`scripts/render_brand_icons.py`).

## Control Modes
- **MJ launcher controls** and **Minecraft Bedrock touch controls** presets
  (Settings -> Controls -> Control Mode). Bedrock layout: left movement
  joystick, right jump/sneak/sprint, mine/use/drop cluster, inventory/chat/
  keyboard top-right, ESC/F3 top-left. The previous layout is backed up.

## Capture
- **Screenshot modes** (`screenshot_mode`): game F2, clean game frame
  (PixelCopy of the surface), full screen including touch controls
  (window PixelCopy).
- **Crash-to-disable**: `CrashAnalyzer.findSuspectMod()` maps the log to a
  concrete mod jar; the crash screen offers a one-tap disable with confirm.
- Crash log reading, analysis and styling moved off the UI thread.

## Launch
- **Flight Check** additions: mixed Fabric/Forge jars, missing Fabric API,
  Sodium/Iris on GL4ES/LTW.
- **Safe Mode next launch**: disables every mod for one launch.
- **Auto world backup** before launch, keeping the newest five zips.
- Playtime session start/end hooks.

## Zero X Toolkit (Settings → Maintenance)
| Tool | What it does |
|---|---|
| Device Report | Model, Android, ABI, RAM, storage, GPU, renderer, paths |
| Renderer Health Check | Selected renderer vs GPU, Vulkan, compatibility |
| Java Runtime Health | Verifies every runtime has `bin/java` |
| Export Mods List | Every profile and its jars |
| Build Crash Bundle | Zip of logs, device, mods, runtimes, redacted settings |
| Backup Worlds Now | Zip of the active instance `saves/` |
| Backup/Restore Launcher Profiles | Timestamped snapshots; safety copy on restore |
| Export/Import Launcher Settings | Portable JSON of all prefs |
| Delete Old Logs (7 days) | Rotated logs and crash reports |
| Share Latest Log | Sends `latestlog.txt` |
| View/Share Last Crash | Crash log tools |
| Storage Space Check | Free space on game and data volumes |
| Open Folders | Backups, game, logs, screenshots, recordings |
| Duplicate Active Profile | Clone profile settings under a new key |
| Repair Launcher Profiles | Re-parse and rewrite the profiles file |
| Export Servers List | Server Hub entries for this profile |
| Replay Home Tutorial | Reset the tutorial flag |
| Clear Dismissed Announcements | Show news/update banners again |
| Test Notification | Verifies permission and channel |
| Backup Controls / Options | Control layouts zip, `options.txt` copy |
| Enable / Disable All Mods | Bulk mod toggles |
| Reset Control Layout | Restore stock controls |
| Restore World Backup | Re-extract a worlds zip into saves/ |
| Download Source Latency | Ping Mojang, Modrinth, Fabric, CurseForge |
| Restore World Backup | Re-extract a worlds zip into saves/ |
| Find Duplicated Instances | Profiles sharing one explicit game folder |
| Find Duplicate Files | Bounded SHA-256 scan, report only |
| Backup Mods Folder | Zip mods/ before a big change |
| Android App / Battery Settings | Intent shortcuts |
| What's New in X | In-app changelog |

## Playtime
- `PlaytimeStore`: locked, atomic JSON shared by `:launcher` and `:game`.
- Shown on Home profile cards, in the profile editor header, and in the
  toolkit summary.

## Manage Mods
- Overflow menu: **Enable all**, **Disable all**, **Check all updates**,
  **Export mods list**.
- **Check all updates** compares every jar with Modrinth and can install
  all available updates sequentially, swapping each file safely.
- Adapter can rescan after bulk operations.

## In-game
- Console **log level filter** ALL/WARN/ERROR.
- Drawer action: **cycle FPS cap** 30/60/120/unlimited.
- New gauge icon.

## Profile Editor
- Per-profile **Notes** field (persisted in `MinecraftProfile.notes`).
- Playtime total in the header meta.

## Bug fixes (verified against the audit report and current code)
- Zero Sync: pairing PIN could be skipped; plaintext "ok" responses were
  trusted; empty pre-EOF chunks looped forever; per-peer manifest bundles
  instead of one shared field.
- Zip-slip guards in world and modpack extraction; staged `.zprofile`
  imports that only publish after validation.
- Native memory safety: event ring buffer bounds/ordering, `nsbypass`
  `MAP_FAILED`/fd lifetime/patch id, `stdio_is` buffer termination and fd
  corruption, `forkAndExec` VLA, OSMesa library selection, gallium renderer
  routing, SDL/GL NULL checks, signed BL immediates.
- Downloader: failed downloads are never reported as success, completed
  resume segments are skipped, ModDownloader path containment.
- Recording: pre-muxer video is buffered, drain-thread join timeout no
  longer releases live resources, finalizer cannot kill a new recording.
- API 21: no `java.util.function.Consumer`/`List.sort` in Firebase sync.
- JVM: performance policy flags are no longer ignored without a custom
  `-Xmx`; experimental G1 flags are unlocked; null `LIBGL_ES` guard;
  quoted Java argument tokenizer.
- File browser: canonical containment and no zero-byte imports.
- Icons: case-insensitive loader icons; corrupted base64 no longer crashes.
- Launcher lifecycle: permission callbacks, fragment callback symmetry,
  duplicate Home back-stack entry, service unbind.
- Misc: gamepad map load, pointer-up tracking, NeoForge validation, secret
  redactor key-value misses, JarProbe `InvokeDynamic`, NBT allocation caps,
  world zip spooled to disk, symlink-safe world copy/delete, SDL locale
  compares, ASM injector bytecode corruption, control editor float
  truncation, `options.txt`/mods/control bulk tools.
