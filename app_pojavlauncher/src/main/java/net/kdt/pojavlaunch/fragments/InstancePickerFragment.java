package net.kdt.pojavlaunch.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.profiles.ProfileAdapter;
import net.kdt.pojavlaunch.profiles.ProfileAdapterExtra;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Shown in the right pane (landscape) when the user taps the instance spinner.
 * Uses the same item_version_profile_layout + ProfileAdapter.setView() as the
 * spinner popup, so icon sizing is identical. Adds a "New instance" row at top.
 */
public class InstancePickerFragment extends Fragment {

    public static final String TAG = "InstancePickerFragment";

    public InstancePickerFragment() {
        super(R.layout.fragment_instance_picker);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        // Back button — delegates to activity so the right pane pops correctly
        view.findViewById(R.id.instance_picker_back)
                .setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());

        RecyclerView recycler = view.findViewById(R.id.instance_picker_recycler);
        recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        recycler.setItemAnimator(new DefaultItemAnimator());

        LauncherProfiles.load();
        Map<String, MinecraftProfile> profiles = LauncherProfiles.mainProfileJson.profiles;
        List<String> keys = new ArrayList<>();
        // Validate profiles — skip null keys, null/empty names
        if (profiles != null) {
            for (Map.Entry<String, MinecraftProfile> entry : LauncherProfiles.getOrderedEntries()) {
                String key = entry.getKey();
                MinecraftProfile p = entry.getValue();
                if (key == null || key.isEmpty()) continue;
                if (p == null || p.name == null || p.name.trim().isEmpty()) continue;
                keys.add(key);
            }
        }
        String selected = LauncherPreferences.DEFAULT_PREF
                .getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "");

        ProfileAdapter profileAdapter = new ProfileAdapter(new ProfileAdapterExtra[0]);

        recycler.setAdapter(new InstanceAdapter(keys, profiles, profileAdapter, selected,
                profileKey -> {
                    Fragment parentFrag = getParentFragment();
                    if (parentFrag instanceof MainMenuFragment) {
                        ((MainMenuFragment) parentFrag).selectInstance(profileKey);
                    } else {
                        LauncherPreferences.DEFAULT_PREF.edit()
                                .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, profileKey)
                                .apply();
                        try {
                            LauncherProfiles.load();
                            Map<String, MinecraftProfile> map = LauncherProfiles.mainProfileJson != null
                                    ? LauncherProfiles.mainProfileJson.profiles : null;
                            MinecraftProfile picked = map != null ? map.get(profileKey) : null;
                            List<String> order = new ArrayList<>();
                            for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.getOrderedEntries()) {
                                if (e.getKey() != null && !e.getKey().isEmpty()) order.add(e.getKey());
                            }
                            order.remove(profileKey);
                            if (picked != null && picked.favorite) {
                                order.add(0, profileKey);
                            } else {
                                int favs = 0;
                                if (map != null) {
                                    for (String k : order) {
                                        MinecraftProfile mp = map.get(k);
                                        if (mp != null && mp.favorite) favs++;
                                    }
                                }
                                order.add(Math.min(favs, order.size()), profileKey);
                            }
                            LauncherProfiles.applyProfileOrder(order);
                        } catch (Throwable ignored) {}
                        Tools.removeCurrentFragment(requireActivity());
                    }
                },
                () -> {
                    // "New instance" tapped — open the creation-type chooser
                    // (Normal Version / Client / Mod Pack). The dialog itself
                    // routes into the right pane or full-screen as appropriate.
                    CreationTypeDialog.show(InstancePickerFragment.this);
                }));
    }

    // ── Adapter ──────────────────────────────────────────────────────────────

    interface OnInstanceSelected { void onSelected(String profileKey); }
    interface OnCreateNew        { void onCreate(); }

    static class InstanceAdapter extends RecyclerView.Adapter<InstanceAdapter.VH> {

        private static final int VIEW_TYPE_CREATE   = 0;
        private static final int VIEW_TYPE_INSTANCE = 1;

        private final List<String> mKeys;
        private final Map<String, MinecraftProfile> mProfiles;
        private final ProfileAdapter mProfileAdapter; // used for rendering via setView
        private String mSelectedKey;
        private final OnInstanceSelected mOnSelect;
        private final OnCreateNew mOnCreate;

        InstanceAdapter(List<String> keys, Map<String, MinecraftProfile> profiles,
                        ProfileAdapter profileAdapter, String selectedKey,
                        OnInstanceSelected onSelect, OnCreateNew onCreate) {
            mKeys           = keys;
            mProfiles       = profiles;
            mProfileAdapter = profileAdapter;
            mSelectedKey    = selectedKey;
            mOnSelect       = onSelect;
            mOnCreate       = onCreate;
        }

        @Override
        public int getItemViewType(int position) {
            return position == 0 ? VIEW_TYPE_CREATE : VIEW_TYPE_INSTANCE;
        }

        @Override
        public int getItemCount() {
            return mKeys.size() + 1; // +1 for "New instance"
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // Use the exact same layout the spinner popup uses
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_version_profile_layout, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            if (getItemViewType(position) == VIEW_TYPE_CREATE) {
                // Render the "New instance" extra via ProfileAdapter
                ProfileAdapterExtra extra = new ProfileAdapterExtra(
                        0,
                        R.string.create_profile,
                        h.itemView.getContext().getDrawable(R.drawable.ic_add));
                mProfileAdapter.setViewExtra(h.itemView, extra);
                h.itemView.setBackgroundResource(R.drawable.bg_zero_ripple_card);
                if (h.itemView instanceof TextView) {
                    ((TextView) h.itemView).setTextColor(0xFFA78BFA);
                }
                h.itemView.setOnClickListener(v -> mOnCreate.onCreate());
                return;
            }

            String key = mKeys.get(position - 1); // offset by 1 for create row
            MinecraftProfile p = mProfiles.get(key);

            boolean isSelected = key.equals(mSelectedKey);
            // Let ProfileAdapter.setView() handle icon + label — identical to spinner popup
            mProfileAdapter.setView(h.itemView, key, isSelected);
            h.itemView.setBackgroundResource(isSelected
                    ? R.drawable.pe_zero_card_selected
                    : R.drawable.bg_zero_ripple_card);
            if (h.itemView instanceof TextView) {
                ((TextView) h.itemView).setTextColor(0xFFFFFFFF);
            }

            h.itemView.setOnClickListener(v -> {
                String prev = mSelectedKey;
                mSelectedKey = key;
                int prevIdx = mKeys.indexOf(prev);
                if (prevIdx >= 0) notifyItemChanged(prevIdx + 1);
                notifyItemChanged(position);
                mOnSelect.onSelected(key);
            });
        }

        static class VH extends RecyclerView.ViewHolder {
            VH(@NonNull View v) { super(v); }
        }
    }
}