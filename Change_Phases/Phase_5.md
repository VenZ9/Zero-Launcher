# Phase 5 — Zero Sync: Local Pairing and Transfer

## Objective
Implement Zero Sync as a local-first system for transferring selected launcher data between devices, without requiring a cloud service.

## Core capabilities
1. Add device pairing using a short-lived QR code or equivalent secure pairing flow.
2. Transfer data over a supported local connection (for example, local network) using Android-compatible APIs. Explain connection requirements and handle devices on different networks gracefully.
3. Let users explicitly select data categories:
   - Launcher preferences and supported settings.
   - Profiles and profile revisions.
   - Extension packages/settings (subject to extension verification).
   - Touch controls and key bindings.
   - Instance metadata and mod/resource references.
   - Optional worlds, screenshots, or selected instance files only when explicitly selected.
4. Create a versioned sync manifest containing file identifiers, sizes, hashes, schema versions, and source metadata.
5. Use SHA-256 or an established equivalent for integrity verification. Support resumable transfer for large files where practical.
6. Validate received paths and archive contents. Prevent path traversal, unsafe overwrite, and malformed input.
7. Provide a migration workflow: choose source data, pair destination, transfer, verify, preview restore, and report missing dependencies.
8. Preserve the source data. A transfer must not delete or mutate the source.
9. Add transfer progress, cancellation, clear error reporting, and a history of completed/failed operations.

## Security
- Do not transfer raw authentication tokens, passwords, cookies, or account session files.
- Require explicit pairing authorization and allow the user to end/revoke a pairing.
- Use established Android/platform cryptography and secure transport. Do not invent a cryptographic protocol.
- Avoid collecting persistent hardware identifiers. A user-editable device nickname is sufficient.
- Do not expose a local transfer server beyond what the pairing flow requires.

## Constraints
- No paid APIs, cloud SDKs, mandatory accounts, or API keys.
- Do not make GitHub or any public host a requirement for device-to-device transfer.
- Use existing storage and file services where possible.

## Completion criteria
Two compatible devices can pair and transfer selected supported data locally with integrity checks, cancellation, and clear recovery behavior. Cloud synchronization is explicitly out of scope for this phase.
