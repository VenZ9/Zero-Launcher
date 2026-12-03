# Zero Launcher — User Guide (Profiles, Sync, Diagnostics & Extensions)

## 1. Zero Profiles (`.zprofile`)
Zero Profiles separate portable Minecraft configuration (loader, runtime name, JVM flags, renderer preference, mod metadata, and graphics options) from account credentials.
- **Create & Link:** Open **Profile Studio** -> **Zero Tools** -> **Zero Profiles** to create a profile, duplicate/compare profiles, or link one to an existing launcher instance.
- **Revisions & Safe Restore:** Every snapshot captures a full versioned configuration state. Before restoring a previous snapshot, Zero Launcher previews what will change and writes an automatic safety backup first. Unrelated world saves and custom `options.txt` files stay untouched.
- **Export / Import (`.zprofile`):** Choose **Lightweight** (configs and mod metadata) or **Full** (plus selected mod JARs). Account files and embedded tokens are automatically excluded/redacted.

## 2. Zero Sync (Offline Local Network)
Zero Sync transfers profiles, controls, configs, and resource packs directly between two devices on the same Wi-Fi/LAN without any cloud server or subscription.
1. Open **Zero Sync** on the host device and start a local session to display a short-lived pairing code.
2. Pair from the second device using the host address and 6-digit code.
3. Review the **Pre-Sync Summary** showing additions, updates, unchanged skipped files, and any conflicts.
4. Resolve conflicts explicitly (`Keep Local`, `Take Incoming`, `Keep Both`, or `Safe Merge` for supported JSON/options configs).
5. You can cancel mid-transfer, resume later, or roll back an applied sync from **Sync History**. Account credentials are never included in sync manifests.

## 3. Zero Diagnostics & Repair Center
- **Environment Health Check:** Verifies installed Java runtime binaries, architecture compatibility, JVM GC flags, renderer availability, mod loader dependencies, and writable storage before launch.
- **Launch Timeline & Failure Analysis:** Tracks stages from `PREFLIGHT` through `JVM_START` and `GAME_RUNNING`. If a launch fails, the analyzer separates confirmed log facts from probable causes.
- **Repair Center:** Previews reversible fixes (such as clearing conflicting JVM flags or switching to an available fallback renderer), asks for explicit confirmation, stores a profile backup revision, and supports one-tap rollback.
- **Sanitized Reports:** Previews redacted diagnostics reports before saving—tokens, auth headers, `/accounts/` files, and private directory paths are scrubbed automatically.

## 4. Zero Extensions (`.zex`)
Zero Extensions allow safe, declarative themes and configuration presets packaged as `.zex` archives.
- Executable code (`.dex`, `.jar`, `.so`, `.js`) is rejected unconditionally.
- Packages are verified against SHA-256 checksums and optional publisher signatures (`VERIFIED_SIGNATURE` vs `UNVERIFIED_CHECKSUM_ONLY`).
- Failing extensions are isolated into `QUARANTINED` state and can be rolled back to the previous working version cleanly.
