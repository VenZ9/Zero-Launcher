package net.kdt.pojavlaunch.fragments;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;
import net.kdt.pojavlaunch.ui.AuthSkinPreviewHelper;

public class MicrosoftLoginFragment extends Fragment {
    public static final String TAG = "MICROSOFT_LOGIN_FRAGMENT";
    private static final String STATE_WEB_ACTIVE = "ms_web_active";

    private WebView mWebview;
    private View mRoot;
    private View mIntroPane;
    private View mWebFrame;
    private boolean mBlankClient = true;
    private boolean mWebActive = false;
    @Nullable private AuthSkinPreviewHelper mSkinPreview;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_microsoft_login, container, false);
        mRoot = root;
        mWebview = root.findViewById(R.id.microsoft_login_webview);
        mIntroPane = root.findViewById(R.id.ms_intro_pane);
        mWebFrame = root.findViewById(R.id.ms_web_frame);

        mSkinPreview = new AuthSkinPreviewHelper(requireContext());
        mSkinPreview.attach(root, getString(R.string.zero_auth_ms_title));

        View backBtn = root.findViewById(R.id.auth_back_button);
        if (backBtn != null) {
            net.kdt.pojavlaunch.UiMotion.pressFeedback(backBtn);
            backBtn.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        }

        View webBack = root.findViewById(R.id.ms_web_back);
        if (webBack != null) {
            net.kdt.pojavlaunch.UiMotion.pressFeedback(webBack);
            webBack.setOnClickListener(v -> showIntroPane());
        }

        View startBtn = root.findViewById(R.id.ms_start_login_btn);
        if (startBtn != null) {
            net.kdt.pojavlaunch.UiMotion.pressFeedback(startBtn);
            startBtn.setOnClickListener(v -> beginMicrosoftWebFlow());
        }

        setWebViewSettings();
        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_WEB_ACTIVE, false)) {
            showWebPane(false);
            restoreWebViewState(savedInstanceState);
        } else {
            showIntroPane();
        }

        View brand = root.findViewById(R.id.ms_brand_column);
        if (brand != null) {
            net.kdt.pojavlaunch.Anime.in(brand, net.kdt.pojavlaunch.Anime.Fx.FADE_RIGHT, 40, 500, net.kdt.pojavlaunch.Anime.OUT_EXPO);
        }
        if (mIntroPane != null) {
            net.kdt.pojavlaunch.Anime.in(mIntroPane, net.kdt.pojavlaunch.Anime.Fx.FADE_LEFT, 90, 500, net.kdt.pojavlaunch.Anime.OUT_EXPO);
        }
        return root;
    }

    private void beginMicrosoftWebFlow() {
        showWebPane(true);
        setStatus("// opening login.live.com");
        startNewSession();
    }

    private void showIntroPane() {
        mWebActive = false;
        if (mWebview != null) mWebview.stopLoading();
        if (mWebFrame != null) mWebFrame.setVisibility(View.GONE);
        if (mIntroPane != null) {
            mIntroPane.setVisibility(View.VISIBLE);
            mIntroPane.setAlpha(0f);
            mIntroPane.animate().alpha(1f).setDuration(200).start();
        }
    }

    private void showWebPane(boolean animate) {
        mWebActive = true;
        if (mIntroPane != null) mIntroPane.setVisibility(View.GONE);
        if (mWebFrame != null) {
            mWebFrame.setVisibility(View.VISIBLE);
            if (animate) {
                mWebFrame.setAlpha(0f);
                mWebFrame.animate().alpha(1f).setDuration(220).start();
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setWebViewSettings() {
        WebSettings settings = mWebview.getSettings();
        settings.setJavaScriptEnabled(true);
        mWebview.setWebViewClient(new WebViewTrackClient());
        mBlankClient = false;
    }

    private void startNewSession() {
        CookieManager.getInstance().removeAllCookies((b) -> {
            if (mWebview == null) return;
            mWebview.clearHistory();
            mWebview.clearCache(true);
            mWebview.clearFormData();
            mWebview.clearHistory();
            mWebview.loadUrl("https://login.live.com/oauth20_authorize.srf" +
                    "?client_id=00000000402b5328" +
                    "&response_type=code" +
                    "&scope=service%3A%3Auser.auth.xboxlive.com%3A%3AMBI_SSL" +
                    "&redirect_url=https%3A%2F%2Flogin.live.com%2Foauth20_desktop.srf");
        });
    }

    private void restoreWebViewState(Bundle savedInstanceState) {
        Log.i("MSAuthFragment", "Restoring state...");
        if (mWebview.restoreState(savedInstanceState) == null) {
            Log.w("MSAuthFragment", "Failed to restore state, starting afresh");
            startNewSession();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (mBlankClient && mWebview != null) {
            mWebview.setWebViewClient(new WebViewTrackClient());
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean(STATE_WEB_ACTIVE, mWebActive);
        if (mWebview != null) {
            mWebview.setWebViewClient(new WebViewClient());
            mBlankClient = true;
            mWebview.saveState(outState);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mWebview != null) mWebview.onResume();
        if (mSkinPreview != null) mSkinPreview.onResume();
    }

    @Override
    public void onPause() {
        if (mWebview != null) {
            mWebview.onPause();
            mWebview.stopLoading();
        }
        if (mSkinPreview != null) mSkinPreview.onPause();
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (mWebview != null) {
            android.view.ViewParent parent = mWebview.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(mWebview);
            mWebview.stopLoading();
            mWebview.setWebViewClient(null);
            mWebview.destroy();
            mWebview = null;
        }
        super.onDestroyView();
    }

    private void setStatus(String text) {
        if (mRoot == null) return;
        android.widget.TextView status = mRoot.findViewById(R.id.ms_status);
        if (status != null) status.setText(text);
    }

    public boolean canGoBack() {
        return mWebActive && mWebview != null && (mWebview.canGoBack() || mWebActive);
    }

    public void goBack() {
        if (mWebview != null && mWebview.canGoBack()) {
            mWebview.goBack();
        } else if (mWebActive) {
            showIntroPane();
        }
    }

    class WebViewTrackClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (url.startsWith("ms-xal-00000000402b5328")) {
                ExtraCore.setValue(ExtraConstants.MICROSOFT_LOGIN_TODO, Uri.parse(url));
                setStatus("// token received — Xbox handshake…");
                Toast.makeText(view.getContext(), "Login started !", Toast.LENGTH_SHORT).show();
                Fragment parent = getParentFragment();
                while (parent != null && !(parent instanceof MainMenuFragment)) {
                    parent = parent.getParentFragment();
                }
                if (parent instanceof MainMenuFragment) {
                    ((MainMenuFragment) parent).clearRightPane();
                } else {
                    Tools.backToMainMenu(requireActivity());
                }
                return true;
            }
            if (url.contains("res=cancel")) {
                showIntroPane();
                return true;
            }
            return super.shouldOverrideUrlLoading(view, url);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            try {
                String host = Uri.parse(url).getHost();
                setStatus("// loading " + (host != null ? host : "…"));
                if (mRoot != null) {
                    View progress = mRoot.findViewById(R.id.ms_progress);
                    if (progress != null) progress.setVisibility(View.VISIBLE);
                }
            } catch (Throwable ignored) {}
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            try {
                if (mRoot == null) return;
                View progress = mRoot.findViewById(R.id.ms_progress);
                if (progress != null) progress.setVisibility(View.GONE);
                String host = Uri.parse(url).getHost();
                setStatus(host != null ? host : "Microsoft login");
            } catch (Throwable ignored) {}
        }
    }
}
