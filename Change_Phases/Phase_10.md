# Phase 10 — Integration, Hardening, Documentation, and Release Readiness

## Objective
Integrate the four systems, test cross-system workflows, and prepare a stable release without regressing existing Zero Launcher functionality.

## Integration workflows to verify
1. **Profile migration:** export a profile, transfer it with Zero Sync, import it on another device, resolve missing dependencies, then validate it with Zero Diagnostics.
2. **Profile recovery:** restore a prior profile revision, preview the changes, and verify that unrelated instance data remains untouched.
3. **Extension failure:** record the failure in Diagnostics, disable the extension, and roll back to a known working version where available.
4. **Sync conflict:** change the same supported configuration on two devices, sync, inspect the conflict, and resolve it without silent data loss.
5. **Modpack/profile validation:** apply a profile with unavailable or incompatible dependencies and show actionable, evidence-based diagnostics.
6. **Interrupted migration:** interrupt a transfer, retry it, verify hashes, and confirm that the source remains unchanged.

## Engineering tasks
1. Review all modules for duplicated services and consolidate shared persistence, storage, download, logging, and validation logic.
2. Run unit, integration, and instrumentation tests supported by the repository.
3. Test on the minimum supported Android version and a current Android version where possible.
4. Test low-storage conditions, process death, app restart, rotation/configuration changes, permission denial, network loss, and interrupted file operations.
5. Profile memory, CPU, disk usage, and launch-time impact. Keep background work bounded and avoid blocking the Minecraft launch path.
6. Review archive extraction, file paths, permissions, pairing, transfer transport, extension packages, and report redaction for security issues.
7. Verify licences and attribution for every added dependency and preserve the upstream project's licence obligations.
8. Remove dead code, debug-only UI, fake data, placeholder buttons, and incomplete feature claims.
9. Update:
   - `ZERO_ARCHITECTURE.md`
   - `ZERO_IMPLEMENTATION_ROADMAP.md`
   - `ZERO_CHANGELOG.md`
   - User-facing documentation for Profiles, Sync, Diagnostics, and Extensions.
10. Produce a release checklist with known limitations, migration notes, test results, and rollback instructions.

## Non-negotiable requirements
- No paid APIs, subscriptions, paid SDKs, mandatory cloud services, or API-key dependencies.
- Do not introduce a server/backend unless a separately approved, genuinely necessary use case exists. Local device-to-device networking is allowed for Zero Sync.
- Core functionality must remain available offline, except operations that inherently require downloading remote content.
- Do not silently overwrite user data or credentials.
- Preserve all existing CS Launcher Plus-derived functionality and required attribution/licence notices.
- Do not claim a feature is complete unless it is implemented, tested, and reachable in the UI.

## Final report
Provide:
- Implemented feature list by system.
- Changed/added files and modules.
- Test commands and actual results.
- Build result and APK location if a build was performed.
- Known bugs, limitations, and unsupported Android/device cases.
- Security and privacy review summary.
- Any remaining work clearly marked as incomplete.

Do not start unrelated redesigns or new feature ideas during this phase.
