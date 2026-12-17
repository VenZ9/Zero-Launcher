# Zero Design System

**Obsidian surfaces. Electric Violet accents.** A dark-first, touch-first design language for Zero Launcher.

This document describes the system as it is actually implemented, so it doubles as a contributor reference. Every value below is taken from the source, not aspirational.

---

## 1. Principles

1. **Dark by default.** The interface is built on near-black Obsidian surfaces with a single violet accent. There is no light theme to design around.
2. **One accent, used deliberately.** Violet marks *selection, focus and action*. Everything else is neutral. If everything glows, nothing does.
3. **Tokens, never raw hex.** Layouts reference `@color/zero_*`. Hard-coded colors are a bug.
4. **Hairlines, not shadows.** Depth is expressed with 1px translucent borders and surface steps (`bg` → `surface` → `surface_elevated`), not drop shadows.
5. **State-driven feedback.** Selection is carried by drawable state (`state_selected`), not by per-screen code.
6. **One motion language.** Every animation goes through `UiMotion` / `MotionSpec`, so a single user setting re-times the whole app.
7. **Touch first, controller and keyboard friendly.** Every interactive target is a real focusable view with a `contentDescription`.

---

## 2. Color

Defined in `app_pojavlauncher/src/main/res/values/colors.xml`.

### Core tokens

| Token | Value | Use |
|---|---|---|
| `zero_bg` | `#09090B` | App background, status/navigation bars |
| `zero_surface` | `#18181B` | Cards, sheets, rails, dialogs |
| `zero_surface_elevated` | `#202026` | Floating layers, popups, selected rows |
| `zero_border` | `#27272A` | Hairline outlines on neutral surfaces |
| `zero_accent` | `#7C3AED` | Primary violet: buttons, focus, selection |
| `zero_accent_light` | `#A78BFA` | Hover/highlight, chips, icons on dark |
| `zero_accent_dark` | `#6D28D9` | Pressed states, gradients |
| `zero_text_primary` | `#FFFFFF` | Headings, primary labels |
| `zero_text_secondary` | `#A0A5B0` | Body copy, subtitles |
| `zero_text_muted` | `#71717A` | Captions, disabled, timestamps |
| `zero_ok` | `#10B981` | Success, "SYNCED" badge |
| `zero_warn` | `#F59E0B` | Warnings, pending states |
| `zero_danger` | `#EF4444` | Destructive actions, errors |

### Rules

- **Surface ladder for elevation:** `zero_bg` (screen) → `zero_surface` (card) → `zero_surface_elevated` (popup/dialog). Never skip two steps for one layer.
- **Dividers** use `#1AFFFFFF` (10% white) via `colorDivider`, or `zero_border` on solid surfaces.
- **Violet is a spotlight:** accent for the active state, light violet for icon tints on dark, dark violet for pressed/gradient stops.
- **Semantic colors are single-purpose:** green = success, amber = warning/attention, red = destructive or error. They are never decorative.
- **Contrast:** body text on `zero_bg` is at least `zero_text_secondary`; `zero_text_muted` is for non-essential captions only.

---

## 3. Typography

### Families

| Family | Source | Use |
|---|---|---|
| **Zero Display** | `design/ZeroDisplay-Regular.ttf`, `res/font/zero_display.ttf` | Brand wordmark, hero titles, chip labels |
| **Sans (system)** | `sans` (Roboto on Android) | Everything: titles, body, dialogs, settings |
| **Minecraftia** | `res/font/minecraftia.ttf` | Minecraft-flavored labels and in-game chrome |
| **Noto Sans Bold** | `res/font/noto_sans_bold.ttf` | Emphasis where the system font is too thin |

### Scale and hierarchy

The launcher uses a recurring three-line header pattern:

```
KICKER       9.5sp  ·  uppercase  ·  letterSpacing 0.14  ·  zero_accent_light  ·  bold
Title        14–19sp · bold · zero_text_primary
Subtitle     11–11.5sp · zero_text_secondary
```

Other conventions:

- **Body / settings rows:** 13–13.5sp, `zero_text_primary` for labels, `zero_text_secondary` for descriptions.
- **Captions / metadata:** 10–11sp, `zero_text_muted`.
- **Badges and counters:** monospace, 10sp, uppercase (e.g. `SYNCED`, `LIVE`).
- **No custom font for long body text** — the system sans keeps CJK and fallback coverage correct.

---

## 4. Spacing, Shape & Elevation

- **Spacing scale:** `padding_tiny` → `padding_small` (2sdp) → `padding_medium` (4sdp) → `padding_large` (16sdp). Screens use 16dp horizontal padding; cards use 12–16dp internal padding.
- **Dock metrics:** rail width `56dp`, icon 44dp, gap 15dp.
- **Corners:** large rounded rectangles (cards, dialogs, sheets) and full pills for chips/buttons. Shape lives in drawables, named by role.
- **Hairline cards:** `bg_zero_card_1px`, `bg_zero_pill_1px`, `bg_zero_square_1px` = rounded shape + 1px stroke.
- **No elevation shadows.** Use the surface ladder and hairlines.

---

## 5. Components

### Navigation dock
`res/layout/include_lh_dock.xml` — a persistent left rail, 56dp wide, inside a `ScrollView` with a centered inner column (short landscape windows scroll instead of clipping). Items top to bottom:

**Home · Cursor · Skin Studio · Controls · About · Zero Profiles · Settings**

Selection uses `bg_hd_sidebar_item` with `state_selected`; icons tint via the `zero_dock_icon_tint` color state list. Wiring: `LauncherActivity.bindDockNavigation()`, `updateDockSelection()`, `setDockSelected()`, `animateDockEntrance()`.

### Surfaces

| Drawable | Role |
|---|---|
| `bg_zero_card` | Standard content card |
| `bg_zero_card_1px` | Hairline card |
| `bg_zero_card_featured` | Highlighted card |
| `bg_zero_hero_card` | Home hero |
| `bg_zero_pill_1px` / `bg_zero_pill_btn` / `bg_zero_pill_subtle` | Chips, pills, small buttons |
| `bg_zero_btn_primary` / `bg_zero_btn_purple_grad` / `bg_zero_btn_ghost` | Primary, gradient, and ghost actions |
| `bg_zero_icon_circle` / `bg_zero_icon_well` / `bg_zero_icon_square_48` | Icon containers |
| `bg_zero_nav_rail_active` / `bg_zero_nav_rail_idle` | Settings rail chips |
| `bg_zero_search_pill` / `bg_zero_server_input` | Inputs |
| `bg_zero_seek_progress` / `bg_zero_seek_thumb` | Sliders |

### Dialogs and sheets
- `ZeroAlertDialog` (theme overlay) is applied app-wide through `alertDialogTheme`: rounded graphite surface, fade-scale animation, violet primary buttons.
- `ui/CsConfirmDialog` for destructive confirmations (kicker · title · message · detail · danger action).
- `ui/CsPickerSheet` for bottom-sheet pickers.

### In-game chrome
The in-game menu uses the same tokens (`item_ingame_menu_card.xml`, `InGameMenuAdapter`), with icon tints in `zero_accent_light`.

---

## 6. Motion

Implementation: `UiMotion`, `MotionCurves`, `MotionSpec`, `MotionSpeed`, `MotionTransitions`.

### Curves (`MotionCurves`)

| Curve | Control points | Use |
|---|---|---|
| `STANDARD` | `(0.2, 0, 0, 1)` | Small utility changes |
| `STANDARD_DECELERATE` | `(0, 0, 0, 1)` | Elements entering |
| `STANDARD_ACCELERATE` | `(0.3, 0, 1, 1)` | Elements leaving |
| `EMPHASIZED` | `(0.05, 0.7, 0.1, 1)` | Screen-level movement |
| `EMPHASIZED_DECELERATE` | `(0.05, 0.7, 0.1, 1)` | Default screen entrance |
| `EMPHASIZED_ACCELERATE` | `(0.3, 0, 0.8, 0.15)` | Screen exit |
| `SPRING` | `(0.16, 1.15, 0.3, 1)` | Physical feedback, chips |
| `JELLY` | damped-elastic evaluator | Hero entrances |

### Durations (`MotionSpec`)

`SHORT 180ms` · `MEDIUM 300ms` · `LONG 450ms` · `EXTRA_LONG 600ms`.
List stagger: 34ms per item, capped at 320ms.

### User controls

All motion reads three preferences, so one setting re-times the entire UI:

- `launcher_animations` — `full` / `off` (off = every animation becomes instant)
- `launcher_animate_speed` — 50–200% (animation-speed multiplier)
- `launcher_animate_amplitude` — 0–10 (how far elements travel; 5 = designed distance)

### Rules

- **Transform and alpha only** (translate/scale/alpha), never animated layout sizes.
- Animations must **cancel safely** when a fragment is replaced.
- Entrances are short: 200–430ms feels responsive on low-end devices.
- `UiMotion.revealScreen(root)` gives every new screen the shared entrance, child cascade, and press feedback (`MotionAttach.attachAll`).

---

## 7. Layout & Navigation

- **One content container** (`container_fragment`) beside the dock; screens are fragments swapped with `Tools.swapFragment(...)`.
- **Two-pane on wide screens:** `layout-land/fragment_launcher.xml` hosts a `right_pane_container`; `layout-sw600dp/fragment_custom_settings.xml` puts the settings rail beside the content on tablets and unfolded foldables.
- **Immersive fullscreen** with cutout-safe padding (`LauncherPreferences.computeNotchSize`).
- **Landscape is the primary orientation**; portrait screens use `values-h420dp` and dedicated layouts where needed.

---

## 8. Implementation Checklist

**Do**
- Reference `@color/zero_*` tokens; reuse an existing `bg_zero_*` drawable before making one.
- Use the surface ladder + 1px hairlines for depth.
- Drive selection with drawable states.
- Route animation through `UiMotion` and durations through `MotionSpec`.
- Add `contentDescription` to icon-only controls.
- Keep body text in the system sans font; use Zero Display for short brand/heading text only.

**Don't**
- Hard-code hex colors in layouts or Java.
- Use accent violet for large surfaces or long text.
- Add drop shadows or animated layout sizes.
- Write per-screen animation timings that bypass `MotionSpeed`.
- Re-add utility circles to the Home top bar — secondary actions belong in the dock or settings.

---

## 9. File Map

| Area | File |
|---|---|
| Color tokens | `app_pojavlauncher/src/main/res/values/colors.xml` |
| Themes & dialog styles | `app_pojavlauncher/src/main/res/values/styles.xml` |
| Component drawables | `app_pojavlauncher/src/main/res/drawable/bg_zero_*.xml` |
| Display font | `design/ZeroDisplay-Regular.ttf`, `res/font/zero_display.ttf` |
| Spacing / dock metrics | `app_pojavlauncher/src/main/res/values/dimens.xml` |
| Motion | `java/net/kdt/pojavlaunch/UiMotion.java`, `utils/animation/*` |
| Dock | `res/layout/include_lh_dock.xml`, `LauncherActivity` |
| Design notes | `ZERO_ARCHITECTURE.md` §6, this document |
