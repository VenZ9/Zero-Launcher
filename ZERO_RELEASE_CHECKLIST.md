# Zero Launcher — Release Verification Checklist

## 1. Compatibility & Toolchain
- [x] `minSdkVersion 21`, `compileSdk 34`, `JavaVersion.VERSION_1_8` preserved in `app_pojavlauncher/build.gradle`.
- [x] Zero API 26+ calls (`java.nio.file.Files`, `java.util.Base64`, `String.join`, `List.of`) in `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/`.
- [ ] Phase 11 UI overhaul validated against `LauncherHomeFragment` preservation rule (`git diff` empty for `LauncherHomeFragment.java` & `fragment_launcher_home.xml`).

## 2. Security, Privacy & Offline Guarantees
- [x] Offline-first architecture: zero paid APIs, cloud auth walls, or mandatory internet services in `zero/` core systems.
- [x] Account credentials (`accounts/`, OAuth tokens, refresh tokens, `Authorization` headers) excluded from `.zprofile`, Zero Sync manifests, and Diagnostics reports.
- [x] Path-traversal prevention enforced in `ZeroArchiveSafety`, `ZProfileArchiveService`, `ZeroSyncMigrationEngine`, and `ZexPackageService`.
- [x] Executable payload rejection and tamper verification enforced in `.zex` extensions.

## 3. Automated Verification & CI Build
- [x] Local JUnit 4 verification passes (`ZeroCore`, `ZeroProfiles`, `ZeroSync`, `ZeroDiagnostics`, `ZeroExtensions`, `ZeroIntegrationWorkflowsTest`).
- [ ] Final Gradle `./gradlew testDebugUnitTest --no-daemon --stacktrace` passes in GitHub Actions after Phase 11.
- [ ] Final GitHub Actions debug APK build succeeds (`Build Debug APK` workflow).

## 4. Licensing & Attributions
- [x] `LICENSE` (GPLv3) and `NOTICE` upstream credits intact.
- [x] Upstream PojavLauncher and Craft Studio attributions preserved in `AboutFragment` and `NOTICE`.
