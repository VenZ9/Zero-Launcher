package net.kdt.pojavlaunch.fragments;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import net.kdt.pojavlaunch.Anime;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;

/**
 * Instance & Mod Loader chooser popup behind "+" / New Instance.
 */
public class CreationTypeDialog extends DialogFragment {

    public static final String TAG = "CreationTypeDialog";

    private static final int MAX_WIDTH_DP = 480;
    private static final int H_MARGIN_DP  = 20;

    private View mSheet;
    private boolean mClosing;

    public static void show(@NonNull Fragment host) {
        CreationTypeDialog dialog = new CreationTypeDialog();
        dialog.show(host.getParentFragmentManager(), TAG);
    }

    public static void show(@NonNull FragmentActivity activity) {
        CreationTypeDialog dialog = new CreationTypeDialog();
        dialog.show(activity.getSupportFragmentManager(), TAG);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_creation_type);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.68f);
        }

        mSheet = dialog.findViewById(R.id.creation_sheet);
        final View optNormal   = dialog.findViewById(R.id.creation_opt_normal);
        final View optFabric   = dialog.findViewById(R.id.creation_opt_fabric);
        final View optForge    = dialog.findViewById(R.id.creation_opt_forge);
        final View optNeoForge = dialog.findViewById(R.id.creation_opt_neoforge);
        final View optQuilt    = dialog.findViewById(R.id.creation_opt_quilt);
        final View optOptiFine = dialog.findViewById(R.id.creation_opt_optifine);
        final View optModpack  = dialog.findViewById(R.id.creation_opt_modpack);
        final View close       = dialog.findViewById(R.id.creation_close);
        final View footer      = dialog.findViewById(R.id.creation_footer);
        final View title       = dialog.findViewById(R.id.creation_title);

        final View[] options = {optNormal, optFabric, optForge, optNeoForge, optQuilt,
                optOptiFine, optModpack};
        UiMotion.pressFeedback(optNormal, optFabric, optForge, optNeoForge, optQuilt,
                optOptiFine, optModpack, close);

        Anime.in(mSheet, Anime.Fx.SCALE_IN, 0, 360, Anime.OUT_BACK);
        if (title instanceof android.widget.TextView) {
            Anime.tightenTitle((android.widget.TextView) title, 60);
        }
        for (int i = 0; i < options.length; i++) {
            Anime.in(options[i], Anime.Fx.FADE_LEFT, 90 + i * 45L, 480, Anime.OUT_EXPO);
        }
        Anime.in(footer, Anime.Fx.FADE_UP, 360, 420, Anime.OUT_EXPO);
        if (close != null) Anime.in(close, Anime.Fx.POP, 240, 380, Anime.OUT_BACK);

        if (close != null) close.setOnClickListener(v -> closeAnimated(null));

        if (optNormal != null) optNormal.setOnClickListener(v -> pickAndGo(v, options, () ->
                navigate(VersionCreateFragment.class, VersionCreateFragment.TAG)));

        if (optFabric != null) optFabric.setOnClickListener(v -> pickAndGo(v, options, () ->
                tryLoader(FabricInstallFragment.class, FabricInstallFragment.TAG)));

        if (optForge != null) optForge.setOnClickListener(v -> pickAndGo(v, options, () ->
                tryLoader(ForgeInstallFragment.class, ForgeInstallFragment.TAG)));

        if (optNeoForge != null) optNeoForge.setOnClickListener(v -> pickAndGo(v, options, () ->
                tryLoader(NeoForgeInstallFragment.class, NeoForgeInstallFragment.TAG)));

        if (optQuilt != null) optQuilt.setOnClickListener(v -> pickAndGo(v, options, () ->
                tryLoader(QuiltInstallFragment.class, QuiltInstallFragment.TAG)));

        if (optOptiFine != null) optOptiFine.setOnClickListener(v -> pickAndGo(v, options, () -> {
            // Open the full create page with OptiFine already selected, so the
            // user gets the same name/icon/version flow as every other loader.
            Bundle args = new Bundle();
            args.putBoolean(VersionCreateFragment.ARG_START_OPTIFINE, true);
            tryLoader(VersionCreateFragment.class, VersionCreateFragment.TAG, args);
        }));

        if (optModpack != null) optModpack.setOnClickListener(v -> pickAndGo(v, options, () ->
                tryLoader(ModpackCreateFragment.class, ModpackCreateFragment.TAG)));

        return dialog;
    }

    private void tryLoader(Class<? extends Fragment> cls, String tag) {
        tryLoader(cls, tag, null);
    }

    private void tryLoader(Class<? extends Fragment> cls, String tag, @Nullable Bundle args) {
        if (!Tools.hasOnlineProfile()) {
            FragmentActivity a = getActivity();
            if (a != null) Tools.hasNoOnlineProfileDialog(a);
            return;
        }
        navigate(cls, tag, args);
    }

    private void pickAndGo(View chosen, View[] rows, Runnable action) {
        if (mClosing) return;
        mClosing = true;
        for (View o : rows) {
            if (o == null || o == chosen) continue;
            o.animate().cancel();
            o.animate().alpha(0.3f).scaleX(0.97f).scaleY(0.97f)
                    .translationX(-6f * getResources().getDisplayMetrics().density)
                    .setDuration(160).setInterpolator(Anime.OUT_QUART).start();
        }
        chosen.animate().cancel();
        chosen.animate().scaleX(1.035f).scaleY(1.035f).alpha(1f)
                .setDuration(150)
                .setInterpolator(Anime.OUT_BACK)
                .withEndAction(() -> closeAnimated(action))
                .start();
    }

    private void closeAnimated(@Nullable Runnable then) {
        if (mSheet == null) {
            dismissAllowingStateLoss();
            if (then != null) then.run();
            return;
        }
        mSheet.animate().cancel();
        mSheet.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f)
                .setDuration(150).setInterpolator(Anime.IN_BACK)
                .withEndAction(() -> {
                    dismissAllowingStateLoss();
                    if (then != null) then.run();
                }).start();
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog d = getDialog();
        if (d != null && d.getWindow() != null) {
            Window w = d.getWindow();
            float dScale = getResources().getDisplayMetrics().density;
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int width = Math.min((int) (MAX_WIDTH_DP * dScale), screenW - (int) (2 * H_MARGIN_DP * dScale));
            w.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
            w.setWindowAnimations(0);
        }
    }

    private void navigate(Class<? extends Fragment> cls, String tag) {
        navigate(cls, tag, null);
    }

    private void navigate(Class<? extends Fragment> cls, String tag, @Nullable Bundle args) {
        FragmentActivity activity = getActivity();
        if (activity == null) return;

        Fragment host = getParentFragment();
        while (host != null && !(host instanceof MainMenuFragment)) {
            host = host.getParentFragment();
        }
        if (host instanceof MainMenuFragment) {
            ((MainMenuFragment) host).openChildPane(cls, tag, args);
        } else {
            Tools.swapFragment(activity, cls, tag, args);
        }
    }
}
