// SPDX-License-Identifier: GPL-3.0-only

package com.best.deskclock.alarms;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.best.deskclock.databinding.AlarmSectionHeaderBinding;

/**
 * v1.3.2: ViewHolder for a label-section header row in the alarm list.
 * Shows the section's label (or "No label") and, for the main section,
 * a star. Long-pressing a labelled header toggles it as the main label;
 * the adapter owns that logic.
 */
public class AlarmSectionHeaderViewHolder extends RecyclerView.ViewHolder {

    public final AlarmSectionHeaderBinding mBinding;

    public AlarmSectionHeaderViewHolder(@NonNull AlarmSectionHeaderBinding binding) {
        super(binding.getRoot());
        mBinding = binding;
    }

    public void bind(@NonNull String title, boolean isMain, @NonNull Typeface typeface,
                     int pinColor, @Nullable View.OnLongClickListener longClickListener) {
        mBinding.sectionTitle.setTypeface(typeface);
        mBinding.sectionTitle.setText(title);

        mBinding.sectionMainPin.setVisibility(isMain ? View.VISIBLE : View.GONE);
        if (isMain) {
            mBinding.sectionMainPin.setImageTintList(ColorStateList.valueOf(pinColor));
        }

        itemView.setOnLongClickListener(longClickListener);
    }
}
