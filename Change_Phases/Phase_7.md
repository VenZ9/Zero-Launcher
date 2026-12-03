# Phase 7 — Zero Diagnostics: Unified Logging and Launch Timeline

## Objective
Build a unified, offline-first diagnostic foundation that captures useful evidence across the launcher and Minecraft launch lifecycle.

## Tasks
1. Identify and integrate existing logs first. Do not create duplicate logging pipelines if the project already has one.
2. Add structured diagnostic events with:
   - Timestamp.
   - Component/source.
   - Severity (critical, error, warning, info, debug).
   - Stable event identifier.
   - Message and safe metadata.
   - Related instance, launch session, download, sync, or extension operation where applicable.
   - Optional exception/stack trace.
3. Capture supported events from launcher startup, downloads, Java/runtime selection, renderer initialization, loader/mod initialization, Minecraft launch/exit, profile operations, sync, and extensions.
4. Add a launch timeline that groups events into understandable stages and links errors to the relevant stage.
5. Add filters for severity, component, time, instance, and launch session. Support search and copy/export of selected entries.
6. Add retention limits and bounded log storage so diagnostics cannot grow without limit. Make retention behavior configurable where appropriate.
7. Ensure logging is asynchronous or otherwise designed not to block rendering or the launch process.
8. Redact secrets before persistence. Never log passwords, access tokens, refresh tokens, cookies, or private authentication material.
9. Add tests for event serialization, filtering, retention, redaction, and concurrent event recording.

## Constraints
- Offline diagnostics must work without AI, network access, or API keys.
- Do not alter the Minecraft launch pipeline beyond safe instrumentation.
- Avoid collecting unnecessary personal/device data.

## Completion criteria
A user can inspect a coherent launch timeline and filtered logs for a real launch, including failures, without disrupting launcher performance. Update diagnostic documentation.
