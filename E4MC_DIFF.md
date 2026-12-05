# e4mc LAN Hosting — Planned Change

**Status: NOT applied.** Prepared in a temporary detached worktree from commit `c1244e3`.
The main `~/Zero-Launcher` working tree is untouched.

**Files:**

- Modified: `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/value/launcherprofiles/MinecraftProfile.java`
- Modified: `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java`
- Modified: `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java`
- Modified: `app_pojavlauncher/src/main/res/layout/fragment_profile_editor.xml`
- Modified: `app_pojavlauncher/src/main/res/layout-land/fragment_profile_editor.xml`
- Modified: `app_pojavlauncher/src/main/res/values/strings.xml` (new UI strings)

## Diff: MinecraftProfile.java

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/value/launcherprofiles/MinecraftProfile.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/value/launcherprofiles/MinecraftProfile.java
index a32a43e..a59aa98 100644
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/value/launcherprofiles/MinecraftProfile.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/value/launcherprofiles/MinecraftProfile.java
@@ -41,6 +41,9 @@ public class MinecraftProfile {
     public long favoriteOrder = Long.MAX_VALUE;
     public long normalOrder = Long.MAX_VALUE;
 
+    /** Opt-in e4mc LAN hosting: injects the bundled e4mc agent on launch. */
+    public boolean enableE4mc = false;
+
 
 	public static MinecraftProfile createTemplate(){
 		MinecraftProfile TEMPLATE = new MinecraftProfile();
@@ -81,6 +84,7 @@ public class MinecraftProfile {
         favorite = profile.favorite;
         favoriteOrder = profile.favoriteOrder;
         normalOrder = profile.normalOrder;
+        enableE4mc = profile.enableE4mc;
 	}
 
 	/**
```

## Diff: ProfileEditorFragment.java

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
index 13667e3..94a328f 100644
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
@@ -34,6 +34,7 @@ import android.widget.ImageButton;
 import androidx.activity.result.ActivityResultLauncher;
 import androidx.annotation.NonNull;
 import androidx.annotation.Nullable;
+import androidx.appcompat.widget.SwitchCompat;
 import androidx.fragment.app.Fragment;
 import androidx.recyclerview.widget.LinearLayoutManager;
 import androidx.recyclerview.widget.RecyclerView;
@@ -89,6 +90,7 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
     // Phase 9: visible picker fields (the Spinners above stay as invisible state holders)
     private View mRuntimeField, mRendererField;
     private TextView mRuntimeGlyph, mRuntimeTitle, mRuntimeMeta, mRendererGlyph, mRendererTitle, mRendererMeta;
+    private SwitchCompat mE4mcSwitch;
     private List<Runtime> mRuntimeList;
     private List<String> mRendererLabels;
     private EditText mDefaultName, mDefaultJvmArgument;
@@ -520,6 +522,8 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
                 .trim();
         mTempProfile.gameDir = mDefaultPath.getText().toString();
 
+        if (mE4mcSwitch != null) mTempProfile.enableE4mc = mE4mcSwitch.isChecked();
+
         if(mTempProfile.controlFile != null && mTempProfile.controlFile.isEmpty()) mTempProfile.controlFile = null;
         if(mTempProfile.javaArgs != null && mTempProfile.javaArgs.isEmpty()) mTempProfile.javaArgs = null;
         if(mTempProfile.gameDir != null && mTempProfile.gameDir.isEmpty()) mTempProfile.gameDir = null;
@@ -935,6 +939,7 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
         mDefaultName.setText(mTempProfile.name);
         mDefaultPath.setText(mTempProfile.gameDir == null ? "" : mTempProfile.gameDir);
         mDefaultControl.setText(mTempProfile.controlFile == null ? "" : mTempProfile.controlFile);
+        if (mE4mcSwitch != null) mE4mcSwitch.setChecked(mTempProfile.enableE4mc);
 
         // Per-profile background banner preview. Remote/default GIF URLs are
         // valid backgrounds too; the old data:-only gate left the hero black.
@@ -1067,6 +1072,7 @@ public class ProfileEditorFragment extends Fragment implements CropperUtils.Crop
         mRendererGlyph = view.findViewById(R.id.vprof_renderer_glyph);
         mRendererTitle = view.findViewById(R.id.vprof_renderer_title);
         mRendererMeta = view.findViewById(R.id.vprof_renderer_meta);
+        mE4mcSwitch = view.findViewById(R.id.vprof_editor_e4mc_switch);
         if (mRuntimeField != null) {
             net.kdt.pojavlaunch.UiMotion.pressFeedback(mRuntimeField);
             mRuntimeField.setOnClickListener(v -> openRuntimePicker());
```

## Diff: JREUtils.java

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
index a3ee6ec..ae0141c 100644
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
@@ -574,6 +574,28 @@ public class JREUtils {
         // Adds/changes methods for compatibility
         userArgs.add("-javaagent:"+new File(Tools.DIR_DATA,"methods_injector_agent/methods_injector_agent.jar").getAbsolutePath());
 
+        // e4mc LAN hosting: opt-in per-profile agent injection. Any failure is
+        // non-fatal — the game must still launch without LAN hosting.
+        try {
+            MinecraftProfile activeProfile = LauncherProfiles.getCurrentProfile();
+            if (activeProfile != null && activeProfile.enableE4mc) {
+                File e4mcJar = new File(Tools.DIR_DATA, "e4mc-agent.jar");
+                if (!e4mcJar.exists()) {
+                    Tools.copyAssetFile(activity, "components/e4mc-agent/MasterixE4mcAgent.jar",
+                            Tools.DIR_DATA, "e4mc-agent.jar", true);
+                }
+                if (e4mcJar.exists()) {
+                    userArgs.add("-javaagent:" + e4mcJar.getAbsolutePath());
+                    Logger.appendToLog("e4mc: Agent enabled");
+                } else {
+                    Logger.appendToLog("e4mc: Failed to load agent");
+                }
+            }
+        } catch (Throwable t) {
+            Logger.appendToLog("e4mc: Failed to load agent");
+            Log.w("JREUtils", "e4mc agent injection failed", t);
+        }
+
         // === STEP 4: Add authlib-injector BEFORE JVMArgs (which contains main class + game args) ===
         File authlibFile = new File(Tools.DIR_DATA, "authlib-injector/authlib-injector.jar");
         if (!authlibFile.exists()) {
```

## Diff: layout/fragment_profile_editor.xml (portrait)

```diff
diff --git a/app_pojavlauncher/src/main/res/layout/fragment_profile_editor.xml b/app_pojavlauncher/src/main/res/layout/fragment_profile_editor.xml
index e3a8ec9..9aaa8bb 100644
--- a/app_pojavlauncher/src/main/res/layout/fragment_profile_editor.xml
+++ b/app_pojavlauncher/src/main/res/layout/fragment_profile_editor.xml
@@ -596,6 +596,49 @@
                             android:textStyle="bold" />
                     </LinearLayout>
                 </FrameLayout>
+
+                <!-- e4mc LAN hosting -->
+                <LinearLayout
+                    android:layout_width="match_parent"
+                    android:layout_height="wrap_content"
+                    android:layout_marginTop="14dp"
+                    android:background="@drawable/bg_zero_ripple_card"
+                    android:gravity="center_vertical"
+                    android:orientation="horizontal"
+                    android:paddingStart="12dp"
+                    android:paddingTop="10dp"
+                    android:paddingEnd="12dp"
+                    android:paddingBottom="10dp">
+
+                    <LinearLayout
+                        android:layout_width="0dp"
+                        android:layout_height="wrap_content"
+                        android:layout_weight="1"
+                        android:orientation="vertical">
+
+                        <TextView
+                            android:layout_width="match_parent"
+                            android:layout_height="wrap_content"
+                            android:text="@string/e4mc_enable"
+                            android:textColor="@color/zero_text_primary"
+                            android:textSize="14sp" />
+
+                        <TextView
+                            android:layout_width="match_parent"
+                            android:layout_height="wrap_content"
+                            android:layout_marginTop="2dp"
+                            android:text="@string/e4mc_enable_desc"
+                            android:textColor="@color/zero_text_secondary"
+                            android:textSize="11sp" />
+                    </LinearLayout>
+
+                    <androidx.appcompat.widget.SwitchCompat
+                        android:id="@+id/vprof_editor_e4mc_switch"
+                        android:layout_width="wrap_content"
+                        android:layout_height="wrap_content"
+                        app:thumbTint="@color/switch_thumb_selector"
+                        app:trackTint="@color/switch_track_selector" />
+                </LinearLayout>
             </LinearLayout>
 
             <!-- ══ MODS ══ -->
```

## Diff: layout-land/fragment_profile_editor.xml (landscape)

```diff
diff --git a/app_pojavlauncher/src/main/res/layout-land/fragment_profile_editor.xml b/app_pojavlauncher/src/main/res/layout-land/fragment_profile_editor.xml
index e9c4de9..91ed029 100644
--- a/app_pojavlauncher/src/main/res/layout-land/fragment_profile_editor.xml
+++ b/app_pojavlauncher/src/main/res/layout-land/fragment_profile_editor.xml
@@ -630,6 +630,49 @@
                                 android:textStyle="bold" />
                         </LinearLayout>
                     </FrameLayout>
+
+                    <!-- e4mc LAN hosting -->
+                    <LinearLayout
+                        android:layout_width="match_parent"
+                        android:layout_height="wrap_content"
+                        android:layout_marginTop="14dp"
+                        android:background="@drawable/bg_zero_ripple_card"
+                        android:gravity="center_vertical"
+                        android:orientation="horizontal"
+                        android:paddingStart="12dp"
+                        android:paddingTop="10dp"
+                        android:paddingEnd="12dp"
+                        android:paddingBottom="10dp">
+
+                        <LinearLayout
+                            android:layout_width="0dp"
+                            android:layout_height="wrap_content"
+                            android:layout_weight="1"
+                            android:orientation="vertical">
+
+                            <TextView
+                                android:layout_width="match_parent"
+                                android:layout_height="wrap_content"
+                                android:text="@string/e4mc_enable"
+                                android:textColor="@color/zero_text_primary"
+                                android:textSize="14sp" />
+
+                            <TextView
+                                android:layout_width="match_parent"
+                                android:layout_height="wrap_content"
+                                android:layout_marginTop="2dp"
+                                android:text="@string/e4mc_enable_desc"
+                                android:textColor="@color/zero_text_secondary"
+                                android:textSize="11sp" />
+                        </LinearLayout>
+
+                        <androidx.appcompat.widget.SwitchCompat
+                            android:id="@+id/vprof_editor_e4mc_switch"
+                            android:layout_width="wrap_content"
+                            android:layout_height="wrap_content"
+                            app:thumbTint="@color/switch_thumb_selector"
+                            app:trackTint="@color/switch_track_selector" />
+                    </LinearLayout>
                 </LinearLayout>
 
                 <!-- ══ MODS ══ -->
```

## Diff: values/strings.xml

```diff
diff --git a/app_pojavlauncher/src/main/res/values/strings.xml b/app_pojavlauncher/src/main/res/values/strings.xml
index 64c35e8..c3e715a 100644
--- a/app_pojavlauncher/src/main/res/values/strings.xml
+++ b/app_pojavlauncher/src/main/res/values/strings.xml
@@ -1265,4 +1265,8 @@ Third-party components (LWJGL3, Caciocavallo, ANGLE [BSD 3-Clause / ANGLE_LICENS
     <string name="hub_save">Save</string>
     <string name="hub_cancel">Cancel</string>
     <string name="cs_section_servers">Servers</string>
+
+    <!-- e4mc LAN hosting -->
+    <string name="e4mc_enable">Enable e4mc LAN Hosting</string>
+    <string name="e4mc_enable_desc">Share your singleplayer world over the internet</string>
 </resources>
```

## Behavior notes

- `MinecraftProfile.enableE4mc` defaults to `false` and is copied by the profile copy constructor.
- The switch lives at the bottom of the Graphics section in both portrait and landscape layouts and is read on save / restored on load.
- On launch, `JREUtils` reads the current profile, extracts `components/e4mc-agent/MasterixE4mcAgent.jar` to `Tools.DIR_DATA/e4mc-agent.jar` when needed, and appends `-javaagent:<absolute path>`.
- Extraction/injection failures log `e4mc: Failed to load agent` and never abort the launch.
