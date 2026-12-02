package net.kdt.pojavlaunch.fragments;

import static net.kdt.pojavlaunch.Tools.hasNoOnlineProfileDialog;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;

public class SelectAuthFragment extends Fragment {
    public static final String TAG = "AUTH_SELECT_FRAGMENT";

    public SelectAuthFragment(){
        super(R.layout.fragment_select_auth_method);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        View mMicrosoftButton = view.findViewById(R.id.button_microsoft_authentication);
        View mElybyButton = view.findViewById(R.id.button_elyby_authentication);
        View mLocalButton = view.findViewById(R.id.button_local_authentication);
        View mBackButton = view.findViewById(R.id.auth_select_back);

        // Load crisp pixel-art Steve skin head for Local / Offline card
        android.widget.ImageView localHead = view.findViewById(R.id.auth_local_head_icon);
        if (localHead != null) {
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inScaled = false;
            android.graphics.Bitmap steveSkin = android.graphics.BitmapFactory.decodeResource(
                    getResources(), R.drawable.cs_default_skin, opts);
            if (steveSkin != null) {
                android.graphics.Bitmap head = net.kdt.pojavlaunch.value.MinecraftAccount.extractSkinHead(steveSkin);
                steveSkin.recycle();
                if (head != null) {
                    android.graphics.Bitmap crisp = android.graphics.Bitmap.createScaledBitmap(head, 128, 128, false);
                    head.recycle();
                    android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(getResources(), crisp);
                    bd.setFilterBitmap(false);
                    localHead.setImageDrawable(bd);
                }
            }
        }

        if (mBackButton != null) {
            net.kdt.pojavlaunch.UiMotion.pressFeedback(mBackButton);
            mBackButton.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        }

        net.kdt.pojavlaunch.UiMotion.pressFeedback(mMicrosoftButton, mLocalButton, mElybyButton);
        mMicrosoftButton.setOnClickListener(v -> navigateTo(MicrosoftLoginFragment.class, MicrosoftLoginFragment.TAG, null));

        mElybyButton.setOnClickListener(v -> navigateTo(ElybyLoginFragment.class, ElybyLoginFragment.TAG, null));

        mLocalButton.setOnClickListener(v -> hasNoOnlineProfileDialog(requireActivity(),
                () -> navigateTo(LocalLoginFragment.class, LocalLoginFragment.TAG, null)));

        // Staggered rise-in: header first, then the three cards, then the note
        float rise = 18f * getResources().getDisplayMetrics().density;
        animateIn(view.findViewById(R.id.auth_header), 0, rise);
        animateIn(mMicrosoftButton, 90, rise);
        animateIn(mLocalButton, 180, rise);
        animateIn(mElybyButton, 270, rise);
        animateIn(view.findViewById(R.id.auth_footnote), 360, rise);
    }

    private void animateIn(@Nullable View v, long delayMs, float rise) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationY(rise);
        v.setScaleX(0.95f);
        v.setScaleY(0.95f);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(delayMs)
                .setDuration(430)
                .setInterpolator(net.kdt.pojavlaunch.utils.animation.MotionCurves.SPRING_SOFT)
                .start();
    }

    /** Navigate within right pane if inside MainMenuFragment, otherwise full-screen swap. */
    private void navigateTo(Class<? extends Fragment> cls, String tag, android.os.Bundle args) {
        Fragment parent = getParentFragment();
        if (parent instanceof MainMenuFragment) {
            ((MainMenuFragment) parent).openChildPane(cls, tag, args);
        } else {
            Tools.swapFragment(requireActivity(), cls, tag, args);
        }
    }
}