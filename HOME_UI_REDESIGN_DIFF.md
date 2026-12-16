# Home Top Bar & Navigation Dock — Proposed Diffs (NOT APPLIED)

**Status:** review only. No source file has been modified.
**Scope:** `app_pojavlauncher/src/main/...` only.

Audited facts this proposal is based on:

- Top bar lives in `res/layout/fragment_launcher_home.xml` (`lh_account_chip`, `lh_top_actions`).
- The `?` button (`lh_btn_help`) opens `showHelpMenu()` → **About / Skin Studio / View Launch Logs**.
- The grid button (`lh_btn_app_grid`) opens `showAppGridMenu()` → **All Instances / Create New Profile / Browse resources / Open Game Folder**.
  (These two menus are easy to confuse — the About/Skins/Logs items are behind `?`, not the grid.)
- "Skin Studio" is `net.kdt.pojavlaunch.fragments.SkinLibraryOverviewFragment`.
- The persistent left dock is `res/layout/include_lh_dock.xml`, included by `activity_pojav_launcher.xml`, wired in `LauncherActivity.bindDockNavigation()` and driven by `updateDockSelection()` / `setDockSelected()` / `animateDockEntrance()` / `ensureDockItemsVisible()`.
- The dock already highlights via `bg_hd_sidebar_item` (`state_selected`) + `zero_dock_icon_tint`; `applyDockState()` sets `selected` on the container and children. No new drawable is needed.
- Account switching is untouched: `mAccountChip.setOnClickListener(v -> switchAccount())` stays as-is; the Logs button is a **sibling**, not a child of the chip.

---

## 0. Where every removed menu item goes

| Removed menu item | New home | Reached by |
|---|---|---|
| About Zero Launcher X | Left dock (already exists) | `lh_nav_about` |
| Skin Studio | Left dock (**new**) | `lh_nav_skin` |
| View Launch Logs | Top bar, next to account chip (**new**) | `lh_btn_logs` |
| All Instances | Manager card menu (already exists) | "Manage Instances" → `InstancePickerFragment` |
| Create New Profile | Manager card menu (**added row**) | `CreationTypeDialog.show(this)` |
| Browse Mods/Shaders/Packs/Worlds | Browse card (already exists) | `lh_action_browse` |
| Open Game Folder | Manager card menu (already exists) | "Open Game Folder" |

Net result: **no user-facing feature is lost** while both redundant top-right buttons disappear.

---

## 1. `app_pojavlauncher/src/main/res/values/strings_zero_home.xml`

```diff
--- a/app_pojavlauncher/src/main/res/values/strings_zero_home.xml
+++ b/app_pojavlauncher/src/main/res/values/strings_zero_home.xml
@@ -3,6 +3,7 @@
     <string name="zero_home_add_account">Add account</string>
     <string name="zero_home_notifications_cd">Notifications</string>
     <string name="zero_home_help_cd">Help</string>
     <string name="zero_home_apps_cd">Quick apps and tools</string>
+    <string name="zero_home_logs_cd">Launch logs</string>
     <string name="zero_home_hero_title">ZERO</string>
     <string name="zero_home_hero_subtitle">PLAY WITHOUT LIMITS</string>
```

`zero_home_help_cd` / `zero_home_apps_cd` become unused; they are left in place so localization files are untouched.

---

## 2. `app_pojavlauncher/src/main/res/layout/fragment_launcher_home.xml`

### 2a. Update the section comment

```diff
--- a/app_pojavlauncher/src/main/res/layout/fragment_launcher_home.xml
+++ b/app_pojavlauncher/src/main/res/layout/fragment_launcher_home.xml
@@ -45,7 +45,7 @@
                 android:paddingTop="14dp"
                 android:paddingBottom="16dp">
 
-                <!-- ═══ 1. TOP BAR: + Add account (Left) & 3 Utility Icon Buttons (Right) ═══ -->
+                <!-- ═══ 1. TOP BAR: Account + Launch Logs (Left) & Notifications (Right) ═══ -->
                 <LinearLayout
                     android:id="@+id/lh_account_chip"
                     android:layout_width="wrap_content"
```

### 2b. Add the Logs button next to the account chip

```diff
@@ -97,9 +97,25 @@
                         android:textStyle="bold"
                         android:visibility="gone"
                         tools:ignore="HardcodedText" />
                 </LinearLayout>
 
+                <ImageButton
+                    android:id="@+id/lh_btn_logs"
+                    android:layout_width="38dp"
+                    android:layout_height="38dp"
+                    android:layout_marginStart="8dp"
+                    android:background="@drawable/bg_zero_icon_circle"
+                    android:contentDescription="@string/zero_home_logs_cd"
+                    android:padding="9dp"
+                    android:scaleType="fitCenter"
+                    android:src="@drawable/ic_nav_logs"
+                    app:layout_constraintBottom_toBottomOf="@id/lh_account_chip"
+                    app:layout_constraintStart_toEndOf="@id/lh_account_chip"
+                    app:layout_constraintTop_toTopOf="@id/lh_account_chip"
+                    app:tint="@color/zero_text_secondary" />
+
                 <LinearLayout
                     android:id="@+id/lh_top_actions"
                     android:layout_width="wrap_content"
                     android:layout_height="40dp"
```

### 2c. Delete `?` (Help) and Grid buttons

```diff
@@ -118,30 +118,7 @@
                         android:scaleType="fitCenter"
                         android:src="@drawable/ic_zero_bell"
                         app:tint="@color/zero_text_secondary" />
 
-                    <ImageButton
-                        android:id="@+id/lh_btn_help"
-                        android:layout_width="38dp"
-                        android:layout_height="38dp"
-                        android:layout_marginStart="8dp"
-                        android:background="@drawable/bg_zero_icon_circle"
-                        android:contentDescription="@string/zero_home_help_cd"
-                        android:padding="9dp"
-                        android:scaleType="fitCenter"
-                        android:src="@drawable/ic_zero_help"
-                        app:tint="@color/zero_text_secondary" />
-
-                    <ImageButton
-                        android:id="@+id/lh_btn_app_grid"
-                        android:layout_width="38dp"
-                        android:layout_height="38dp"
-                        android:layout_marginStart="8dp"
-                        android:background="@drawable/bg_zero_icon_circle"
-                        android:contentDescription="@string/zero_home_apps_cd"
-                        android:padding="9dp"
-                        android:scaleType="fitCenter"
-                        android:src="@drawable/ic_zero_grid"
-                        app:tint="@color/zero_text_secondary" />
                 </LinearLayout>
 
                 <!-- ═══ 2. HERO SECTION (ZERO + Subtitle + Chips + 3D Purple Voxel Cubes) ═══ -->
```

`lh_top_actions` is left in place (still holds Notifications and keeps its top-right constraint). The chip's name `maxWidth="160dp"` plus the 38dp Logs button + 46dp gap stay within the top bar; on very narrow screens the chip can shrink via its existing `ellipsize="end"`.

---

## 3. `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/LauncherHomeFragment.java`

### 3a. Fields

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/LauncherHomeFragment.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/LauncherHomeFragment.java
@@ -115,8 +115,7 @@
     private View mActionBrowse;
     private View mActionManager;
     private View mBtnNotifications;
-    private View mBtnHelp;
-    private View mBtnAppGrid;
+    private View mBtnLogs;
     private View mPlayer;
     private SkinGLRenderer mRenderer;
     /** Delayed re-fetch budget when the character had to fall back to Steve. */
```

### 3b. `findViewById`

```diff
@@ -179,7 +179,6 @@
         mActionManager = view.findViewById(R.id.lh_action_manager);
         mBtnNotifications = view.findViewById(R.id.lh_btn_notifications);
-        mBtnHelp = view.findViewById(R.id.lh_btn_help);
-        mBtnAppGrid = view.findViewById(R.id.lh_btn_app_grid);
+        mBtnLogs = view.findViewById(R.id.lh_btn_logs);
         mHeroName = view.findViewById(R.id.lh_hero_name);
         mPlayer = view.findViewById(R.id.lh_player);
```

### 3c. Click listeners — Notifications stays, Help/Grid become Logs

```diff
@@ -212,24 +212,15 @@
-        // Top-right utility buttons: Notifications, Help, Quick App Grid
+        // Top bar: Notifications (right) + Launch Logs (left, next to the account chip)
         if (mBtnNotifications != null) {
             UiMotion.pressFeedback(mBtnNotifications);
             mBtnNotifications.setOnClickListener(v -> {
                 v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                 net.kdt.pojavlaunch.notifications.CsNotifier.openHistory(requireActivity());
             });
         }
-        if (mBtnHelp != null) {
-            UiMotion.pressFeedback(mBtnHelp);
-            mBtnHelp.setOnClickListener(v -> {
-                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
-                showHelpMenu(v);
-            });
-        }
-        if (mBtnAppGrid != null) {
-            UiMotion.pressFeedback(mBtnAppGrid);
-            mBtnAppGrid.setOnClickListener(v -> {
-                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
-                showAppGridMenu(v);
-            });
-        }
+        if (mBtnLogs != null) {
+            UiMotion.pressFeedback(mBtnLogs);
+            mBtnLogs.setOnClickListener(v -> {
+                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
+                openProfileLogs();
+            });
+        }
 
         // Profile selector triggers (Hero version chip + Action Row profile card)
```

The click body is the **exact existing** `openProfileLogs()` used by the old "View Launch Logs" row, so the profile-log resolution (`ProfileLogStore.forProfile(mPrimaryKey)` → `ProfileLogActivity`) is unchanged.

### 3d. Preserve "Create New Profile" in the Manager menu

```diff
@@ -1809,9 +1809,11 @@
         if (ctx == null) return;
         float dp = getResources().getDisplayMetrics().density;
 
         LinearLayout panel = createPopupPanel(ctx, dp);
+        panel.addView(menuRow(ctx, dp, R.drawable.ic_add, getString(R.string.zero_home_new_profile),
+                () -> CreationTypeDialog.show(this)));
         panel.addView(menuRow(ctx, dp, R.drawable.ic_zero_action_mods, "Manage Mods",
                 this::openManageMods));
         panel.addView(menuRow(ctx, dp, R.drawable.ic_layers, "Manage Instances",
                 () -> navigateTo(InstancePickerFragment.class, InstancePickerFragment.TAG, null)));
```

### 3e. Delete both popup builders (Part 4)

```diff
@@ -1759,37 +1759,4 @@
         presentAnchoredPopup(anchor, panel, Math.round(288 * dp));
     }
 
-    private void showHelpMenu(@NonNull View anchor) {
-        Context ctx = getContext();
-        if (ctx == null) return;
-        float dp = getResources().getDisplayMetrics().density;
-
-        LinearLayout panel = createPopupPanel(ctx, dp);
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_zero_nav_about, "About Zero Launcher X",
-                () -> navigateTo(AboutFragment.class, AboutFragment.TAG, null)));
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_profile_player, "Skin Studio",
-                () -> navigateTo(SkinLibraryOverviewFragment.class, SkinLibraryOverviewFragment.TAG, null)));
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_zero_action_logs, "View Launch Logs",
-                this::openProfileLogs));
-        presentAnchoredPopup(anchor, panel, Math.round(232 * dp));
-    }
-
-    private void showAppGridMenu(@NonNull View anchor) {
-        Context ctx = getContext();
-        if (ctx == null) return;
-        float dp = getResources().getDisplayMetrics().density;
-
-        LinearLayout panel = createPopupPanel(ctx, dp);
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_layers, "All Instances",
-                () -> navigateTo(InstancePickerFragment.class, InstancePickerFragment.TAG, null)));
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_add, getString(R.string.zero_home_new_profile),
-                () -> CreationTypeDialog.show(this)));
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_search,
-                "Browse Mods/Shaders/Packs and Worlds",
-                this::openBrowseMods));
-        panel.addView(menuRow(ctx, dp, R.drawable.ic_zero_action_folder, "Open Game Folder",
-                this::openGameFolder));
-        presentAnchoredPopup(anchor, panel, Math.round(240 * dp));
-    }
-
     private void showBrowseResourcesMenu(@NonNull View anchor) {
```

`showBrowseResourcesMenu()` and `showManagerMenu()` stay — they are anchored to the bottom Browse/Manager cards, not to the deleted top-right buttons.

---

## 4. `app_pojavlauncher/src/main/res/layout/include_lh_dock.xml`

New Skin Studio item, placed directly under Cursor (as requested).

```diff
--- a/app_pojavlauncher/src/main/res/layout/include_lh_dock.xml
+++ b/app_pojavlauncher/src/main/res/layout/include_lh_dock.xml
@@ -45,12 +45,33 @@
             android:contentDescription="Cursor"
             android:duplicateParentState="true"
             android:src="@drawable/ic_zero_nav_cursor"
             app:tint="@color/zero_dock_icon_tint" />
     </FrameLayout>
 
+    <FrameLayout
+        android:id="@+id/lh_nav_skin"
+        android:layout_width="@dimen/lh_dock_icon"
+        android:layout_height="@dimen/lh_dock_icon"
+        android:layout_marginTop="@dimen/lh_dock_gap"
+        android:background="@drawable/bg_hd_sidebar_item"
+        android:clickable="true"
+        android:focusable="true">
+
+        <ImageView
+            android:layout_width="@dimen/lh_dock_icon_inner"
+            android:layout_height="@dimen/lh_dock_icon_inner"
+            android:layout_gravity="center"
+            android:contentDescription="Skin Studio"
+            android:duplicateParentState="true"
+            android:src="@drawable/ic_nav_skin"
+            app:tint="@color/zero_dock_icon_tint" />
+    </FrameLayout>
+
     <FrameLayout
         android:id="@+id/lh_nav_controls"
         android:layout_width="@dimen/lh_dock_icon"
```

Violet active state is automatic: `bg_hd_sidebar_item` selects the gradient on `state_selected`, and `applyDockState()` propagates `selected` to the child `ImageView` (which flips `zero_dock_icon_tint` to white).

---

## 5. `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java`

### 5a. `bindDockNavigation()` — view, press feedback, tooltip, click, entrance animation

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java
@@ -380,39 +380,44 @@
     private void bindDockNavigation() {
         View home = findViewById(R.id.lh_nav_home);
         View cursor = findViewById(R.id.lh_nav_cursor);
+        View skin = findViewById(R.id.lh_nav_skin);
         View controls = findViewById(R.id.lh_nav_controls);
         View about = findViewById(R.id.lh_nav_about);
         View profiles = findViewById(R.id.lh_nav_profiles);
         View settings = findViewById(R.id.lh_nav_settings);
         if (home == null) return;   // layout without the dock
 
-        UiMotion.pressFeedback(home, cursor, controls, about, profiles, settings);
+        UiMotion.pressFeedback(home, cursor, skin, controls, about, profiles, settings);
         if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
             home.setTooltipText("Home");
             cursor.setTooltipText("Cursor customization");
+            skin.setTooltipText("Skin Studio");
             controls.setTooltipText("Custom controls");
             about.setTooltipText("About");
             profiles.setTooltipText("Zero Profiles");
             settings.setTooltipText("Settings");
         }
 
         home.setOnClickListener(v ->
                 Tools.swapFragment(this, net.kdt.pojavlaunch.fragments.LauncherHomeFragment.class,
                         "ROOT_HOME", null));
         cursor.setOnClickListener(v ->
                 Tools.swapFragment(this, net.kdt.pojavlaunch.fragments.CursorCustomizationFragment.class,
                         net.kdt.pojavlaunch.fragments.CursorCustomizationFragment.TAG, null));
+        skin.setOnClickListener(v ->
+                Tools.swapFragment(this, net.kdt.pojavlaunch.fragments.SkinLibraryOverviewFragment.class,
+                        net.kdt.pojavlaunch.fragments.SkinLibraryOverviewFragment.TAG, null));
         controls.setOnClickListener(v ->
                 startActivity(new Intent(this, CustomControlsActivity.class)));
         about.setOnClickListener(v -> Tools.swapFragment(this,
                 net.kdt.pojavlaunch.fragments.AboutFragment.class,
                 net.kdt.pojavlaunch.fragments.AboutFragment.TAG, null));
         profiles.setOnClickListener(v -> Tools.swapFragment(this,
                 net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment.class,
                 net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment.TAG, null));
         settings.setOnClickListener(v -> Tools.swapFragment(this,
                 net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment.class,
                 "SETTINGS_FRAGMENT", null));
 
-        animateDockEntrance(home, cursor, controls, about, profiles, settings);
+        animateDockEntrance(home, cursor, skin, controls, about, profiles, settings);
     }
```

### 5b. `ensureDockItemsVisible()` — never strand the new icon invisible

```diff
@@ -573,12 +573,13 @@
     private void ensureDockItemsVisible() {
         mDockEntranceActive = false;
         int[] ids = {
                 R.id.lh_nav_home,
                 R.id.lh_nav_cursor,
+                R.id.lh_nav_skin,
                 R.id.lh_nav_controls,
                 R.id.lh_nav_about,
                 R.id.lh_nav_profiles,
                 R.id.lh_nav_settings
         };
         for (int id : ids) {
             View item = findViewById(id);
```

### 5c. `updateDockSelection()` + `setDockSelected()` — highlight on Skin Studio

```diff
@@ -596,18 +596,20 @@
     private void updateDockSelection(@NonNull Fragment fragment) {
         setDockSelected(fragment instanceof net.kdt.pojavlaunch.fragments.LauncherHomeFragment,
                 fragment instanceof net.kdt.pojavlaunch.fragments.CursorCustomizationFragment,
+                fragment instanceof net.kdt.pojavlaunch.fragments.SkinLibraryOverviewFragment,
                 false,   // Control Customization is a separate full-screen activity
                 fragment instanceof net.kdt.pojavlaunch.fragments.AboutFragment,
                 fragment instanceof net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment,
                 fragment instanceof net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment);
     }
 
-    private void setDockSelected(boolean home, boolean cursor, boolean controls,
+    private void setDockSelected(boolean home, boolean cursor, boolean skin, boolean controls,
                                  boolean about, boolean profiles, boolean settings) {
         applyDockState(findViewById(R.id.lh_nav_home), home);
         applyDockState(findViewById(R.id.lh_nav_cursor), cursor);
+        applyDockState(findViewById(R.id.lh_nav_skin), skin);
         applyDockState(findViewById(R.id.lh_nav_controls), controls);
         applyDockState(findViewById(R.id.lh_nav_about), about);
         applyDockState(findViewById(R.id.lh_nav_profiles), profiles);
         applyDockState(findViewById(R.id.lh_nav_settings), settings);
     }
```

No other call sites of `setDockSelected` exist, so the signature change is contained.

---

## 6. Validation checklist after applying

1. `./gradlew :app_pojavlauncher:assembleDebug` — IDs resolve; no unused-field warnings.
2. Top-right shows **only the bell**; `?` and grid are gone.
3. Tapping the new left Logs icon with a profile that has **no** log shows the existing "No launch log available…" toast; with a log it opens `ProfileLogActivity` for the correct profile.
4. Account chip still opens the account switcher (tap chip, not the new button). Account name badge/type still render.
5. Dock shows 8 items; Skin Studio sits under Cursor; tapping it opens `SkinLibraryOverviewFragment` and the tile turns violet + icon white.
6. Back-navigation from Skin Studio re-highlights the correct dock item (`updateDockSelection`), including from Home/Cursor.
7. Manager card still offers Manage Mods, Manage Instances, renderer, options, folder, logs — plus the new **Create New Profile** row.
8. Release build (`assembleRelease`) still starts, since no reflective/`@Keep` surface changed.

---

## 7. ⚠ Dock height budget (please read before applying)

The dock is a plain vertical `LinearLayout` (not scrollable). Current metrics:

| Config | 6 items (now) | 7 items (after) |
|---|---|---|
| default: 44dp icon, 15dp gap, 8dp pad | 355dp | **473dp** |
| `values-h420dp`: 46dp, 10dp, 10dp | 376dp | **458dp** |

The `values-h420dp` config only applies at **height ≥ 420dp**, and the default is used for shorter landscape windows. So a 7th icon can clip on short landscape screens (and is already marginal at 360–411dp).

Two options — pick one when applying:

- **A (visual-preserving, recommended):** wrap the dock items in a `ScrollView` so the rail scrolls when content exceeds the window. This is the only option that fits 8 items on a 360dp-high landscape without shrinking icons.
- **B (minimal):** tighten dimensions for compact heights. Example (not required for the core task):

```diff
--- a/app_pojavlauncher/src/main/res/values-h420dp/dimens.xml
+++ b/app_pojavlauncher/src/main/res/values-h420dp/dimens.xml
@@ -4,5 +4,5 @@
-    <dimen name="lh_dock_icon">46dp</dimen>
-    <dimen name="lh_dock_icon_inner">24dp</dimen>
-    <dimen name="lh_dock_gap">10dp</dimen>
+    <dimen name="lh_dock_icon">42dp</dimen>
+    <dimen name="lh_dock_icon_inner">22dp</dimen>
+    <dimen name="lh_dock_gap">4dp</dimen>
     <dimen name="lh_dock_pad_v">10dp</dimen>
     <dimen name="lh_dock_width">58dp</dimen>
```

(B above yields ~376dp in the compact config but still does not fix sub-420dp landscape; hence A is recommended.)

---

## Notes / risks

- Deleting `showAppGridMenu` without the Manager-menu addition would silently drop **Create New Profile**; this proposal moves that row instead of losing it.
- Keeping `showManagerMenu`'s existing "View Launch Logs" row is intentional — it is a contextual shortcut, not the removed top-right dropdown. Remove it too if you want a single logs entry point.
- `ic_zero_help`, `ic_zero_grid`, `zero_home_help_cd`, `zero_home_apps_cd` become unused; left in place to keep the diff focused and avoid touching localization resources.
