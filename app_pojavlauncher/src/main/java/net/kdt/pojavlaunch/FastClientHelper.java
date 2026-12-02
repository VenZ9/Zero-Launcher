package net.kdt.pojavlaunch;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.FragmentManager;

import net.kdt.pojavlaunch.performance.PerformanceMode;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.prefs.SettingsSaveManager;
import net.kdt.pojavlaunch.prefs.SharedSettings;

/**
 * Zero Turbo Engine Quick-Mode card inside Settings.
 * Switches PerformanceMode cleanly between Normal and Maximum Boost.
 */
public class FastClientHelper {

    public static void setup(View rootView, Context ctx, FragmentManager fm) {
        if (rootView == null || ctx == null) return;
        SwitchCompat sw = rootView.findViewById(R.id.switch_fastclient);
        if (sw == null) return;

        TextView tvTitle = rootView.findViewById(R.id.tv_fastclient_title);
        TextView tvSubtitle = rootView.findViewById(R.id.tv_fastclient_subtitle);
        TextView tvInfo = rootView.findViewById(R.id.tv_fastclient_version_info);

        if (tvTitle != null) tvTitle.setText("Zero Turbo Engine");
        if (tvSubtitle != null) {
            tvSubtitle.setText("Enable high-priority threads, ADPF hints & Mesa cache tuning");
        }

        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF != null
                ? LauncherPreferences.DEFAULT_PREF
                : ctx.getSharedPreferences("zero_launcher_settings", Context.MODE_PRIVATE);
        PerformanceMode current = PerformanceMode.fromPrefs(prefs);
        boolean boosted = current.requestsBoost();

        sw.setOnCheckedChangeListener(null);
        sw.setChecked(boosted);
        updateStatusLabel(tvInfo, current);

        sw.setOnCheckedChangeListener((btn, isChecked) -> {
            PerformanceMode next = isChecked ? PerformanceMode.MAXIMUM : PerformanceMode.NORMAL;
            prefs.edit().putString(PerformanceMode.PREF_KEY, next.key).apply();
            try {
                SettingsSaveManager.getDraftPrefs(ctx).edit()
                        .putString(PerformanceMode.PREF_KEY, next.key).apply();
            } catch (Throwable ignored) {}
            SharedSettings.mirror(ctx, PerformanceMode.PREF_KEY, next.key);
            updateStatusLabel(tvInfo, next);
            Toast.makeText(ctx,
                    isChecked ? "Zero Turbo: Maximum FPS Mode Enabled"
                              : "Zero Turbo: Balanced Normal Mode",
                    Toast.LENGTH_SHORT).show();
        });
    }

    private static void updateStatusLabel(TextView tvInfo, PerformanceMode mode) {
        if (tvInfo == null) return;
        if (mode == PerformanceMode.MAXIMUM) {
            tvInfo.setVisibility(View.VISIBLE);
            tvInfo.setText("⚡ Zero Turbo MAXIMUM — ADPF + Priority Boost Active");
        } else if (mode == PerformanceMode.PERFORMANCE) {
            tvInfo.setVisibility(View.VISIBLE);
            tvInfo.setText("⚡ Zero Turbo PERFORMANCE — Thread Boost Active");
        } else {
            tvInfo.setVisibility(View.GONE);
        }
    }
}
