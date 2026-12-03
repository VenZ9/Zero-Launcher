# Phase 8 — Zero Diagnostics: Environment Checks, Crash Analysis, and Reports

## Objective
Add actionable diagnostics based on evidence, with optional safe repair guidance.

## Tasks
1. Add environment inspectors for:
   - Java version, architecture, executable availability, and relevant JVM arguments.
   - Renderer/backend initialization and available graphics information exposed by existing APIs.
   - Loader and mod metadata, dependency presence, and version compatibility.
   - Required libraries/native files and download/archive integrity.
   - Storage availability and common filesystem/configuration problems.
2. Detect and classify failures where evidence supports it: Java startup, mod initialization, missing dependency, loader mismatch, renderer/native library, memory/resource issue, storage/file operation, network/download, or unknown.
3. Do not infer a crash from a non-zero exit code alone. Distinguish normal exit, user cancellation, launch failure, and confirmed crash when possible.
4. Implement deterministic, offline rule-based analysis first. Every diagnosis must show the log/event evidence that triggered it.
5. Separate confirmed facts from possible causes. Use calibrated confidence labels; do not present guesses as confirmed diagnoses.
6. Add a repair centre for safe, narrowly scoped actions such as retrying a failed download, rechecking an archive, restoring a backed-up configuration, or pointing to a compatible installed runtime.
7. Before any repair, show the proposed change, create a backup where applicable, ask for confirmation, and record the result. Provide rollback when technically possible.
8. Add sanitized diagnostic report export with a preview. Include relevant launcher/game/runtime/renderer/loader/mod details and selected logs, but redact credentials, tokens, private paths where possible, and other sensitive data.
9. Optional AI analysis may be considered only as a separate, disabled-by-default enhancement. It must not be required for diagnostics, must not upload logs automatically, and must clearly disclose any external processing. Prefer local analysis if practical. Do not integrate paid APIs.
10. Add tests using representative success, failure, malformed-log, false-positive, redaction, and repair-rollback cases.

## Completion criteria
Diagnostics can explain common failures using traceable evidence, export a sanitized report, and offer safe repair actions without making unsupported claims or damaging user data.
