// SPDX-License-Identifier: GPL-3.0-only

package com.best.deskclock.dialogfragment;

import static androidx.core.util.TypedValueCompat.dpToPx;
import static com.best.deskclock.DeskClockApplication.getDefaultSharedPreferences;

import android.app.Dialog;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;

import com.best.deskclock.R;
import com.best.deskclock.base.AppExecutors;
import com.best.deskclock.data.SettingsDAO;
import com.best.deskclock.databinding.DialogMultiListPreferenceCustomBinding;
import com.best.deskclock.provider.Alarm;
import com.best.deskclock.uicomponents.CustomDialog;
import com.best.deskclock.utils.ThemeUtils;
import com.best.deskclock.utils.Utils;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Alarm groups (upstream categories) with a master toggle per group.
 * Switch state is derived: ON only when every member alarm is enabled.
 * Flipping a switch reports the request to the host fragment, which applies
 * it through AlarmUpdateHandler.asyncSetGroupEnabled (enabled only — times
 * and settings are never touched by the toggle).
 */
public class AlarmGroupsDialogFragment extends DialogFragment {

    public static final String TAG = "alarm_groups_dialog";

    public static final String REQUEST_KEY = "request_alarm_group_toggle";
    public static final String RESULT_CATEGORY_ID = "result_group_category_id";
    public static final String RESULT_ENABLED = "result_group_enabled";

    private DialogMultiListPreferenceCustomBinding mBinding;
    private Typeface mTypeface;

    @NonNull
    public static AlarmGroupsDialogFragment newInstance() {
        return new AlarmGroupsDialogFragment();
    }

    public static void show(@NonNull FragmentManager manager,
                            @NonNull AlarmGroupsDialogFragment fragment) {
        Utils.showDialogFragment(manager, fragment, TAG);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        mTypeface = ThemeUtils.loadFont(
            SettingsDAO.getGeneralFont(getDefaultSharedPreferences(requireContext())));
        mBinding = DialogMultiListPreferenceCustomBinding.inflate(getLayoutInflater());
        loadGroups();

        return CustomDialog.create(
            requireContext(),
            null,
            AppCompatResources.getDrawable(requireContext(), R.drawable.ic_folder),
            getString(R.string.alarm_groups_title),
            null,
            mBinding.getRoot(),
            getString(R.string.label_done),
            null,
            null,
            null,
            getString(R.string.new_group),
            null,
            alertDialog -> alertDialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> {
                    // Creation is handled by AlarmFragment's existing
                    // CategoryDialogFragment result listener; just refresh
                    // this list once it has had a moment to insert.
                    CategoryDialogFragment.show(getParentFragmentManager(),
                        CategoryDialogFragment.newInstance());
                    if (mBinding != null) {
                        mBinding.getRoot().postDelayed(this::loadGroups, 800);
                    }
                }),
            CustomDialog.SoftInputMode.NONE
        );
    }

    @Override
    public void onResume() {
        super.onResume();
        loadGroups();
    }

    @Override
    public void onDestroyView() {
        mBinding = null;
        super.onDestroyView();
    }

    private void loadGroups() {
        if (mBinding == null || !isAdded()) {
            return;
        }
        Context appContext = requireContext().getApplicationContext();
        ContentResolver cr = appContext.getContentResolver();

        AppExecutors.getDiskIO().execute(() -> {
            LinkedHashMap<Long, String> groups = Alarm.getCategories(cr);
            // categoryId -> [memberCount, enabledCount]
            Map<Long, int[]> counts = new LinkedHashMap<>();
            // categoryId -> labels of member alarms (v1.3.1: shown under
            // each group name so members are identifiable at a glance)
            Map<Long, List<String>> memberLabels = new LinkedHashMap<>();
            for (Long id : groups.keySet()) {
                counts.put(id, new int[]{0, 0});
                memberLabels.put(id, new ArrayList<>());
            }
            for (Alarm alarm : Alarm.getAlarms(cr, null)) {
                if (alarm.categoryIds == null) {
                    continue;
                }
                for (long categoryId : alarm.categoryIds) {
                    int[] c = counts.get(categoryId);
                    if (c != null) {
                        c[0]++;
                        if (alarm.enabled) {
                            c[1]++;
                        }
                        if (alarm.label != null && !alarm.label.isEmpty()) {
                            memberLabels.get(categoryId).add(alarm.label);
                        }
                    }
                }
            }

            AppExecutors.getMainThread().post(() -> {
                if (mBinding != null && isAdded()) {
                    populate(groups, counts, memberLabels);
                }
            });
        });
    }

    private void populate(@NonNull LinkedHashMap<Long, String> groups,
                          @NonNull Map<Long, int[]> counts,
                          @NonNull Map<Long, List<String>> memberLabels) {
        LinearLayout container = mBinding.multiSelectionListOptions;
        container.removeAllViews();

        if (groups.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText(R.string.no_groups_yet);
            empty.setTypeface(mTypeface);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            int pad = (int) dpToPx(16, getResources().getDisplayMetrics());
            empty.setPadding(0, pad, 0, pad);
            container.addView(empty);
            return;
        }

        int minHeight = (int) dpToPx(56, getResources().getDisplayMetrics());

        for (Map.Entry<Long, String> entry : groups.entrySet()) {
            long categoryId = entry.getKey();
            int[] c = counts.getOrDefault(categoryId, new int[]{0, 0});
            int members = c[0];
            int enabledCount = c[1];

            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(minHeight);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout textColumn = new LinearLayout(requireContext());
            textColumn.setOrientation(LinearLayout.VERTICAL);
            textColumn.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView label = new TextView(requireContext());
            label.setTypeface(mTypeface);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            label.setText(getString(R.string.group_member_count,
                entry.getValue(), enabledCount, members));
            textColumn.addView(label);

            // v1.3.1: member labels under the group name, when members
            // have labels — "Work (2 of 3 on)" / "Gym, Early shift".
            List<String> labels = memberLabels.get(categoryId);
            if (labels != null && !labels.isEmpty()) {
                TextView memberLabelsView = new TextView(requireContext());
                memberLabelsView.setTypeface(mTypeface);
                memberLabelsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                TypedValue secondary = new TypedValue();
                requireContext().getTheme().resolveAttribute(
                    android.R.attr.textColorSecondary, secondary, true);
                memberLabelsView.setTextColor(secondary.data);
                memberLabelsView.setText(TextUtils.join(", ", labels));
                textColumn.addView(memberLabelsView);
            }

            row.addView(textColumn);

            MaterialSwitch toggle = new MaterialSwitch(requireContext());
            // Derived state: ON only if the group has members and all are on.
            toggle.setChecked(members > 0 && enabledCount == members);
            toggle.jumpDrawablesToCurrentState();
            toggle.setEnabled(members > 0);
            toggle.setContentDescription(entry.getValue());
            toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
                Bundle result = new Bundle();
                result.putLong(RESULT_CATEGORY_ID, categoryId);
                result.putBoolean(RESULT_ENABLED, isChecked);
                getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
                // Refresh the counts once the updates have landed.
                if (mBinding != null) {
                    mBinding.getRoot().postDelayed(this::loadGroups, 600);
                }
            });
            row.addView(toggle);

            container.addView(row);
        }
    }
}
