package net.kdt.pojavlaunch.fragments;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.utils.interfaces.SimpleSeekBarListener;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Visual editor for Minecraft's instance options.txt so players can tune chunks,
 * FPS cap, FOV, fullbright gamma, vsync, clouds, and shadows before launch.
 */
public class MinecraftOptionsDialog extends DialogFragment {

    public static final String TAG = "MinecraftOptionsDialog";
    private static final String ARG_DIR = "game_dir";
    private static final String ARG_NAME = "profile_name";

    public static void show(@NonNull Fragment host, @NonNull MinecraftProfile profile) {
        Bundle b = new Bundle();
        b.putString(ARG_DIR, Tools.getGameDirPath(profile).getAbsolutePath());
        b.putString(ARG_NAME, profile.name == null ? "Instance" : profile.name);
        MinecraftOptionsDialog d = new MinecraftOptionsDialog();
        d.setArguments(b);
        FragmentManager fm = host.getChildFragmentManager();
        d.show(fm, TAG);
    }

    private final Map<String, String> mOptions = new LinkedHashMap<>();
    private File mFile;

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_mc_options);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setDimAmount(0.68f);
        }

        String dirPath = getArguments() != null ? getArguments().getString(ARG_DIR) : Tools.DIR_GAME_DEFAULT;
        String profileName = getArguments() != null ? getArguments().getString(ARG_NAME) : "Instance";
        mFile = new File(dirPath, "options.txt");
        loadOptions();

        TextView title = dialog.findViewById(R.id.mcopt_title);
        if (title != null) title.setText(profileName + " · options.txt");
        View close = dialog.findViewById(R.id.mcopt_close);
        if (close != null) close.setOnClickListener(v -> dismissAllowingStateLoss());

        SeekBar renderSeek = dialog.findViewById(R.id.mcopt_render_seek);
        TextView renderVal = dialog.findViewById(R.id.mcopt_render_val);
        SeekBar simSeek = dialog.findViewById(R.id.mcopt_sim_seek);
        TextView simVal = dialog.findViewById(R.id.mcopt_sim_val);
        SeekBar fpsSeek = dialog.findViewById(R.id.mcopt_fps_seek);
        TextView fpsVal = dialog.findViewById(R.id.mcopt_fps_val);
        SeekBar gammaSeek = dialog.findViewById(R.id.mcopt_gamma_seek);
        TextView gammaVal = dialog.findViewById(R.id.mcopt_gamma_val);
        SeekBar fovSeek = dialog.findViewById(R.id.mcopt_fov_seek);
        TextView fovVal = dialog.findViewById(R.id.mcopt_fov_val);
        SwitchCompat vsyncSw = dialog.findViewById(R.id.mcopt_vsync_switch);
        SwitchCompat cloudsSw = dialog.findViewById(R.id.mcopt_clouds_switch);
        SwitchCompat shadowsSw = dialog.findViewById(R.id.mcopt_shadows_switch);

        final int initRd = clamp(parseInt("renderDistance", 8), 2, 32);
        final int initSim = clamp(parseInt("simulationDistance", 6), 5, 32);
        final int initFps = clamp(parseInt("maxFps", 260), 10, 260);
        final float initGamma = Math.max(0f, Math.min(5.0f, parseFloat("gamma", 1.0f)));
        final float initFovNorm = Math.max(0f, Math.min(1.0f, parseFloat("fov", 0.0f)));

        renderSeek.setProgress(initRd - 2);
        renderVal.setText(initRd + " chunks");
        renderSeek.setOnSeekBarChangeListener((SimpleSeekBarListener) (sb, p, fromUser) ->
                renderVal.setText((p + 2) + " chunks"));

        simSeek.setProgress(initSim - 5);
        simVal.setText(initSim + " chunks");
        simSeek.setOnSeekBarChangeListener((SimpleSeekBarListener) (sb, p, fromUser) ->
                simVal.setText((p + 5) + " chunks"));

        int fpsStep = Math.max(0, Math.min(25, (initFps - 10) / 10));
        fpsSeek.setProgress(fpsStep);
        fpsVal.setText(fpsStep >= 25 ? "Unlimited" : ((fpsStep * 10 + 10) + " FPS"));
        fpsSeek.setOnSeekBarChangeListener((SimpleSeekBarListener) (sb, p, fromUser) ->
                fpsVal.setText(p >= 25 ? "Unlimited" : ((p * 10 + 10) + " FPS")));

        int gStep = Math.round(initGamma * 10f);
        gammaSeek.setProgress(gStep);
        gammaVal.setText(gStep >= 20 ? String.format(Locale.US, "%.1fx (Bright)", gStep / 10f)
                : ((gStep * 10) + "%"));
        gammaSeek.setOnSeekBarChangeListener((SimpleSeekBarListener) (sb, p, fromUser) ->
                gammaVal.setText(p >= 20 ? String.format(Locale.US, "%.1fx (Bright)", p / 10f)
                        : ((p * 10) + "%")));

        int deg = Math.round(70f + initFovNorm * 40f);
        int fovProg = clamp(deg - 30, 0, 80);
        fovSeek.setProgress(fovProg);
        fovVal.setText((fovProg + 30) + "°");
        fovSeek.setOnSeekBarChangeListener((SimpleSeekBarListener) (sb, p, fromUser) ->
                fovVal.setText((p + 30) + "°"));

        vsyncSw.setChecked("true".equalsIgnoreCase(mOptions.get("enableVsync")));
        cloudsSw.setChecked(!"false".equalsIgnoreCase(mOptions.get("renderClouds")));
        shadowsSw.setChecked(!"false".equalsIgnoreCase(mOptions.get("entityShadows")));

        View potato = dialog.findViewById(R.id.mcopt_preset_potato);
        if (potato != null) potato.setOnClickListener(v -> {
            renderSeek.setProgress(2); // 4 chunks
            simSeek.setProgress(0);    // 5 chunks
            fpsSeek.setProgress(25);   // Unlimited
            vsyncSw.setChecked(false);
            cloudsSw.setChecked(false);
            shadowsSw.setChecked(false);
            mOptions.put("particles", "2");
            Toast.makeText(requireContext(), "Max FPS preset applied (tap Save)", Toast.LENGTH_SHORT).show();
        });

        View balanced = dialog.findViewById(R.id.mcopt_preset_balanced);
        if (balanced != null) balanced.setOnClickListener(v -> {
            renderSeek.setProgress(8); // 10 chunks
            simSeek.setProgress(3);    // 8 chunks
            fpsSeek.setProgress(25);
            vsyncSw.setChecked(false);
            cloudsSw.setChecked(true);
            shadowsSw.setChecked(true);
            mOptions.put("particles", "0");
            Toast.makeText(requireContext(), "Balanced preset applied (tap Save)", Toast.LENGTH_SHORT).show();
        });

        View saveBtn = dialog.findViewById(R.id.mcopt_save_btn);
        if (saveBtn != null) saveBtn.setOnClickListener(v -> {
            mOptions.put("renderDistance", String.valueOf(renderSeek.getProgress() + 2));
            mOptions.put("simulationDistance", String.valueOf(simSeek.getProgress() + 5));
            int fps = fpsSeek.getProgress() >= 25 ? 260 : (fpsSeek.getProgress() * 10 + 10);
            mOptions.put("maxFps", String.valueOf(fps));
            mOptions.put("gamma", String.format(Locale.US, "%.2f", gammaSeek.getProgress() / 10f));
            float fovNorm = ((fovSeek.getProgress() + 30) - 70f) / 40f;
            mOptions.put("fov", String.format(Locale.US, "%.2f", fovNorm));
            mOptions.put("enableVsync", String.valueOf(vsyncSw.isChecked()));
            mOptions.put("renderClouds", cloudsSw.isChecked() ? "true" : "false");
            mOptions.put("entityShadows", String.valueOf(shadowsSw.isChecked()));
            saveOptions();
            Context ctx = getContext();
            if (ctx != null) Toast.makeText(ctx, "Saved " + mFile.getName(), Toast.LENGTH_SHORT).show();
            dismissAllowingStateLoss();
        });

        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog d = getDialog();
        if (d != null && d.getWindow() != null) {
            float dp = getResources().getDisplayMetrics().density;
            int w = Math.min((int) (460 * dp), getResources().getDisplayMetrics().widthPixels - (int) (32 * dp));
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.88f);
            d.getWindow().setLayout(w, maxH);
            d.getWindow().setGravity(Gravity.CENTER);
        }
    }

    private void loadOptions() {
        mOptions.clear();
        if (!mFile.isFile()) return;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(mFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    mOptions.put(line.substring(0, idx), line.substring(idx + 1));
                }
            }
        } catch (Throwable ignored) {}
    }

    private void saveOptions() {
        try {
            File parent = mFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(mFile), StandardCharsets.UTF_8))) {
                for (Map.Entry<String, String> e : mOptions.entrySet()) {
                    bw.write(e.getKey());
                    bw.write(':');
                    bw.write(e.getValue() == null ? "" : e.getValue());
                    bw.newLine();
                }
            }
        } catch (Throwable ignored) {}
    }

    private int parseInt(String key, int def) {
        try {
            String v = mOptions.get(key);
            return v == null ? def : Integer.parseInt(v.trim());
        } catch (Throwable ignored) { return def; }
    }

    private float parseFloat(String key, float def) {
        try {
            String v = mOptions.get(key);
            return v == null ? def : Float.parseFloat(v.trim());
        } catch (Throwable ignored) { return def; }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
