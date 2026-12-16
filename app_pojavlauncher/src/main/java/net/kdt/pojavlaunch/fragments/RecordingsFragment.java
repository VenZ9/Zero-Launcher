package net.kdt.pojavlaunch.fragments;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.VideoPlayerActivity;
import net.kdt.pojavlaunch.capture.CapturePaths;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
import net.kdt.pojavlaunch.recordings.RecordingAdapter;
import net.kdt.pojavlaunch.recordings.RecordingItem;
import net.kdt.pojavlaunch.recordings.ScreenshotAdapter;
import net.kdt.pojavlaunch.recordings.ScreenshotItem;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Manager for recorded clips and captured PNG screenshots. */
public class RecordingsFragment extends Fragment
        implements RecordingAdapter.Listener, ScreenshotAdapter.Listener {
    public static final String TAG = "RecordingsFragment";

    private static final int TAB_SCREENSHOTS = 0;
    private static final int TAB_RECORDINGS = 1;

    private RecyclerView recycler;
    private View empty;
    private TextView subtitle;
    private TextView emptyTitle;
    private TextView emptyHint;
    private TextView emptyAction;
    private TextView headerTitle;
    private RecordingAdapter recordingAdapter;
    private ScreenshotAdapter screenshotAdapter;
    private TabLayout tabs;
    private int currentTab = TAB_RECORDINGS;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_recordings, container, false);

        ImageButton back = view.findViewById(R.id.rec_back);
        ImageButton openFolder = view.findViewById(R.id.rec_open_folder);
        recycler = view.findViewById(R.id.rec_recycler);
        empty = view.findViewById(R.id.rec_empty);
        subtitle = view.findViewById(R.id.rec_subtitle);
        emptyTitle = view.findViewById(R.id.rec_empty_title);
        emptyHint = view.findViewById(R.id.rec_empty_hint);
        emptyAction = view.findViewById(R.id.rec_empty_action);
        headerTitle = view.findViewById(R.id.rec_title);
        tabs = view.findViewById(R.id.rec_tabs);

        recordingAdapter = new RecordingAdapter(this);
        screenshotAdapter = new ScreenshotAdapter(this);
        recycler.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        recycler.setAdapter(recordingAdapter);

        back.setOnClickListener(v ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());
        openFolder.setOnClickListener(v -> openFolder());
        if (emptyAction != null) emptyAction.setOnClickListener(v -> openFolder());

        if (tabs != null) {
            tabs.addTab(tabs.newTab().setText(R.string.zero_rec_tab_screenshots));
            tabs.addTab(tabs.newTab().setText(R.string.zero_rec_tab_recordings));
            tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
                @Override
                public void onTabSelected(TabLayout.Tab tab) {
                    currentTab = tab.getPosition();
                    showTab();
                }

                @Override public void onTabUnselected(TabLayout.Tab tab) {}
                @Override public void onTabReselected(TabLayout.Tab tab) {}
            });
            TabLayout.Tab recordingsTab = tabs.getTabAt(TAB_RECORDINGS);
            if (recordingsTab != null) tabs.selectTab(recordingsTab);
        }

        showTab();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        recycler = null;
        empty = null;
        subtitle = null;
        emptyTitle = null;
        emptyHint = null;
        emptyAction = null;
        headerTitle = null;
        tabs = null;
        recordingAdapter = null;
        screenshotAdapter = null;
    }

    private void showTab() {
        if (recycler == null) return;
        boolean screenshots = currentTab == TAB_SCREENSHOTS;
        recycler.setAdapter(screenshots ? screenshotAdapter : recordingAdapter);
        if (headerTitle != null) {
            headerTitle.setText(screenshots
                    ? R.string.zero_shot_title : R.string.zero_rec_title);
        }
        reload();
    }

    private int mReloadToken;

    private void reload() {
        if (recordingAdapter == null || screenshotAdapter == null || !isAdded()) return;

        final boolean screenshots = currentTab == TAB_SCREENSHOTS;
        final android.content.Context context = requireContext().getApplicationContext();
        final int token = ++mReloadToken;

        // Scanning every instance folder plus decoding metadata is disk I/O;
        // it used to run synchronously in onResume and jank the whole gallery.
        new Thread(() -> {
            final List<File> files;
            if (screenshots) {
                files = screenshotFiles();
            } else {
                files = new ArrayList<>();
                for (File file : sortedFiles(CapturePaths.recordingsDir(context))) {
                    if (!file.isFile()) continue;
                    String name = file.getName().toLowerCase(Locale.US);
                    if (!name.endsWith(".mp4")) continue;
                    files.add(file);
                }
            }
            View root = getView();
            if (root == null) return;
            root.post(() -> {
                if (token != mReloadToken || !isAdded() || recycler == null) return;
                int count;
                if (screenshots) {
                    List<ScreenshotItem> found = new ArrayList<>();
                    for (File file : files) found.add(new ScreenshotItem(file));
                    screenshotAdapter.submit(found);
                    count = found.size();
                } else {
                    List<RecordingItem> found = new ArrayList<>();
                    for (File file : files) found.add(new RecordingItem(file));
                    recordingAdapter.submit(found);
                    count = found.size();
                }
                bindEmptyState(screenshots, count);
            });
        }, "zero-capture-scan").start();
    }

    private void bindEmptyState(boolean screenshots, int count) {
        boolean isEmpty = count == 0;
        if (recycler != null) recycler.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (empty != null) empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        if (subtitle != null) {
            subtitle.setText(getString(screenshots
                    ? R.string.zero_shot_count : R.string.zero_rec_count, count));
        }
        if (emptyTitle != null) {
            emptyTitle.setText(screenshots
                    ? R.string.zero_shot_empty_title : R.string.zero_rec_empty_title);
        }
        if (emptyHint != null) {
            emptyHint.setText(screenshots
                    ? R.string.zero_shot_empty_hint : R.string.zero_rec_empty_hint);
        }
        if (emptyAction != null) {
            emptyAction.setText(screenshots
                    ? R.string.zero_shot_empty_action : R.string.zero_rec_empty_action);
        }
    }

    /**
     * Minecraft (and the launcher's own capture) write F2 PNGs into the game
     * directory of whichever instance is running. To make every screenshot
     * visible regardless of which profile is "current" when the gallery opens,
     * scan the global {@code .minecraft/screenshots}, the active profile's
     * folder, and every instance folder, de-duplicated by absolute path.
     */
    private List<File> screenshotFiles() {
        java.util.LinkedHashMap<String, File> unique = new java.util.LinkedHashMap<>();
        File global = new File(Tools.DIR_GAME_NEW, "screenshots");
        collectScreenshots(global, unique);

        File active = screenshotsDirForCurrentProfile();
        if (active != null) collectScreenshots(active, unique);

        try {
            if (LauncherProfiles.mainProfileJson == null) LauncherProfiles.load();
            if (LauncherProfiles.mainProfileJson != null
                    && LauncherProfiles.mainProfileJson.profiles != null) {
                for (MinecraftProfile profile
                        : LauncherProfiles.mainProfileJson.profiles.values()) {
                    if (profile == null) continue;
                    try {
                        collectScreenshots(
                                new File(Tools.getGameDirPath(profile), "screenshots"), unique);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        List<File> files = new ArrayList<>(unique.values());
        files.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    private static void collectScreenshots(File dir,
                                           java.util.LinkedHashMap<String, File> out) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.isFile()) continue;
            if (!file.getName().toLowerCase(Locale.US).endsWith(".png")) continue;
            out.put(file.getAbsolutePath(), file);
        }
    }

    /** The folder the game is actually writing to for the active profile. */
    private File screenshotsDirForCurrentProfile() {
        try {
            return new File(Tools.getGameDirPath(LauncherProfiles.getCurrentProfile()),
                    "screenshots");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static File[] sortedFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    private void openFolder() {
        File dir;
        if (currentTab == TAB_SCREENSHOTS) {
            dir = screenshotsDirForCurrentProfile();
            if (dir == null) dir = new File(Tools.DIR_GAME_NEW, "screenshots");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
        } else {
            dir = CapturePaths.recordingsDir(requireContext());
        }
        try {
            Tools.openPath(requireContext(), dir, false);
        } catch (Throwable t) {
            Toast.makeText(requireContext(), R.string.zero_rec_no_folder_app,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private Uri uriFor(File file) {
        return FileProvider.getUriForFile(requireContext(),
                requireContext().getPackageName() + ".provider", file);
    }

    @Override
    public void onPlay(RecordingItem item) {
        // Local clips play in-app: no chooser, no MIME negotiation, no gallery app needed.
        try {
            startActivity(VideoPlayerActivity.intentFor(requireContext(), item.file));
        } catch (Throwable t) {
            Toast.makeText(requireContext(), R.string.zero_video_error, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onShare(RecordingItem item) {
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, uriFor(item.file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(intent, getString(R.string.zero_rec_share), R.string.zero_rec_no_player);
    }

    @Override
    public void onDelete(RecordingItem item) {
        confirmDelete(item.file, R.string.zero_rec_delete_title, () -> {
            if (recordingAdapter != null) {
                recordingAdapter.remove(item);
                if (recordingAdapter.size() == 0) reload();
            }
        });
    }

    @Override
    public void onOpen(ScreenshotItem item) {
        showScreenshotViewer(item.file);
    }

    /** Full-screen, in-app PNG viewer: no external gallery app required. */
    private void showScreenshotViewer(@NonNull File file) {
        final Context context = getContext();
        if (context == null) return;

        final Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        View content = LayoutInflater.from(context)
                .inflate(R.layout.dialog_screenshot_viewer, null);
        final ImageView image = content.findViewById(R.id.shot_viewer_image);
        final View progress = content.findViewById(R.id.shot_viewer_progress);
        content.findViewById(R.id.shot_viewer_close).setOnClickListener(v -> dialog.dismiss());
        content.setOnClickListener(v -> dialog.dismiss());

        dialog.setContentView(content);
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0xFF050508));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        // Decode off the UI thread; a full 1440p PNG is far too slow to block on.
        final String path = file.getAbsolutePath();
        final int maxEdge = Math.max(1280,
                context.getResources().getDisplayMetrics().widthPixels * 2);
        new Thread(() -> {
            final Bitmap bitmap = decodeScreenshot(path, maxEdge);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!dialog.isShowing()) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (progress != null) progress.setVisibility(View.GONE);
                if (bitmap == null) {
                    dialog.dismiss();
                    Toast.makeText(context, R.string.zero_shot_viewer_error,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                image.setImageBitmap(bitmap);
            });
        }, "zero-shot-viewer").start();
    }

    /** Sampled decode: keeps peak memory near one screen's worth of pixels. */
    private static Bitmap decodeScreenshot(String path, int maxEdge) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, options);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void onShare(ScreenshotItem item) {
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uriFor(item.file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(intent, getString(R.string.zero_shot_share), R.string.zero_shot_no_viewer);
    }

    @Override
    public void onDelete(ScreenshotItem item) {
        confirmDelete(item.file, R.string.zero_shot_delete_title, () -> {
            if (screenshotAdapter != null) {
                screenshotAdapter.remove(item);
                if (screenshotAdapter.size() == 0) reload();
            }
        });
    }

    private void confirmDelete(File file, int titleRes, Runnable onConfirmed) {
        new AlertDialog.Builder(requireContext())
                .setTitle(titleRes)
                .setMessage(getString(R.string.zero_rec_delete_message, file.getName()))
                .setNegativeButton(R.string.zero_rec_cancel, null)
                .setPositiveButton(R.string.zero_rec_delete_confirm, (dialog, which) -> {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    onConfirmed.run();
                })
                .show();
    }

    private void launch(Intent intent, String title, int errorRes) {
        try {
            startActivity(Intent.createChooser(intent, title));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), errorRes, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(requireContext(), errorRes, Toast.LENGTH_SHORT).show();
        }
    }
}
