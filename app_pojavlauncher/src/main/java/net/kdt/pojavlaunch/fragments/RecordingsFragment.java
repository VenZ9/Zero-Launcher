package net.kdt.pojavlaunch.fragments;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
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
import net.kdt.pojavlaunch.capture.CapturePaths;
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

    private void reload() {
        if (recordingAdapter == null || screenshotAdapter == null || !isAdded()) return;

        boolean screenshots = currentTab == TAB_SCREENSHOTS;
        int count;

        if (screenshots) {
            List<ScreenshotItem> found = new ArrayList<>();
            for (File file : sortedFiles(CapturePaths.screenshotsDir(requireContext()))) {
                if (!file.isFile()) continue;
                String name = file.getName().toLowerCase(Locale.US);
                if (!name.endsWith(".png")) continue;
                found.add(new ScreenshotItem(file));
            }
            screenshotAdapter.submit(found);
            count = found.size();
        } else {
            List<RecordingItem> found = new ArrayList<>();
            for (File file : sortedFiles(CapturePaths.recordingsDir(requireContext()))) {
                if (!file.isFile()) continue;
                String name = file.getName().toLowerCase(Locale.US);
                if (!name.endsWith(".mp4")) continue;
                found.add(new RecordingItem(file));
            }
            recordingAdapter.submit(found);
            count = found.size();
        }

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

    private static File[] sortedFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    private void openFolder() {
        File dir = currentTab == TAB_SCREENSHOTS
                ? CapturePaths.screenshotsDir(requireContext())
                : CapturePaths.recordingsDir(requireContext());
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
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uriFor(item.file), "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(intent, item.file.getName(), R.string.zero_rec_no_player);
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
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uriFor(item.file), "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(intent, item.file.getName(), R.string.zero_shot_no_viewer);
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
