// SPDX-License-Identifier: GPL-3.0-only

package com.best.deskclock.alarms;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.best.deskclock.R;
import com.best.deskclock.databinding.AlarmSectionHeaderBinding;

/**
 * v1.3.2: ViewHolder for a label-section header row in the alarm list.
 * Shows the section's label (or "No label") and, for the main section,
 * a star. Long-pressing a labelled header toggles it as the main label;
 * the adapter owns that logic.
 *
 * v1.3.3: the star is now an always-visible tappable button on every
 * labelled header — outline when the section is not the main label,
 * filled when it is. Tapping it toggles main, same as the long-press,
 * so the feature is discoverable without knowing the gesture.
 */
public class AlarmSectionHeaderViewHolder extends RecyclerView.ViewHolder {

    public final AlarmSectionHeaderBinding mBinding;

    public AlarmSectionHeaderViewHolder(@NonNull AlarmSectionHeaderBinding binding) {
        super(binding.getRoot());
        mBinding = binding;
    }

    public void bind(@NonNull String title, boolean isMain, @NonNull Typeface typeface,
                     int pinColor, @Nullable View.OnLongClickListener longClickListener,
                     @Nullable View.OnClickListener starClickListener) {
        mBinding.sectionTitle.setTypeface(typeface);
        mBinding.sectionTitle.setText(title);

        if (starClickListener == null) {
            // Unlabelled section: there is no label to make main.
            mBinding.sectionMainStar.setVisibility(View.GONE);
            mBinding.sectionMainStar.setOnClickListener(null);
        } else {
            mBinding.sectionMainStar.setVisibility(View.VISIBLE);
            mBinding.sectionMainStar.setImageResource(isMain
                ? R.drawable.ic_star_filled
                : R.drawable.ic_star_outline);
            mBinding.sectionMainStar.setImageTintList(ColorStateList.valueOf(pinColor));
            mBinding.sectionMainStar.setContentDescription(itemView.getContext().getString(isMain
                ? R.string.label_section_main
                : R.string.label_section_set_main));
            mBinding.sectionMainStar.setOnClickListener(starClickListener);
        }

        itemView.setOnLongClickListener(longClickListener);
    }
}
