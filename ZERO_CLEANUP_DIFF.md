# Zero Extensions / Diagnostics Removal — Planned Diff

**Status: NOT applied.** Per the “show the diff BEFORE applying” instruction, this change set was built in a temporary detached worktree, the diff was generated, and the worktree was removed. The main working tree is untouched (`git status` is clean).

**Verification:** The Gradle compile could not be completed because this environment has no Android SDK / `local.properties`:

```
SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable...
```

So the changes below are prepared but **not compile-verified**.

---

## Planned change set

`27 files changed, 9 insertions(+), 4669 deletions(-)`

### Deleted

- Entire `zero/diagnostics/` package: 8 production files
- Entire `zero/extensions/` package: 6 production files
- `fragments/ExtensionsTabFragment.java`
- Entire `src/test/.../zero/diagnostics/` package: 2 tests
- Entire `src/test/.../zero/extensions/` package: 1 test
- Diagnostics/extension portions of `ZeroIntegrationWorkflowsTest.java` (Profiles/Sync workflows preserved)

### Modified

- `PojavApplication.java`
- `MainActivity.java`
- `LauncherPreferenceFragment.java`
- `LauncherActivity.java`
- `ProfileEditorFragment.java`
- `ZeroProfilesTabFragment.java`
- `zero/profiles/ZeroProfileDialogHelper.java`
- `res/layout/include_lh_dock.xml`
- `ZeroIntegrationWorkflowsTest.java`

> Important correction to step 4: `zero.profiles` and `zero.sync` do **not** reference `ZeroDiagnosticsLogBridge`. They reference `ZeroOperationLog`, which lives in `zero/core/` and is **not** being deleted. Therefore no logging replacements were needed, and they were not degraded to `Log.d`.

---

## 1. `PojavApplication.java` + `MainActivity.java`

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java
@@ -98,7 +98,6 @@ public class MainActivity extends BaseActivity implements ControlButtonMenuListe
     private LoggerView loggerView;
     /** Phase 8: left-side mini boot log (auto-hides on the first presented frame). */
     private net.kdt.pojavlaunch.launch.BootLogOverlay mBootLog;
-    @androidx.annotation.Nullable private Logger.eventLogListener mZeroDiagListener;
     private DrawerLayout drawerLayout;
@@ -258,11 +257,6 @@ public class MainActivity extends BaseActivity implements ControlButtonMenuListe
             Logger.begin(latestLogFile.getAbsolutePath());
-            try {
-                String pKey = getIntent() != null ? getIntent().getStringExtra(EXTRA_PROFILE_KEY) : null;
-                mZeroDiagListener = net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticsLogBridge
-                        .attachGameLoggerHook(this, pKey, null);
-            } catch (Throwable ignored) {}
             // FIXME: is it safe for multi thread?
@@ -479,10 +473,6 @@ public class MainActivity extends BaseActivity implements ControlButtonMenuListe
         if (minecraftGLView != null) minecraftGLView.releaseHostResources();
-        if (mZeroDiagListener != null) {
-            Logger.removeLogListener(mZeroDiagListener);
-            mZeroDiagListener = null;
-        }
         CallbackBridge.removeGrabListener(touchpad);

diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/PojavApplication.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/PojavApplication.java
@@ -181,9 +181,6 @@ public class PojavApplication extends Application {
 			net.kdt.pojavlaunch.performance.GameSessionState.refreshNow(this);
-			try {
-				net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticsLogBridge.installLauncherHooks(this);
-			} catch (Throwable ignored) {}
 			if (!net.kdt.pojavlaunch.performance.GameSessionState.isGameActiveCached())
 				AsyncAssetManager.unpackRuntime(getAssets());
```

---

## 2. `LauncherPreferenceFragment.java`

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/prefs/screens/LauncherPreferenceFragment.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/prefs/screens/LauncherPreferenceFragment.java
@@ -71,8 +71,7 @@ import fr.spse.gamepad_remapper.Remapper;
 public class LauncherPreferenceFragment extends Fragment
-        implements net.kdt.pojavlaunch.zero.profiles.ZeroProfileDialogHelper.TransferHost,
-        net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper.InstallHost {
+        implements net.kdt.pojavlaunch.zero.profiles.ZeroProfileDialogHelper.TransferHost {
@@ -96,7 +95,7 @@ public class LauncherPreferenceFragment extends Fragment
     private static final String[] ALL_CATEGORIES = {
             "General", "Appearance", "Performance", "Java Runtime", "Video & Graphics",
             "Controls", "Audio", "Account", "Zero Sync",
-            "Zero Diagnostics", "Maintenance", "Miscellaneous", "Sponsors"};
+            "Maintenance", "Miscellaneous", "Sponsors"};
@@ -200,14 +199,6 @@ public class LauncherPreferenceFragment extends Fragment
-    private final ActivityResultLauncher<String[]> mPickZexLauncher =
-            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
-                if (uri != null) {
-                    net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper.performInstallFromUri(
-                            requireContext(), uri);
-                }
-            });
-
@@ -221,11 +212,6 @@ public class LauncherPreferenceFragment extends Fragment
-    @Override
-    public void onRequestPickZexPackage() {
-        mPickZexLauncher.launch(new String[]{"*/*"});
-    }
-
@@ -429,9 +415,7 @@ public class LauncherPreferenceFragment extends Fragment
             case "Zero Profiles":
-            case "Zero Sync":
-            case "Zero Extensions": return R.drawable.ic_zero_database;
-            case "Zero Diagnostics": return R.drawable.ic_zero_action_logs;
+            case "Zero Sync": return R.drawable.ic_zero_database;
@@ -600,8 +584,6 @@ public class LauncherPreferenceFragment extends Fragment
             case "Zero Sync": return "Zero Sync";
-            case "Zero Diagnostics": return "Diagnostics";
-            case "Zero Extensions": return "Extensions";
@@ -618,10 +600,6 @@ public class LauncherPreferenceFragment extends Fragment
             case "Zero Sync":
                 return "Offline LAN pairing, delta sync, explicit conflict resolution & rollback";
-            case "Zero Diagnostics":
-                return "Health inspection, launch timelines, crash analysis, safe repair & reports";
-            case "Zero Extensions":
-                return "Signed declarative .zex themes & configuration packs";
@@ -704,8 +682,6 @@ public class LauncherPreferenceFragment extends Fragment
         rootItems.add(new SettingItem("cat_zero_sync", SettingItem.TYPE_CATEGORY_LINK,
                 "Zero Sync", "Offline local network transfer, conflict resolution & rollback", "Zero Sync"));
-        rootItems.add(new SettingItem("cat_zero_diagnostics", SettingItem.TYPE_CATEGORY_LINK,
-                "Zero Diagnostics", "Health checks, launch timelines, repair center & redacted reports", "Zero Diagnostics"));
@@ -962,32 +938,6 @@ public class LauncherPreferenceFragment extends Fragment
                 categories.add(new SettingCategory("Zero Sync", zsItems));
                 return;
             }
-            case "Zero Diagnostics": {
-                List<SettingItem> zdItems = new ArrayList<>();
-                zdItems.add(new SettingItem("zd_open_hub", SettingItem.TYPE_ACTION,
-                        "Open Diagnostics & Repair Hub",
-                        "Inspect filtered logs, launch timelines, failure analysis, safe repair center, and export redacted bundles",
-                        null).setAction(() -> net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticsDialogHelper.showDiagnosticsHub(requireContext())));
-                zdItems.add(new SettingItem("zd_privacy_note", SettingItem.TYPE_INFO,
-                        "Automatic Secret Redaction",
-                        "All logs and shareable diagnostic reports strip OAuth tokens, auth headers, and private device paths before disk write.",
-                        null));
-                categories.add(new SettingCategory("Zero Diagnostics", zdItems));
-                return;
-            }
-            case "Zero Extensions": {
-                List<SettingItem> zeItems = new ArrayList<>();
-                zeItems.add(new SettingItem("ze_open_hub", SettingItem.TYPE_ACTION,
-                        "Manage Installed Extensions (.zex)",
-                        "Inspect trust signatures, enable/disable themes & presets, quarantine or roll back extensions",
-                        null).setAction(() -> net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper.showExtensionsHub(requireContext(), this)));
-                zeItems.add(new SettingItem("ze_install_local", SettingItem.TYPE_ACTION,
-                        "Install Local .zex Extension Package",
-                        "Verify SHA-256 & ECDSA/RSA signatures; executable scripts/DEX payloads are blocked unconditionally",
-                        null).setAction(this::onRequestPickZexPackage));
-                categories.add(new SettingCategory("Zero Extensions", zeItems));
-                return;
-            }
             case "Advanced": {
```

Zero Profiles and Zero Sync blocks were left exactly intact.

---

## 3. Additional compile-safety changes required by the deletion

These were not explicitly listed, but leaving them would break compilation/UI:

```diff
LauncherActivity.java
- removed Extensions dock view, tooltip, click listener, entrance arg, visibility id, selection flag
include_lh_dock.xml
- removed the lh_nav_extensions dock button entirely
ProfileEditorFragment.java
- removed mPickZexLauncher and its .zex picker implementation
ZeroProfilesTabFragment.java
- removed empty onRequestPickZexPackage override
zero/profiles/ZeroProfileDialogHelper.java
- removed onRequestPickZexPackage from TransferHost
- removed "Zero Diagnostics & Timeline" and "Zero Extensions (.zex)" menu entries/cases
```

`ZeroIntegrationWorkflowsTest.java` was preserved for Profiles/Sync: only the diagnostics/extension imports, workflow 3, diagnostics assertions in workflow 1, and the `.zex` helper were removed.

---

## 4. Detailed diffs for the additional files

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/LauncherActivity.java
@@ -383,18 +383,16 @@ public class LauncherActivity extends BaseActivity {
         View controls = findViewById(R.id.lh_nav_controls);
         View about = findViewById(R.id.lh_nav_about);
         View profiles = findViewById(R.id.lh_nav_profiles);
-        View extensions = findViewById(R.id.lh_nav_extensions);
         View settings = findViewById(R.id.lh_nav_settings);
         if (home == null) return;   // layout without the dock
 
-        UiMotion.pressFeedback(home, cursor, controls, about, profiles, extensions, settings);
+        UiMotion.pressFeedback(home, cursor, controls, about, profiles, settings);
         if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
             home.setTooltipText("Home");
             cursor.setTooltipText("Cursor customization");
             controls.setTooltipText("Custom controls");
             about.setTooltipText("About");
             profiles.setTooltipText("Zero Profiles");
-            extensions.setTooltipText("Extensions");
             settings.setTooltipText("Settings");
         }
@@ -412,14 +410,11 @@ public class LauncherActivity extends BaseActivity {
         profiles.setOnClickListener(v -> Tools.swapFragment(this,
                 net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment.class,
                 net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment.TAG, null));
-        extensions.setOnClickListener(v -> Tools.swapFragment(this,
-                net.kdt.pojavlaunch.fragments.ExtensionsTabFragment.class,
-                net.kdt.pojavlaunch.fragments.ExtensionsTabFragment.TAG, null));
         settings.setOnClickListener(v -> Tools.swapFragment(this,
                 net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment.class,
                 "SETTINGS_FRAGMENT", null));
 
-        animateDockEntrance(home, cursor, controls, about, profiles, extensions, settings);
+        animateDockEntrance(home, cursor, controls, about, profiles, settings);
     }
@@ -583,7 +578,6 @@ public class LauncherActivity extends BaseActivity {
                 R.id.lh_nav_controls,
                 R.id.lh_nav_about,
                 R.id.lh_nav_profiles,
-                R.id.lh_nav_extensions,
                 R.id.lh_nav_settings
         };
@@ -605,18 +599,16 @@ public class LauncherActivity extends BaseActivity {
                 false,   // Control Customization is a separate full-screen activity
                 fragment instanceof net.kdt.pojavlaunch.fragments.AboutFragment,
                 fragment instanceof net.kdt.pojavlaunch.fragments.ZeroProfilesTabFragment,
-                fragment instanceof net.kdt.pojavlaunch.fragments.ExtensionsTabFragment,
                 fragment instanceof net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment);
     }
 
     private void setDockSelected(boolean home, boolean cursor, boolean controls,
-                                 boolean about, boolean profiles, boolean extensions, boolean settings) {
+                                 boolean about, boolean profiles, boolean settings) {
         applyDockState(findViewById(R.id.lh_nav_home), home);
         applyDockState(findViewById(R.id.lh_nav_cursor), cursor);
         applyDockState(findViewById(R.id.lh_nav_controls), controls);
         applyDockState(findViewById(R.id.lh_nav_about), about);
         applyDockState(findViewById(R.id.lh_nav_profiles), profiles);
-        applyDockState(findViewById(R.id.lh_nav_extensions), extensions);
         applyDockState(findViewById(R.id.lh_nav_settings), settings);
     }

diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
@@ -195,15 +195,6 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
                 }
             }
     );
-    private final ActivityResultLauncher<String[]> mPickZexLauncher = registerForActivityResult(
-            new ActivityResultContracts.OpenDocument(),
-            uri -> {
-                if (uri != null && getContext() != null) {
-                    net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper.handlePickedZexUri(
-                            requireContext(), uri);
-                }
-            }
-    );
 
     /** GIF-aware background picker: GIFs stay animated, everything else is cropped. */
@@ -714,11 +705,6 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
                             public void onRequestImportZProfile() {
                                 mImportZeroProfileLauncher.launch(new String[]{"*/*"});
                             }
-
-                            @Override
-                            public void onRequestPickZexPackage() {
-                                mPickZexLauncher.launch(new String[]{"*/*"});
-                            }
                         }
                 );
             });

diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ZeroProfilesTabFragment.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ZeroProfilesTabFragment.java
@@ -112,7 +112,6 @@ public final class ZeroProfilesTabFragment extends Fragment implements ZeroProfi
     @Override public void onRequestImportZProfile() {
         IntentLauncher.openDocument(this, REQUEST_IMPORT);
     }
-    @Override public void onRequestPickZexPackage() {}
 
     @Override public void onActivityResult(int requestCode, int resultCode, @Nullable android.content.Intent data) {

diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/profiles/ZeroProfileDialogHelper.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/zero/profiles/ZeroProfileDialogHelper.java
@@ -37,7 +37,6 @@ public final class ZeroProfileDialogHelper {
     public interface TransferHost {
         void onRequestExportZProfile(@NonNull String profileId, @NonNull ZProfileArchiveService.ExportMode mode);
         void onRequestImportZProfile();
-        void onRequestPickZexPackage();
     }
@@ -55,9 +54,7 @@ public final class ZeroProfileDialogHelper {
                 "Browse Saved Zero Profiles (" + count + ")",
                 "Import .zprofile Archive",
                 "Restore Last Instance Pre-Apply Backup",
-                "Zero Sync (Local LAN Transfer)",
-                "Zero Diagnostics & Timeline",
-                "Zero Extensions (.zex)"
+                "Zero Sync (Local LAN Transfer)"
         };
@@ -79,13 +76,6 @@ public final class ZeroProfileDialogHelper {
                         case 4:
                             net.kdt.pojavlaunch.zero.sync.ZeroSyncDialogHelper.showSyncHub(context);
                             break;
-                        case 5:
-                            net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticsDialogHelper.showDiagnosticsHub(context);
-                            break;
-                        case 6:
-                            net.kdt.pojavlaunch.zero.extensions.ZeroExtensionDialogHelper.showExtensionsHub(
-                                    context, transferHost::onRequestPickZexPackage);
-                            break;
                     }
                 })
                 .setNegativeButton("Close", null)

diff --git a/app_pojavlauncher/src/main/res/layout/include_lh_dock.xml b/app_pojavlauncher/src/main/res/layout/include_lh_dock.xml
@@ -104,24 +104,6 @@
             app:tint="@color/zero_dock_icon_tint" />
     </FrameLayout>
 
-    <FrameLayout
-        android:id="@+id/lh_nav_extensions"
-        android:layout_width="@dimen/lh_dock_icon"
-        android:layout_height="@dimen/lh_dock_icon"
-        android:layout_marginTop="@dimen/lh_dock_gap"
-        android:background="@drawable/bg_hd_sidebar_item"
-        android:clickable="true"
-        android:focusable="true">
-        <ImageView
-            android:layout_width="@dimen/lh_dock_icon_inner"
-            android:layout_height="@dimen/lh_dock_icon_inner"
-            android:layout_gravity="center"
-            android:contentDescription="Extensions"
-            android:duplicateParentState="true"
-            android:src="@drawable/ic_zero_database"
-            app:tint="@color/zero_dock_icon_tint" />
-    </FrameLayout>
-
     <FrameLayout
         android:id="@+id/lh_nav_settings"
```

---

## 5. Next step

Apply this exact change set to `~/Zero-Launcher`, then run:

```bash
cd ~/Zero-Launcher && ./gradlew :app_pojavlauncher:compileDebugJavaWithJavac
```

Compile verification will still require an Android SDK path (`ANDROID_HOME` or `local.properties`) in this environment.
