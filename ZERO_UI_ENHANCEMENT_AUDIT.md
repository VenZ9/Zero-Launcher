# Zero Launcher UI Enhancement Audit

**Status:** Phases 1–8 implemented; GitHub Actions run #18 passed.
**Boundary:** `LauncherHomeFragment.java` and `fragment_launcher_home.xml` remain protected and must not be edited.

## Existing architecture and reuse points

### Navigation and Settings

- `LauncherActivity.bindDockNavigation()` owns the persistent navigation dock, click routing, selection state, and entry animation. The current dock has Home, Cursor, Controls, About, and Settings entries in `include_lh_dock.xml`.
- `LauncherHomeFragment` is the Home destination and its implementation/layout are explicitly protected by the existing Phase 11 UI contract. New destination routing and dock changes should be implemented in the activity/shared dock layer.
- `LauncherPreferenceFragment` owns the Settings categories, including Zero Profiles and Zero Extensions. Those category cases can be removed while retaining other Zero categories and the underlying services.
- `MainMenuFragment` is the legacy launcher/profile workspace and has an existing two-pane child-fragment mechanism. New dedicated destinations should use the activity navigation route instead of adding more feature dialogs to this workspace.

### Zero Extensions

- The declarative `.zex` implementation already exists in `zero.extensions`: `ZeroExtensionManager`, `ZexPackageService`, resolver, lifecycle state, checksum/signature checks, and executable-payload rejection.
- `ZeroExtensionDialogHelper` provides the current install/manage UI and SAF install handoff. It can be reused by a dedicated Extensions destination.
- `ZexManifest` already carries `name`, `description`, developer, type, versions, permissions, checksums, and optional signature fields. It has no avatar or banner model. Creator-authored presentation metadata needs a schema-compatible, optional declarative representation and must pass the same archive/path/size validation as other assets.
- The existing package service and validator remain the trust boundary. A Create flow must construct a valid declarative package and route it through normal validation/install; UI-created content must not bypass it or add executable files.

### Zero Profiles and switching

- `ZeroProfileManager`, `ZeroProfileLinkService`, `AndroidProfileBridge`, and `ZeroProfileDialogHelper` provide the existing profile model, history, validation, archive handling, apply/link, and rollback services.
- `MainMenuFragment.selectInstance()` updates the selected launcher profile preference and refreshes the existing profile spinner. The new Profiles destination should reuse that selection path or its shared service equivalent rather than directly editing profile files.
- `ProfileEditorFragment` and existing skin-head renderers (`SkinHead3DRenderer`, `SkinGLRenderer`) are available for profile visuals. The next phase must identify the authoritative source for each account's actual skin and provide a safe placeholder when none is locally available; username alone is not a skin source.

### Themes and typography

- `ThemeManager` defines six compiled presets and writes the selected style to `launcher_theme`. Theme swatches are already exposed from Settings.
- `ThemeManager.getSavedTheme()` currently reads only `enable_bg_gradient` and returns the default Obsidian styles; it does not read the saved `launcher_theme` style. `LauncherActivity` has an additional reset-to-default path. This is the first concrete theme-switching defect to investigate/fix in the theme phase.
- `styles.xml` applies `@font/zero_display` globally in several app themes; many layouts also set this font directly. Reverting to the platform default therefore requires a scoped audit/removal from styles and layout overrides, while leaving non-font theme attributes and the protected Home visuals/functionality intact.
- Theme color adaptation for the app logo must be traced through launcher icon/logo resources and runtime tinting before implementation.

### Renderer management

- `Tools.getCompatibleRenderers(Context)` is the installed-and-compatible discovery source used by `ProfileEditorFragment`, `MainActivity`, settings, performance policy, and diagnostics.
- Settings `buildRendererSettingItem()` appends hard-coded renderer IDs even when they are not returned by device compatibility discovery. Those labels are not proof that a renderer is installed, compatible, or downloadable.
- `ProfileEditorFragment` builds its Edit > Renderer spinner from `rendererDisplayNames` and appends Default. This is the likely location for the reported discrepancy and must be traced alongside `Tools.getCompatibleRenderers()` before changing it.
- Renderer download/update/removal should only be added for sources and artifacts that can be verified from trusted upstream metadata. No release URL or integrity claim is assumed by this audit.

### In-game controls and logs

- `QuickSettingSideDialog` is the existing in-game controls panel and already updates shared cross-process settings for gyro, gestures, mouse behavior, resolution, memory, thermal, and keystrokes.
- FPS rendering is currently a custom-controls canvas element via `FpsCounter`, rather than a toggle in the quick settings dialog. The expansion should integrate with this implementation and avoid a second FPS pipeline.
- `MainActivity` refreshes the diagnostic HUD ticker. Any new session controls should use existing shared state and only expose actions that have a real implementation.
- `LoggerView` already provides a live log listener, batched RecyclerView updates, search, pause/autoscroll, severity styling, copy, and export. `ProfileLogActivity` is a separate saved latest-log screen, currently loaded once. The live viewer is therefore the primary reuse point; Phase 7 should distinguish it from historical log viewing.

## Ordered implementation phases

1. **Phase 2 — Navigation and dedicated destinations:** Completed. Dedicated activity dock routes and destination fragments reuse the existing profile and extension helpers; root Settings entries were removed. Home files and behavior remain unchanged.
2. **Phase 3 — Extensions cards and create flow:** add optional validated avatar/banner metadata/assets, generated initial fallback, preview, create/save, and install/manage cards. Continue enforcing `.zex` validation, trust, size, path, and executable restrictions.
3. **Phase 4 — Profile cards and switching:** render profile/account username, actual skin head when available, relevant profile metadata, and active/switch state through existing profile services.
4. **Phase 5 — Typography and theme behavior:** restore platform default font throughout launcher resources; repair saved theme application and logo adaptation; audit every existing theme without altering Home.
5. **Phase 6 — Renderer selection and package management:** trace discovery-to-spinner bug; show discovered compatible options and only verified downloads with integrity, compatibility, progress, and lifecycle handling.
6. **Phase 7 — In-game control panel:** improve the existing side dialog and reuse existing overlays, shared settings, and session actions.
7. **Phase 8 — Live log screen:** refine the existing live LoggerView experience and preserve its backend/diagnostics integration.
8. **Phase 9 — Integration and verification:** run the existing JUnit suite and `git diff --check`; rely on GitHub Actions for Android compilation/build; fix failures before completion.

## Verification constraints

- Do not edit `LauncherHomeFragment.java` or `fragment_launcher_home.xml`.
- Preserve the existing Zero contracts and extension security validation.
- Keep feature implementation in Java.
- Do not claim renderer sources, skin availability, download integrity, or feature support until verified in code/upstream metadata.
- Do not begin a later implementation phase until the preceding phase is reviewed and recorded in `ZERO_PHASE_PROGRESS.md`.

## Final implementation limits

- Renderer selection now reflects runtime-discovered compatible renderers. No external renderer downloader was added: the existing launcher has no verified per-artifact checksum/signature catalog or safe in-app native package installer. The UI does not claim unavailable renderer packages can be downloaded.
- The current actual skin head source is the selected Minecraft account cache, because launcher instance profiles do not own account skin data. Instances therefore share that selected account avatar until account/profile association exists.
- Home source/layout remain untouched. The protected Home Java screen still explicitly loads its existing custom typeface; non-Home resource UI now uses platform `sans` as requested.
- GitHub Actions run [#18](https://github.com/VenZ9/Zero-Launcher/actions/runs/47114467533) passed tests, `assembleDebug`, and artifact upload. Artifact: [ZeroLauncher-Debug](https://api.github.com/repos/VenZ9/Zero-Launcher/actions/artifacts/15725490093).
