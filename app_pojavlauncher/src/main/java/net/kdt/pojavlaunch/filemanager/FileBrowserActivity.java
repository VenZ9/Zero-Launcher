package net.kdt.pojavlaunch.filemanager;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * In-app file browser used by the "open game folder" actions.
 *
 * <p>The launcher used to hand the folder to an external file manager through
 * {@link Tools#openPath}. This activity keeps the user inside the app: it lists
 * one directory at a time, never navigates above the folder it was opened with,
 * and opens files through the same FileProvider the recordings screen uses.
 */
public class FileBrowserActivity extends AppCompatActivity {
    public static final String EXTRA_START_DIR = "start_dir";
    public static final String EXTRA_TITLE = "title";

    private static final String TAG = "FileBrowser";

    private final ExecutorService mLoader = Executors.newSingleThreadExecutor();
    private final ExecutorService mCopier = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String[]> mUploadLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenMultipleDocuments(), this::importFiles);

    private File mRoot;
    private File mCurrent;
    private int mLoadToken;

    private TextView mPathView;
    private RecyclerView mListView;
    private View mEmptyView;
    private View mUploadButton;
    private View mUploadProgress;
    private FileBrowserAdapter mAdapter;

    /** Opens {@code directory} in the built-in browser. */
    public static void open(@Nullable Context context, @Nullable File directory) {
        if (context == null || directory == null) return;
        Intent intent = new Intent(context, FileBrowserActivity.class)
                .putExtra(EXTRA_START_DIR, directory.getAbsolutePath());
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_file_browser);

        mPathView = findViewById(R.id.file_browser_path);
        mListView = findViewById(R.id.file_browser_list);
        mEmptyView = findViewById(R.id.file_browser_empty);

        String title = getIntent().getStringExtra(EXTRA_TITLE);
        ((TextView) findViewById(R.id.file_browser_title))
                .setText(TextUtils.isEmpty(title) ? "FILES" : title);

        File start = resolveStartDirectory();
        mRoot = start;
        mCurrent = start;

        findViewById(R.id.file_browser_back).setOnClickListener(v -> goUp());
        mUploadButton = findViewById(R.id.file_browser_upload);
        mUploadProgress = findViewById(R.id.file_browser_upload_progress);
        mUploadButton.setOnClickListener(v -> mUploadLauncher.launch(new String[]{"*/*"}));

        View root = findViewById(R.id.file_browser_root);
        root.post(() -> UiMotion.revealScreen(root));

        mAdapter = new FileBrowserAdapter(new FileBrowserAdapter.Listener() {
            @Override
            public void onOpen(File file) {
                if (file.isDirectory()) load(file);
                else openFile(file);
            }

            @Override
            public void onActions(File file) {
                showActions(file);
            }
        });
        mListView.setLayoutManager(new LinearLayoutManager(this));
        mListView.setAdapter(mAdapter);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!goUp()) finish();
            }
        });

        load(start);
    }

    private File resolveStartDirectory() {
        String extra = getIntent().getStringExtra(EXTRA_START_DIR);
        File start = TextUtils.isEmpty(extra) ? new File(Tools.DIR_GAME_HOME) : new File(extra);
        if (!start.exists()) {
            //noinspection ResultOfMethodCallIgnored
            start.mkdirs();
        }
        if (!start.isDirectory()) {
            File parent = start.getParentFile();
            start = parent != null ? parent : new File(Tools.DIR_GAME_HOME);
        }
        try {
            return start.getCanonicalFile();
        } catch (Exception ignored) {
            return start.getAbsoluteFile();
        }
    }

    /** Moves one level up; returns false at the folder the browser was opened with. */
    private boolean goUp() {
        if (mCurrent == null || mRoot == null || mCurrent.equals(mRoot)) return false;
        File parent = mCurrent.getParentFile();
        if (parent == null) return false;
        load(parent);
        return true;
    }

    private void load(File dir) {
        if (dir == null) return;
        // A directory reached through a symlink must not let the browser walk
        // outside the folder it was opened with.
        try {
            File canonicalRoot = mRoot.getCanonicalFile();
            File canonicalDir = dir.getCanonicalFile();
            String rootPath = canonicalRoot.getPath();
            String dirPath = canonicalDir.getPath();
            if (!dirPath.equals(rootPath) && !dirPath.startsWith(rootPath + File.separator)) {
                Toast.makeText(this, "That folder is outside the opened directory",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            dir = canonicalDir;
        } catch (Exception e) {
            Toast.makeText(this, "This folder cannot be read", Toast.LENGTH_SHORT).show();
            return;
        }
        mCurrent = dir;
        mPathView.setText(dir.getAbsolutePath());
        final File loadDir = dir;

        final int token = ++mLoadToken;
        mLoader.execute(() -> {
            File[] listed = loadDir.listFiles();
            final List<File> entries = new ArrayList<>();
            if (listed != null) {
                entries.addAll(Arrays.asList(listed));
                Collections.sort(entries, (a, b) -> {
                    boolean dirA = a.isDirectory();
                    boolean dirB = b.isDirectory();
                    if (dirA != dirB) return dirA ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                });
            }
            final boolean readable = listed != null;
            runOnUiThread(() -> {
                if (token != mLoadToken || isFinishing() || isDestroyed()) return;
                mAdapter.setItems(entries);
                UiMotion.revealList(mListView);
                mEmptyView.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                if (entries.isEmpty()) UiMotion.fadeInDown(mEmptyView, 60L);
                if (!readable) {
                    Toast.makeText(this, "This folder cannot be read",
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void openFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".provider", file);
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mimeTypeOf(file))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(view, file.getName()));
        } catch (Throwable t) {
            showProperties(file);
        }
    }

    private void showActions(File file) {
        final List<String> actions = new ArrayList<>();
        actions.add("Open");
        if (!file.isDirectory()) actions.add("Share");
        actions.add("Copy path");
        actions.add("Properties");
        final boolean canDelete = mRoot == null || !file.equals(mRoot);
        if (canDelete) actions.add("Delete");

        final int dangerColor = ContextCompat.getColor(this, R.color.zero_danger);
        final int primaryColor = ContextCompat.getColor(this, R.color.zero_text_primary);
        final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(
                this, android.R.layout.select_dialog_item, actions) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                if (view instanceof TextView) {
                    boolean isDelete = "Delete".equals(getItem(position));
                    ((TextView) view).setTextColor(isDelete ? dangerColor : primaryColor);
                }
                return view;
            }
        };

        new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setAdapter(adapter, (dialog, which) -> {
                    String action = actions.get(which);
                    if ("Open".equals(action)) {
                        if (file.isDirectory()) load(file);
                        else openFile(file);
                    } else if ("Share".equals(action)) {
                        shareFile(file);
                    } else if ("Copy path".equals(action)) {
                        copyPath(file);
                    } else if ("Delete".equals(action)) {
                        confirmDelete(file);
                    } else {
                        showProperties(file);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmDelete(File file) {
        if (file == null) return;
        String kind = file.isDirectory() ? "folder" : "file";
        String msg = file.isDirectory()
                ? "Permanently delete \"" + file.getName() + "\" and all its contents?"
                : "Permanently delete \"" + file.getName() + "\"?";
        new AlertDialog.Builder(this)
                .setTitle("Delete " + kind + "?")
                .setMessage(msg)
                .setPositiveButton("Delete", (d, w) -> deleteEntry(file))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteEntry(File file) {
        final File refreshDir = mCurrent;
        mCopier.execute(() -> {
            boolean ok = deleteRecursively(file);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this,
                        ok ? "Deleted" : "Could not delete " + file.getName(),
                        Toast.LENGTH_SHORT).show();
                if (refreshDir != null && refreshDir.equals(mCurrent)) {
                    load(refreshDir);
                }
            });
        });
    }

    private static boolean deleteRecursively(@Nullable File target) {
        if (target == null || !target.exists()) return false;
        boolean isSymlink = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                && java.nio.file.Files.isSymbolicLink(target.toPath());
        if (target.isDirectory() && !isSymlink) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) return false;
                }
            }
        }
        return target.delete();
    }

    private void shareFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".provider", file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType(mimeTypeOf(file))
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, file.getName()));
        } catch (Throwable t) {
            Toast.makeText(this, "Nothing can share this file", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyPath(File file) {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("path", file.getAbsolutePath()));
        Toast.makeText(this, "Path copied", Toast.LENGTH_SHORT).show();
    }

    private void showProperties(File file) {
        String modified = new java.text.SimpleDateFormat("MMM d, yyyy HH:mm", Locale.US)
                .format(new Date(file.lastModified()));
        String message = file.getAbsolutePath()
                + "\n\n" + (file.isDirectory() ? "Folder"
                        : Formatter.formatFileSize(this, file.length()))
                + "\nModified " + modified;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setMessage(message)
                .setPositiveButton("Copy path", (d, w) -> copyPath(file))
                .setNegativeButton(android.R.string.cancel, null);
        if (!file.isDirectory()) {
            dialog.setNeutralButton("Share", (d, w) -> shareFile(file));
        }
        dialog.show();
    }

    private static String mimeTypeOf(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            if (mime != null) return mime;
            switch (extension) {
                case "jar":
                case "litemod":
                    return "application/java-archive";
                case "json":
                    return "application/json";
                case "log":
                case "txt":
                case "cfg":
                case "conf":
                case "properties":
                    return "text/plain";
                case "dat":
                    return "application/octet-stream";
                default:
                    break;
            }
        }
        return "application/octet-stream";
    }

    // ---------------------------------------------------------------------
    // Importing files into the folder on screen
    // ---------------------------------------------------------------------

    /** Copies the documents picked in the system picker into the current folder. */
    private void importFiles(@Nullable List<Uri> uris) {
        if (uris == null || uris.isEmpty() || mCurrent == null) return;
        final File targetDir = mCurrent;
        setUploading(true);
        mCopier.execute(() -> {
            int copied = 0;
            for (Uri uri : uris) {
                try {
                    File destination = uniqueFile(targetDir, displayName(uri));
                    // Open the source first: a failing pick must not leave a
                    // zero-byte file behind.
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("No stream for " + uri);
                        try (OutputStream out = new FileOutputStream(destination)) {
                            byte[] buffer = new byte[64 * 1024];
                            int read;
                            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                        }
                    }
                    copied++;
                } catch (Throwable t) {
                    Log.w(TAG, "Could not import " + uri, t);
                }
            }
            final int result = copied;
            runOnUiThread(() -> {
                setUploading(false);
                Toast.makeText(this,
                        result == 0 ? "Nothing was imported"
                                : result == 1 ? "File added" : result + " files added",
                        Toast.LENGTH_SHORT).show();
                if (result > 0 && targetDir.equals(mCurrent)) load(targetDir);
            });
        });
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (!TextUtils.isEmpty(name)) return name;
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return TextUtils.isEmpty(last) ? "imported-file" : last;
    }

    /** Never overwrites an existing file: appends " (n)" before the extension. */
    private static File uniqueFile(File directory, String rawName) {
        String name = rawName == null ? "imported-file"
                : rawName.replace('/', '_').replace('\u0000', '_');
        if (name.equals(".") || name.equals("..")) name = "imported-file";
        File candidate = new File(directory, name);
        if (!candidate.exists()) return candidate;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            candidate = new File(directory, base + " (" + i + ")" + extension);
            if (!candidate.exists()) return candidate;
        }
        return new File(directory, System.currentTimeMillis() + "-" + name);
    }

    private void setUploading(boolean uploading) {
        if (mUploadButton != null) mUploadButton.setEnabled(!uploading);
        if (mUploadProgress == null) return;
        if (uploading) {
            mUploadProgress.setVisibility(View.VISIBLE);
            mUploadProgress.setAlpha(0f);
            mUploadProgress.animate().alpha(1f).setDuration(160L).start();
        } else {
            mUploadProgress.animate().alpha(0f).setDuration(120L)
                    .withEndAction(() -> mUploadProgress.setVisibility(View.GONE)).start();
        }
    }

    @Override
    protected void onDestroy() {
        mLoader.shutdownNow();
        mCopier.shutdownNow();
        super.onDestroy();
    }
}
