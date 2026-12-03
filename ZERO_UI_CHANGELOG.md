# Zero Launcher — Phase 11 UI Overhaul Changelog

## Preserved Boundary
- `LauncherHomeFragment.java` and `fragment_launcher_home.xml` remain **100% untouched** (`git diff` empty).

## Added Design System Artifacts & Tokens
- Added Obsidian Studio & Electric Violet color tokens (`zero_surface_elevated`, `zero_text_muted`, `zero_ok`, `zero_warn`, `zero_danger`) in `res/values/colors.xml`.
- Added unified `@style/ZeroAlertDialog` dialog theme (`CsAlertDialog` aliased cleanly) in `res/values/styles.xml`.
- Added shared UI drawables: `bg_zero_nav_rail_active.xml`, `bg_zero_nav_rail_idle.xml`, `bg_zero_row.xml`, `bg_zero_icon_well.xml`, `bg_zero_divider.xml`, `bg_zero_seek_progress.xml`, `bg_zero_seek_thumb.xml`, `bg_zero_stage_grid.xml`, and `bg_zero_dashed_violet.xml`.

## Rebuilt Settings Architecture (`LauncherPreferenceFragment` + Settings Studio Layouts)
- Replaced the single-column folded "Simple Settings" screen (`ss_*` chrome, hidden rail, black-text `ss_btn_primary`) with a responsive **Zero Settings Studio**:
  - **Landscape (`layout-land/fragment_custom_settings.xml`):** Fixed `220dp` Obsidian navigation rail + right detail workspace with instant in-place section switching (`switchCategoryInPlace`).
  - **Portrait (`layout/fragment_custom_settings.xml`):** Horizontal scrollable pill strip + grouped Obsidian/Violet cards.
- Restyled all Settings item layouts (`item_settings_category.xml`, `item_settings_nav_chip.xml`, `item_setting_toggle.xml`, `item_setting_slider.xml`, `item_setting_dropdown.xml`, `item_setting_button.xml`, `item_setting_option.xml`, `item_setting_category_card.xml`, `item_setting_presets.xml`, `item_setting_performance.xml`, `item_setting_theme_selector.xml`).
- Removed fake `"SOON"` telemetry boxes from `item_setting_performance.xml` and removed outdated `"CS intro"` copy from `"game_log_display_mode"`.
- Added direct **Zero Profiles**, **Zero Sync**, **Zero Diagnostics**, and **Zero Extensions** categories inside Settings Studio alongside `.zprofile` / `.zex` SAF pickers (`ZeroProfileDialogHelper.TransferHost`), while preserving 100% of existing `zero_launcher_settings` and `SharedSettings` keys.

## Rebuilt Cursor Editor (`CursorCustomizationFragment` & `fragment_cursor_customization.xml`)
- Rebuilt both portrait and landscape layouts into **Zero Cursor Studio** using Obsidian & Electric Violet tokens (eliminating legacy `pe4_*` chrome and lime `#A6FF3D` fallback).
- Added interactive **Stage Backdrop Switcher** (`Obsidian`, `Slate`, `Violet`) and **Hotspot Fine Calibration Controls** (`-X / +X / -Y / +Y / CENTER` + live coordinate readout) while keeping all `custom_cursor_*` keys, PNG uploads/exports, and pack selections intact.

## Remaining Screen Harmonization
- Harmonized `dialog_cs_exit_confirm.xml`, `dialog_cs_save_layout.xml`, `pk_card.xml`, `activity_runtime_setup.xml`, and `fragment_about.xml` onto Zero Obsidian/Violet surfaces while preserving upstream PojavLauncher, Amethyst, and Craft Studio Development Group attributions and GPLv3 compliance.
