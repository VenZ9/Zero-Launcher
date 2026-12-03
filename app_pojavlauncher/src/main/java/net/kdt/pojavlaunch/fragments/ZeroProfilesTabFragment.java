package net.kdt.pojavlaunch.fragments;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileDialogHelper;
import net.kdt.pojavlaunch.zero.profiles.ZProfileArchiveService;

/** Dedicated navigation destination for the existing Zero Profiles service. */
public final class ZeroProfilesTabFragment extends Fragment implements ZeroProfileDialogHelper.TransferHost {
    public static final String TAG = "ZeroProfilesTabFragment";
    private static final int REQUEST_EXPORT = 7101;
    private static final int REQUEST_IMPORT = 7102;
    private String mExportProfileId;
    private ZProfileArchiveService.ExportMode mExportMode;

    public ZeroProfilesTabFragment() { super(); }

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        if (state != null) {
            mExportProfileId = state.getString("export_profile_id");
            String mode = state.getString("export_mode");
            if (mode != null) mExportMode = ZProfileArchiveService.ExportMode.valueOf(mode);
        }
    }

    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("export_profile_id", mExportProfileId);
        if (mExportMode != null) out.putString("export_mode", mExportMode.name());
    }

    @Nullable @Override public View onCreateView(@NonNull android.view.LayoutInflater inflater,
            @Nullable android.view.ViewGroup container, @Nullable Bundle state) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        root.setBackgroundColor(getResources().getColor(R.color.zero_bg));
        TextView title = new TextView(requireContext());
        title.setText("Zero Profiles"); title.setTextSize(24); title.setTextColor(0xFFFFFFFF);
        root.addView(title);
        Button open = new Button(requireContext()); open.setText("Profiles, history & import/export");
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-2, -2);
        buttonParams.topMargin = dp(8); root.addView(open, buttonParams); open.setOnClickListener(v -> openHub());
        android.widget.ScrollView scroll=new android.widget.ScrollView(requireContext());
        LinearLayout cards=new LinearLayout(requireContext());cards.setOrientation(LinearLayout.VERTICAL);scroll.addView(cards);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LauncherProfiles.load();
        String active=LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE,"");
        android.graphics.Bitmap skin=null;
        String minecraftUsername="Minecraft account unavailable";
        try { String accountName=net.kdt.pojavlaunch.PojavProfile.getCurrentProfileName(requireContext());
            net.kdt.pojavlaunch.value.MinecraftAccount account=net.kdt.pojavlaunch.PojavProfile.getCurrentProfileContent(requireContext(),accountName);
            if(account!=null){minecraftUsername=account.username;skin=net.kdt.pojavlaunch.ui.SkinHead3DRenderer.resolve(getResources(),account);}
        } catch(Throwable ignored){}
        for(java.util.Map.Entry<String,MinecraftProfile> entry:LauncherProfiles.getOrderedEntries()) {
            if(entry.getKey()==null||entry.getValue()==null)continue;
            boolean selected=entry.getKey().equals(active);
            LinearLayout card=new LinearLayout(requireContext());card.setOrientation(LinearLayout.HORIZONTAL);card.setGravity(android.view.Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14),dp(12),dp(14),dp(12));card.setBackgroundColor(selected?0xFF292035:0xFF18181B);
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);cardParams.topMargin=dp(10);cards.addView(card,cardParams);
            ImageView avatar=new ImageView(requireContext());avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if(skin!=null)avatar.setImageBitmap(skin);else avatar.setImageResource(R.drawable.ic_zero_nav_home);
            card.addView(avatar,new LinearLayout.LayoutParams(dp(52),dp(52)));
            LinearLayout info=new LinearLayout(requireContext());info.setOrientation(LinearLayout.VERTICAL);info.setPadding(dp(12),0,dp(8),0);
            card.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView profileName=new TextView(requireContext());profileName.setText(entry.getValue().name==null?entry.getKey():entry.getValue().name);
            profileName.setTextColor(0xFFFFFFFF);profileName.setTextSize(16);info.addView(profileName);
            TextView details=new TextView(requireContext());details.setText(minecraftUsername+" · "+(entry.getValue().lastVersionId==null?"version not set":entry.getValue().lastVersionId));
            details.setTextColor(0xFFA0A5B0);details.setTextSize(12);info.addView(details);
            Button switchButton=new Button(requireContext());switchButton.setText(selected?"Active":"Switch");switchButton.setEnabled(!selected);card.addView(switchButton);
            switchButton.setOnClickListener(v->{LauncherPreferences.DEFAULT_PREF.edit().putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE,entry.getKey()).apply();
                net.kdt.pojavlaunch.extra.ExtraCore.setValue(net.kdt.pojavlaunch.extra.ExtraConstants.REFRESH_VERSION_SPINNER,entry.getKey());
                Toast.makeText(requireContext(),"Selected "+(entry.getValue().name==null?entry.getKey():entry.getValue().name),Toast.LENGTH_SHORT).show();
                Tools.swapFragment(requireActivity(), ZeroProfilesTabFragment.class, TAG, null);});
        }
        return root;
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private void openHub() {
        String key = LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        MinecraftProfile profile = null;
        if (key != null) {
            LauncherProfiles.load();
            if (LauncherProfiles.mainProfileJson != null && LauncherProfiles.mainProfileJson.profiles != null)
                profile = LauncherProfiles.mainProfileJson.profiles.get(key);
        }
        ZeroProfileDialogHelper.showHub(requireContext(), key, profile, this);
    }

    @Override public void onRequestExportZProfile(@NonNull String profileId, @NonNull ZProfileArchiveService.ExportMode mode) {
        mExportProfileId = profileId; mExportMode = mode;
        IntentLauncher.createDocument(this, profileId + ".zprofile", REQUEST_EXPORT);
    }
    @Override public void onRequestImportZProfile() {
        IntentLauncher.openDocument(this, REQUEST_IMPORT);
    }
    @Override public void onRequestPickZexPackage() {}

    @Override public void onActivityResult(int requestCode, int resultCode, @Nullable android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQUEST_EXPORT && mExportProfileId != null && mExportMode != null)
            ZeroProfileDialogHelper.handleExportUri(requireContext(), mExportProfileId, mExportMode, data.getData());
        else if (requestCode == REQUEST_IMPORT)
            ZeroProfileDialogHelper.handleImportUri(requireContext(), data.getData());
    }

    private static final class IntentLauncher {
        static void createDocument(Fragment f, String name, int code) {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                    .setType("application/zip").putExtra(android.content.Intent.EXTRA_TITLE, name)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE);
            f.startActivityForResult(i, code);
        }
        static void openDocument(Fragment f, int code) {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*").addCategory(android.content.Intent.CATEGORY_OPENABLE);
            f.startActivityForResult(i, code);
        }
    }
}
