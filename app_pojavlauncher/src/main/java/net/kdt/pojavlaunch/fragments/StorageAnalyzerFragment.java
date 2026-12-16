package net.kdt.pojavlaunch.fragments;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.utils.DiskSpaceGuard;
import net.kdt.pojavlaunch.utils.StorageStats;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Storage analyzer, two modes:
 *
 * <ul>
 *   <li>Global (opened from Settings): every top-level directory of the
 *       launcher data root plus the temporary cache, with safe cleanup
 *       actions for logs, crash reports and caches.</li>
 *   <li>Per profile (opened from the profile editor's size chip): the
 *       instance's mods / worlds / packs / logs breakdown.</li>
 * </ul>
 *
 * Sizes are walked on the shared executor and rows are filled in once all of
 * them are known.
 */
public class StorageAnalyzerFragment extends Fragment {

    public static final String TAG = "StorageAnalyzerFragment";
    public static final String ARG_PROFILE_KEY = "profile_key";

    private LinearLayout mRows;
    private TextView mTotal, mFree, mTitle;
    private File mRoot;
    private String mProfileKey;

    /** One analyzed row. */
    private static final class Row {
        final String label;
        final File dir;
        final boolean cleanable;
        long bytes;

        Row(String label, File dir, boolean cleanable) {
            this.label = label;
            this.dir = dir;
            this.cleanable = cleanable;
        }
    }

    public StorageAnalyzerFragment() {
        super(R.layout.fragment_storage_analyzer);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mRows = view.findViewById(R.id.storage_rows);
        mTotal = view.findViewById(R.id.storage_total);
        mFree = view.findViewById(R.id.storage_free);
        mTitle = view.findViewById(R.id.storage_title);

        view.findViewById(R.id.storage_back_button).setOnClickListener(v ->
                requireActivity().getSupportFragmentManager().popBackStack());

        Bundle args = getArguments();
        mProfileKey = args == null ? null : args.getString(ARG_PROFILE_KEY);
        if (mProfileKey != null) {
            mTitle.setText("Instance storage");
            mRows.setAlpha(0.4f);
            mTotal.setText("…");

            PojavApplication.sExecutorService.execute(() -> {
                File gameDir = null;
                String profileName = mProfileKey;
                try {
                    LauncherProfiles.load();
                    MinecraftProfile profile = LauncherProfiles.mainProfileJson != null
                            && LauncherProfiles.mainProfileJson.profiles != null
                            ? LauncherProfiles.mainProfileJson.profiles.get(mProfileKey)
                            : null;
                    if (profile != null) {
                        profileName = profile.name;
                        gameDir = Tools.getGameDirPath(profile);
                    }
                } catch (Throwable ignored) {}
                final File resolvedDir = gameDir;
                final String resolvedName = profileName;
                if (getActivity() == null) return;
                getActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    mTitle.setText(resolvedName);
                    if (resolvedDir == null) {
                        mTotal.setText("Unavailable");
                        mRows.setAlpha(1f);
                        return;
                    }
                    analyze(resolvedDir, profileCategories(resolvedDir));
                });
            });
        } else {
            mTitle.setText("Storage");
            mRows.setAlpha(0.4f);
            mTotal.setText("…");
            analyze(new File(Tools.DIR_GAME_HOME), globalCategories());
        }
    }

    /** Rows for one instance game directory. */
    private static List<Row> profileCategories(@NonNull File gameDir) {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("Mods", new File(gameDir, "mods"), false));
        rows.add(new Row("Worlds", new File(gameDir, "saves"), false));
        rows.add(new Row("Resource packs", new File(gameDir, "resourcepacks"), false));
        rows.add(new Row("Shader packs", new File(gameDir, "shaderpacks"), false));
        rows.add(new Row("Datapacks", new File(gameDir, "datapacks"), false));
        rows.add(new Row("Config", new File(gameDir, "config"), false));
        rows.add(new Row("Screenshots", new File(gameDir, "screenshots"), false));
        rows.add(new Row("Logs", new File(gameDir, "logs"), true));
        rows.add(new Row("Crash reports", new File(gameDir, "crash-reports"), true));
        return rows;
    }

    /** Rows for the whole launcher data root plus the internal cache. */
    private static List<Row> globalCategories() {
        List<Row> rows = new ArrayList<>();
        File root = new File(Tools.DIR_GAME_HOME);
        File[] children = root.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child == null || !child.isDirectory()) continue;
                boolean cleanable = child.getName().equals("profile_logs");
                rows.add(new Row(child.getName(), child, cleanable));
                // Expand the two biggest nested roots one level so the numbers
                // are actionable instead of one giant ".minecraft" row.
                if (child.getName().equals(".minecraft")) {
                    File[] subs = child.listFiles();
                    if (subs != null) {
                        for (File sub : subs) {
                            if (sub == null || !sub.isDirectory()) continue;
                            boolean subCleanable = sub.getName().equals("logs")
                                    || sub.getName().equals("crash-reports");
                            rows.add(new Row("  └ " + sub.getName(), sub, subCleanable));
                        }
                    }
                }
            }
        }
        rows.add(new Row("Temporary cache (app)", Tools.DIR_CACHE, true));
        return rows;
    }

    private void analyze(@NonNull File root, @NonNull List<Row> rows) {
        mRoot = root;
        PojavApplication.sExecutorService.execute(() -> {
            // The header total is the whole root, not the sum of the rows: the
            // global mode lists a directory and some of its children at once.
            long total = StorageStats.sizeOf(root);
            for (Row row : rows) {
                if (row.dir == null || !row.dir.exists()) continue;
                row.bytes = StorageStats.sizeOf(row.dir);
            }
            final long totalBytes = total;
            final long freeBytes = root.getUsableSpace();
            if (getActivity() == null) return;
            getActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                mTotal.setText(DiskSpaceGuard.humanBytes(totalBytes));
                mFree.setText(DiskSpaceGuard.humanBytes(freeBytes) + " free on this device");
                renderRows(rows);
            });
        });
    }

    private void renderRows(@NonNull List<Row> rows) {
        mRows.removeAllViews();
        mRows.setAlpha(1f);

        List<Row> visible = new ArrayList<>();
        for (Row row : rows) if (row.bytes > 0 || row.cleanable) visible.add(row);
        visible.sort(Comparator.comparingLong((Row r) -> r.bytes).reversed());

        long max = 1;
        for (Row row : visible) max = Math.max(max, row.bytes);

        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (Row row : visible) {
            View item = inflater.inflate(R.layout.item_storage_usage, mRows, false);
            TextView label = item.findViewById(R.id.storage_row_label);
            TextView size = item.findViewById(R.id.storage_row_size);
            TextView action = item.findViewById(R.id.storage_row_action);
            ProgressBar bar = item.findViewById(R.id.storage_row_bar);

            label.setText(row.label);
            size.setText(DiskSpaceGuard.humanBytes(row.bytes));
            bar.setProgress((int) Math.max(0, Math.min(100, row.bytes * 100 / max)));

            if (row.cleanable) {
                action.setVisibility(View.VISIBLE);
                final Row target = row;
                action.setOnClickListener(v -> confirmClean(target));
            }
            mRows.addView(item);
        }

        if (visible.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("Nothing to analyze here yet.");
            empty.setTextColor(0xFF71717A);
            empty.setPadding(24, 24, 24, 24);
            mRows.addView(empty);
        }
    }

    private void confirmClean(@NonNull Row row) {
        new AlertDialog.Builder(requireContext())
                .setTitle("Clean " + row.label.trim() + "?")
                .setMessage("Deletes " + DiskSpaceGuard.humanBytes(row.bytes)
                        + " of files in " + row.dir.getName()
                        + ". Instances, mods and worlds are never touched.")
                .setPositiveButton("Clean", (d, w) -> {
                    PojavApplication.sExecutorService.execute(() -> {
                        boolean ok = StorageStats.deleteRecursive(row.dir)
                                || !row.dir.exists();
                        if (getActivity() == null) return;
                        getActivity().runOnUiThread(() -> {
                            if (!isAdded()) return;
                            Toast.makeText(requireContext(),
                                    ok ? "Cleaned " + DiskSpaceGuard.humanBytes(row.bytes) : "Some files could not be deleted",
                                    Toast.LENGTH_SHORT).show();
                            // Re-run the same analysis on the same rows.
                            List<Row> rows = new ArrayList<>();
                            if (mProfileKey != null) rows.addAll(profileCategories(mRoot));
                            else rows.addAll(globalCategories());
                            analyze(mRoot, rows);
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
