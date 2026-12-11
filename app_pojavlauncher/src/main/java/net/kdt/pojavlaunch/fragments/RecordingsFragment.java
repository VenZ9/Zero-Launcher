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

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.capture.CapturePaths;
import net.kdt.pojavlaunch.recordings.RecordingAdapter;
import net.kdt.pojavlaunch.recordings.RecordingItem;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Manager for clips recorded by {@code ScreenCaptureService}. */
public class RecordingsFragment extends Fragment implements RecordingAdapter.Listener {
    public static final String TAG = "RecordingsFragment";

    private RecyclerView recycler;
    private View empty;
    private TextView subtitle;
    private RecordingAdapter adapter;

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

        adapter = new RecordingAdapter(this);
        recycler.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        recycler.setAdapter(adapter);

        back.setOnClickListener(v ->
                requireActivity().getOnBackPressedDispatcher().onBackPressed());
        openFolder.setOnClickListener(v -> openFolder());

        View emptyAction = view.findViewById(R.id.rec_empty_action);
        if (emptyAction != null) emptyAction.setOnClickListener(v -> openFolder());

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
        adapter = null;
    }

    private void reload() {
        if (adapter == null || !isAdded()) return;

        List<RecordingItem> found = new ArrayList<>();
        try {
            File dir = CapturePaths.recordingsDir(requireContext());
            File[] files = dir.listFiles();
            if (files != null) {
                Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (File file : files) {
                    if (!file.isFile()) continue;
                    String name = file.getName().toLowerCase(Locale.US);
                    if (!name.endsWith(".mp4")) continue;
                    found.add(new RecordingItem(file));
                }
            }
        } catch (Throwable ignored) {
        }

        adapter.submit(found);

        boolean isEmpty = found.isEmpty();
        if (recycler != null) recycler.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (empty != null) empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        if (subtitle != null) {
            subtitle.setText(isEmpty
                    ? getString(R.string.zero_rec_empty_hint)
                    : getString(R.string.zero_rec_count, found.size()));
        }
    }

    private void openFolder() {
        try {
            Tools.openPath(requireContext(), CapturePaths.recordingsDir(requireContext()), false);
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
        launch(intent, item.file.getName());
    }

    @Override
    public void onShare(RecordingItem item) {
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, uriFor(item.file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(intent, getString(R.string.zero_rec_share));
    }

    @Override
    public void onDelete(RecordingItem item) {
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.zero_rec_delete_title)
                .setMessage(getString(R.string.zero_rec_delete_message, item.file.getName()))
                .setNegativeButton(R.string.zero_rec_cancel, null)
                .setPositiveButton(R.string.zero_rec_delete_confirm, (dialog, which) -> {
                    //noinspection ResultOfMethodCallIgnored
                    item.file.delete();
                    if (adapter != null) {
                        adapter.remove(item);
                        if (adapter.size() == 0) reload();
                    }
                })
                .show();
    }

    private void launch(Intent intent, String title) {
        try {
            startActivity(Intent.createChooser(intent, title));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), R.string.zero_rec_no_player,
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(requireContext(), R.string.zero_rec_no_player,
                    Toast.LENGTH_SHORT).show();
        }
    }
}
