# ZERO LAUNCHER — PHASE 11 DESIGN SYSTEM (`ZERO_UI_DESIGN_SYSTEM.md`)

## 1. Visual Direction
**Obsidian Studio & Electric Violet**: precision gaming instrument panel — deep matte obsidian surfaces (`#09090B`), crisp `1dp` structural hairlines (`#27272A`), calm hierarchy, high-contrast `#FFFFFF` typography (`@font/zero_display`), and purposeful Electric Violet (`#7C3AED` / `#A78BFA`) accents reserved for active state, focus indicators, and primary CTAs.

## 2. Core Color Tokens (`res/values/colors.xml`)
- **Canvas Background:** `@color/zero_bg` = `#09090B`
- **Primary Surface / Card / Rail:** `@color/zero_surface` = `#18181B`
- **Elevated Interactive Surface:** `@color/zero_surface_elevated` = `#202026`
- **Structural Hairline Border (`1dp`):** `@color/zero_border` = `#27272A`
- **Active Violet Border:** `#7C3AED` (strong selection) / `#4D7C3AED` (subtle focus tint)
- **Primary Brand Accent:** `@color/zero_accent` = `#7C3AED`
- **Soft / Interactive Highlight:** `@color/zero_accent_light` = `#A78BFA`
- **Pressed / Container Violet:** `@color/zero_accent_dark` = `#6D28D9`
- **Typography:** `@color/zero_text_primary` = `#FFFFFF`, `@color/zero_text_secondary` = `#A0A5B0`, muted caption `#71717A`
- **Semantic Status:**
  - Healthy / Ready: `#10B981` (tint `#1A10B981`)
  - Warning / Caution: `#F59E0B` (tint `#1AF59E0B`)
  - Error / Critical: `#EF4444` (tint `#1AEF4444`)

## 3. Shape, Spacing & Elevation Rules
- **Major Cards & Panels:** `16dp` corner radius, `1dp` `#27272A` border on `#18181B`, `0dp` heavy drop shadows (hierarchy built via contrast & borders).
- **Compact Action Pills / Ghost Buttons:** `12dp` corner radius (`bg_zero_btn_ghost`, `bg_zero_pill_1px`) with tactile press feedback (`UiMotion.pressFeedback`).
- **Primary Violet Gradient Buttons:** `bg_zero_btn_purple_grad` (`#7C3AED` -> `#6D28D9`), `12dp` corner radius, bold `#FFFFFF` label (`>= 13sp`, never low-contrast dark text on dark surfaces).
- **Modal Dialogs & Bottom Sheets:** `#18181B` surface, `20dp–24dp` corner radius, `1dp` `#27272A` stroke, unified `ZeroAlertDialog` styling.
- **Spacing Scale:** `4dp` micro, `8dp` tight row gap, `12dp` card gap, `16dp` section padding, `20dp–24dp` screen outer gutter.
- **Typography (`@font/zero_display`):**
  - Eyebrow label: `10sp` uppercase, `0.16` letter spacing, `#A78BFA`
  - Screen title: `20sp–24sp` bold `#FFFFFF`
  - Section title: `13sp` bold `#FFFFFF` / `0.06` letter spacing
  - Setting title: `15sp` `#FFFFFF`
  - Summary / helper: `12.5sp` `#A0A5B0`, `2dp` line spacing
  - Technical / numeric / `-Xmx` / coords: monospace `11sp–12sp` `#A78BFA`

## 4. Layout Architecture & Motion
- **Landscape-first & Portrait-capable:** Settings Studio presents a `220dp` fixed navigation rail + scrollable detail pane on landscape/tablets (`layout-land/fragment_custom_settings.xml`), and clean horizontal category pills + search + grouped cards on compact screens (`layout/fragment_custom_settings.xml`).
- **Cursor Studio:** Two-column stage in landscape (`layout-land/fragment_cursor_customization.xml`) and stacked preview + controls in portrait (`layout/fragment_cursor_customization.xml`).
- **Reduced Motion Compliance:** All new/updated UI respects `MotionSpeed.isEnabled()` cleanly and settles synchronously into full alpha/scale visibility with zero clipped off-screen states.
