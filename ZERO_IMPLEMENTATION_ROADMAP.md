# ZERO IMPLEMENTATION ROADMAP (PHASES 1–11)

**Repository:** Zero Launcher  
**Execution Policy:** Strict numerical order (`Phase_1` -> `Phase_2` -> ... -> `Phase_10` -> `Phase11`), one phase at a time, updating `ZERO_PHASE_PROGRESS.md` after every verified phase. Zero paid APIs, subscriptions, or mandatory cloud services.

---

## Phase 1 — Audit & Planning (`Change_Phases/Phase_1.md`) — CURRENT
- **Objective:** Inspect codebase architecture, existing systems, security boundaries, build/test setup, and UI scope; produce design documents without modifying source code, resources, or build files.
- **Deliverables:** `ZERO_SYSTEMS_AUDIT.md`, `ZERO_IMPLEMENTATION_ROADMAP.md`, `ZERO_ARCHITECTURE.md`, `ZERO_PHASE_PROGRESS.md`.
- **Gate:** All audit docs grounded in codebase inspection; user/environment readiness confirmed before Phase 2.
- **Current Blocker Note for Phase 2+:** `run_command` fails in this Termux environment (`fork/exec .../ld-linux-aarch64.so.1: invalid argument`). Gradle compilation and unit tests require a working shell runner or CI verification before Phase 2 can pass its completion gate.

## Phase 2 — Shared Foundations & Data Contracts (`Change_Phases/Phase_2.md`)
- **Objective:** Establish `net.kdt.pojavlaunch.zero.core` contracts, versioned SQLite schema + JSON envelope contracts, atomic storage/backup helpers, migration framework, typed `ZeroResult<T>` / `ZeroError` error model, secret redaction utility, and JVM unit test dependency setup (`junit:junit` in `app_pojavlauncher/build.gradle`).
- **Why First:** Prevents schema drift across Profiles, Sync, Diagnostics, and Extensions and gives `:launcher` / `:game` consistent, testable persistence contracts.
- **Verification Gate:** Unit tests for schema versioning/migrations, error mapping, path safety checks, and secret redaction compile and pass.

## Phase 3 — Zero Profiles Core & Portable `.zprofile` (`Change_Phases/Phase_3.md`)
- **Objective:** Wrap existing `LauncherProfiles` / `MinecraftProfile` / `MCOptionUtils` with rich Zero Profile bundles (`Complete`, `Configuration-only`, `Modpack/reference`, `Custom`), pre-apply compatibility validation, path-safe `.zprofile` export/import (lightweight & full), and secret stripping.
- **Integration:** Uses existing UI flows cleanly without Phase 11 redesign; updates `launcher_profiles.json` safely with automatic pre-write backups.
- **Verification Gate:** Export/import round-trip tests, traversal rejection tests, secret-exclusion tests, and missing-runtime/version validation tests pass.

## Phase 4 — Zero Profiles Revisions, Diff, Selective Merge & Rollback (`Change_Phases/Phase_4.md`)
- **Objective:** Add versioned profile revision snapshots, revision diff/restore previews, cross-profile comparison, selective conflict-aware merge, independent profile cloning, and automatic rollback if profile apply fails mid-operation.
- **Verification Gate:** Diff/merge accuracy tests, clone independence tests, rollback-on-injected-failure tests pass; `ZERO_ARCHITECTURE.md` and launcher help strings/docs updated.

## Phase 5 — Zero Sync Pairing & Local Network Transfer (`Change_Phases/Phase_5.md`)
- **Objective:** Build local-network device pairing (QR/numeric verification code, explicit user consent, persistent trusted-peer registry with revocation) and encrypted/authenticated LAN transfer using versioned manifests, user-selected categories, SHA-256 verification, and resumable transfers.
- **Security Rules:** Reject unauthenticated peers and path-traversal entries; preserve source data; never transfer account credentials/tokens.
- **Verification Gate:** Pairing handshake/rejection tests, manifest + SHA-256 verification tests, resume/partial-transfer tests, and secret exclusion tests pass.

## Phase 6 — Zero Sync Conflict Resolution, History & Device Management (`Change_Phases/Phase_6.md`)
- **Objective:** Detect local-vs-incoming manifest/hash conflicts, provide Keep Local / Take Incoming / Compare / Safe Merge strategies (explicitly prohibiting binary world merges), show pre-sync impact summaries, record sync history with retry/rollback, and manage paired devices over an abstract `ZeroSyncTransport` (local-only implementations).
- **Verification Gate:** Conflict matrix tests, binary-world no-merge guard tests, sync history/rollback tests, and transport contract tests pass.

## Phase 7 — Zero Diagnostics Unified Logging & Launch Timeline (`Change_Phases/Phase_7.md`)
- **Objective:** Unify `Logger`, `PojavApplication` crash capture, `ProfileLogStore`, `BootLogOverlay`, `LaunchDiagnostics`, and `CsNotifier` notices into a non-blocking, bounded-retention structured event store + stage-by-stage launch timeline with filter/search/copy/export and live secret redaction.
- **Verification Gate:** Bounded rotation tests, async non-blocking queue tests, secret redaction tests, and multi-process safe log write tests pass.

## Phase 8 — Zero Diagnostics Health Inspectors, Crash Intelligence & Repair Center (`Change_Phases/Phase_8.md`)
- **Objective:** Add pre-launch environment inspectors, upgrade `CrashAnalyzer` with exit-code vs native/Java crash distinction and evidence-backed confidence scores, build Repair Center actions (always preview + backup + user confirm + rollback), and export sanitized diagnostic support bundles (with preview).
- **Verification Gate:** Rule-engine classification fixtures, repair backup/rollback tests, and diagnostic report redaction verification pass.

## Phase 9 — Zero Extensions Declarative Package System (`Change_Phases/Phase_9.md`)
- **Objective:** Define `.zex` declarative extension packages (manifest, launcher/API version bounds, dependencies, SHA-256 digest & integrity metadata), install/enable/disable/update/uninstall/rollback lifecycle, safe-mode disable on load error, optional free static Git index descriptor support, and read-only host context contract.
- **Security Hardening:** Strictly enforce declarative-only types (themes/tokens, control layouts, cursor presets, declarative configs); reject `.dex`/`.jar`/`.so`/script executables unconditionally.
- **Verification Gate:** Manifest validation, executable payload rejection, dependency/compatibility checks, rollback, and failure-containment tests pass.

## Phase 10 — Cross-System Integration, Hardening & Documentation (`Change_Phases/Phase_10.md`)
- **Objective:** Connect end-to-end workflows across Profiles + Sync + Diagnostics + Extensions, deduplicate helpers, run full unit + integration + security audit, remove dead code/placeholders, and update `ZERO_ARCHITECTURE.md`, `ZERO_IMPLEMENTATION_ROADMAP.md`, `ZERO_CHANGELOG.md`, user documentation, and release checklist.
- **Verification Gate:** Full test suite + APK build clean; zero unresolved critical/high security defects.

## Phase 11 — Complete UI Overhaul Preserving Home Page (`Change_Phases/Phase11.md`)
- **Objective:** Replace every non-Home UI screen, dialog, drawer, settings experience, and cursor editor with a cohesive Obsidian/Violet modern UI sharing Home's brand language — **without modifying the existing Home page (`LauncherHomeFragment` / `fragment_launcher_home.xml`)**.
- **Important Note:** The prompt filename on disk is `Change_Phases/Phase11.md` (no underscore between `Phase` and `11`).
- **Execution Sequence Inside Phase 11:**
  1. Complete UI screen/dialog/navigation audit and migration map (`ZERO_UI_AUDIT.md`, `ZERO_UI_MIGRATION.md`).
  2. Establish unified non-Home component design system (`ZERO_UI_DESIGN_SYSTEM.md`).
  3. Incrementally rebuild navigation shell, Settings hub, Cursor Studio, Account auth/picker, Profile Studio, Mod/Resource Browser, Control/Gamepad Editors, Server Hub, Crash/Log/Diagnostics/Sync/Extensions screens, and dialogs while migrating existing SharedPreferences/cursor configs safely.
  4. Remove replaced legacy non-Home views/routes only after replacements work; verify Home page (`LauncherHomeFragment` & `fragment_launcher_home.xml`) remains functionally and visually untouched.
- **Verification Gate:** Clean build (`assembleDebug` + unit tests), Home unchanged, all old non-Home routes unreachable, preferences/cursors/launch pipeline verified, `ZERO_UI_CHANGELOG.md` complete.
