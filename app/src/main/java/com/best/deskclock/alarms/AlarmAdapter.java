// SPDX-License-Identifier: GPL-3.0-only

package com.best.deskclock.alarms;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.HapticFeedbackConstantsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.best.deskclock.DeskClockApplication;
import com.best.deskclock.R;
import com.best.deskclock.data.SettingsDAO;
import com.best.deskclock.data.Weekdays;
import com.best.deskclock.databinding.AlarmItemBinding;
import com.best.deskclock.databinding.AlarmSectionHeaderBinding;
import com.best.deskclock.provider.Alarm;
import com.best.deskclock.uidata.UiConfig;
import com.best.deskclock.utils.ClockUtils;
import com.best.deskclock.utils.ThemeUtils;
import com.best.deskclock.utils.Utils;
import com.google.android.material.color.MaterialColors;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TimeZone;

public class AlarmAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final String PAYLOAD_UPDATE_BACKGROUND = "PAYLOAD_UPDATE_BACKGROUND";
    private static final String PAYLOAD_UPDATE_SETTINGS = "PAYLOAD_UPDATE_SETTINGS";

    // v1.3.2: the alarm list is organised into label sections. Each section
    // renders as a header row followed by its alarm rows.
    private static final int VIEW_TYPE_ALARM = 0;
    private static final int VIEW_TYPE_SECTION_HEADER = 1;

    /**
     * One display row: either a section header ({@code holder == null}) or an
     * alarm. Alarm rows know their index within their section and the section
     * size so each section can draw ONE merged outline (top/middle/bottom
     * shapes), with a standalone alarm getting the single "pill" shape.
     */
    private static final class Row {
        @Nullable final AlarmItemHolder holder;
        @Nullable final String label;
        final boolean main;
        final int indexInSection;
        final int sectionSize;

        private Row(@Nullable AlarmItemHolder holder, @Nullable String label, boolean main,
                    int indexInSection, int sectionSize) {
            this.holder = holder;
            this.label = label;
            this.main = main;
            this.indexInSection = indexInSection;
            this.sectionSize = sectionSize;
        }

        static Row header(@Nullable String label, boolean main) {
            return new Row(null, label, main, 0, 0);
        }

        static Row alarm(@NonNull AlarmItemHolder holder, @Nullable String label, boolean main,
                         int indexInSection, int sectionSize) {
            return new Row(holder, label, main, indexInSection, sectionSize);
        }
    }

    private final Context mContext;
    private UiConfig.Fonts mFonts;
    private final UiConfig.DateFormat mDateFormat;
    private final UiConfig.Screen mScreen;
    private final UiConfig.Haptics mHaptics;
    private List<AlarmItemHolder> mItems = new ArrayList<>();
    private List<AlarmItemHolder> mAllItems = new ArrayList<>();
    private List<Row> mRows = new ArrayList<>();
    private String mCurrentQuery = "";
    private final AlarmStateProvider mStateProvider;
    private Weekdays.Order mWeekdayOrder;
    private boolean mIs24HourMode;
    private CharSequence mFormat12;
    private CharSequence mFormat24;
    private final SimpleDateFormat mDateFormatNoYear;
    private final SimpleDateFormat mDateFormatWithYear;
    private final boolean mUseExpressiveBackground;

    private final Drawable.ConstantState mBgSingle;
    private final Drawable.ConstantState mBgTop;
    private final Drawable.ConstantState mBgMiddle;
    private final Drawable.ConstantState mBgBottom;
    private final Drawable.ConstantState mBgStandard;

    public AlarmAdapter(@NonNull Context context, @NonNull UiConfig.Fonts fonts, @NonNull UiConfig.DateFormat dateConfig,
                        @NonNull UiConfig.Screen screen, @NonNull UiConfig.CardStyle cardStyle, @NonNull UiConfig.Haptics haptics,
                        @NonNull Weekdays.Order weekdayOrder, boolean is24HourMode, @NonNull AlarmStateProvider stateProvider) {

        setHasStableIds(true);

        mContext = context.getApplicationContext();
        mFonts = fonts;
        mDateFormat = dateConfig;
        mScreen = screen;
        mHaptics = haptics;
        mWeekdayOrder = weekdayOrder;
        mStateProvider = stateProvider;
        mIs24HourMode = is24HourMode;
        mDateFormatNoYear = new SimpleDateFormat(dateConfig.pattern(), dateConfig.locale());
        mDateFormatWithYear = new SimpleDateFormat(dateConfig.patternWithYear(), dateConfig.locale());
        mUseExpressiveBackground = !screen.isTablet() && !screen.isLandscape();

        if (mUseExpressiveBackground) {
            // Phone in portrait mode: generate the 4 expressive shapes with their ripple effect
            mBgSingle = ThemeUtils.rippleDrawable(context,
                ThemeUtils.expressiveCardBackground(context, screen.metrics(), cardStyle.isBackgroundDisplayed(),
                    cardStyle.isBorderDisplayed(), cardStyle.isAmoledDarkMode(), 0, 1)).getConstantState();
            mBgTop = ThemeUtils.rippleDrawable(context,
                ThemeUtils.expressiveCardBackground(context, screen.metrics(), cardStyle.isBackgroundDisplayed(),
                    cardStyle.isBorderDisplayed(), cardStyle.isAmoledDarkMode(), 0, 3)).getConstantState();
            mBgMiddle = ThemeUtils.rippleDrawable(context,
                ThemeUtils.expressiveCardBackground(context, screen.metrics(), cardStyle.isBackgroundDisplayed(),
                    cardStyle.isBorderDisplayed(), cardStyle.isAmoledDarkMode(), 1, 3)).getConstantState();
            mBgBottom = ThemeUtils.rippleDrawable(context,
                ThemeUtils.expressiveCardBackground(context, screen.metrics(), cardStyle.isBackgroundDisplayed(),
                    cardStyle.isBorderDisplayed(), cardStyle.isAmoledDarkMode(), 2, 3)).getConstantState();
            mBgStandard = null;
        } else {
            // Tablet / Landscape: all cards are standard
            mBgStandard = ThemeUtils.rippleDrawable(
                context, ThemeUtils.cardBackground(context, screen.metrics(), cardStyle.isBackgroundDisplayed(),
                    cardStyle.isBorderDisplayed(), cardStyle.isAmoledDarkMode())).getConstantState();
            mBgSingle = mBgTop = mBgMiddle = mBgBottom = null;
        }

        generateTimeFormats();
    }

    public boolean is24HourFormat() { return mIs24HourMode; }
    public UiConfig.Fonts getFonts() { return mFonts; }
    public UiConfig.DateFormat getDateFormat() { return mDateFormat; }
    public UiConfig.Screen getScreen() { return mScreen; }
    public UiConfig.Haptics getHaptics() { return mHaptics; }
    public Weekdays.Order getWeekdayOrder() { return mWeekdayOrder; }
    public AlarmStateProvider getStateProvider() { return mStateProvider; }
    public boolean isUseExpressiveBackground() { return mUseExpressiveBackground; }
    public Drawable.ConstantState getBgSingle() { return mBgSingle; }
    public Drawable.ConstantState getBgTop() { return mBgTop; }
    public Drawable.ConstantState getBgMiddle() { return mBgMiddle; }
    public Drawable.ConstantState getBgBottom() { return mBgBottom; }
    public Drawable.ConstantState getBgStandard() { return mBgStandard; }
    public CharSequence getFormat12() { return mFormat12; }
    public CharSequence getFormat24() { return mFormat24; }
    public SimpleDateFormat getDateFormat(@NonNull TimeZone timeZone, boolean withYear) {
        SimpleDateFormat sdf = withYear ? mDateFormatWithYear : mDateFormatNoYear;
        sdf.setTimeZone(timeZone);
        return sdf;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());

        if (viewType == VIEW_TYPE_SECTION_HEADER) {
            return new AlarmSectionHeaderViewHolder(
                AlarmSectionHeaderBinding.inflate(inflater, parent, false));
        }

        return new AlarmItemViewHolder(AlarmItemBinding.inflate(inflater, parent, false), this);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (holder instanceof AlarmSectionHeaderViewHolder headerHolder) {
            bindSectionHeader(headerHolder, mRows.get(position));
            return;
        }

        AlarmItemViewHolder alarmHolder = (AlarmItemViewHolder) holder;

        if (!payloads.isEmpty()) {
            if (payloads.contains(PAYLOAD_UPDATE_SETTINGS)) {
                alarmHolder.applySettings();

                AlarmItemHolder itemHolder = mRows.get(position).holder;
                alarmHolder.bind(Objects.requireNonNull(itemHolder));
            } else if (payloads.contains(PAYLOAD_UPDATE_BACKGROUND)) {
                alarmHolder.updateBackground();
            }
        } else {
            super.onBindViewHolder(holder, position, payloads);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof AlarmSectionHeaderViewHolder headerHolder) {
            bindSectionHeader(headerHolder, mRows.get(position));
            return;
        }

        AlarmItemViewHolder alarmHolder = (AlarmItemViewHolder) holder;
        alarmHolder.applySettings();

        alarmHolder.bind(Objects.requireNonNull(mRows.get(position).holder));
    }

    @Override
    public int getItemViewType(int position) {
        return mRows.get(position).holder == null ? VIEW_TYPE_SECTION_HEADER : VIEW_TYPE_ALARM;
    }

    @Override
    public int getItemCount() {
        return mRows.size();
    }

    @Override
    public long getItemId(int position) {
        Row row = mRows.get(position);

        if (row.holder != null) {
            return row.holder.itemId;
        }

        // Header IDs are negative and derived from the label text so they are
        // stable across rebuilds and can never collide with an alarm ID.
        return Long.MIN_VALUE + (row.label == null ? 0L : (row.label.hashCode() & 0x7fffffffL) + 1L);
    }

    public boolean isSectionHeader(int position) {
        return position >= 0 && position < mRows.size() && mRows.get(position).holder == null;
    }

    /** Index of the alarm at {@code position} within its own label section. */
    public int getSectionIndex(int position) {
        if (position < 0 || position >= mRows.size()) {
            return 0;
        }
        return mRows.get(position).indexInSection;
    }

    /** Number of alarms in the label section the row at {@code position} belongs to. */
    public int getSectionSize(int position) {
        if (position < 0 || position >= mRows.size()) {
            return 1;
        }
        return Math.max(1, mRows.get(position).sectionSize);
    }

    private void bindSectionHeader(@NonNull AlarmSectionHeaderViewHolder holder, @NonNull Row row) {
        Context context = holder.itemView.getContext();
        String title = row.label != null
            ? row.label
            : context.getString(R.string.label_section_no_label);
        int pinColor = MaterialColors.getColor(
            holder.itemView, androidx.appcompat.R.attr.colorPrimary, Color.BLACK);

        holder.itemView.setContentDescription(row.main
            ? title + " · " + context.getString(R.string.label_section_main)
            : title);

        final String label = row.label;
        holder.bind(title, row.main, mFonts.bold(), pinColor,
            label == null ? null : v -> {
                onMainLabelToggleRequested(v, label);
                return true;
            },
            label == null ? null : v -> onMainLabelToggleRequested(v, label));
    }

    /** Shared entry point for the header star tap and the header long-press. */
    private void onMainLabelToggleRequested(@NonNull android.view.View view, @NonNull String label) {
        Utils.performHapticFeedback(
            view, mHaptics.isVibrationsEnabled(), HapticFeedbackConstantsCompat.VIRTUAL_KEY);
        toggleMainLabel(label);
    }

    /**
     * Tapping the star on a label section header (or long-pressing the
     * header): mark that label as the main one (pinned to the top; new
     * alarms start with it), or clear it when the section already is the
     * main one.
     */
    private void toggleMainLabel(@NonNull String label) {
        SharedPreferences prefs = DeskClockApplication.getDefaultSharedPreferences(mContext);

        if (label.equals(SettingsDAO.getMainAlarmLabel(prefs))) {
            SettingsDAO.setMainAlarmLabel(prefs, "");
            Toast.makeText(mContext, R.string.main_label_cleared, Toast.LENGTH_SHORT).show();
        } else {
            SettingsDAO.setMainAlarmLabel(prefs, label);
            Toast.makeText(mContext, mContext.getString(R.string.main_label_set, label),
                Toast.LENGTH_SHORT).show();
        }

        rebuildRows();
        notifyDataSetChanged();
    }

    @Nullable
    private static String sectionKeyOf(@Nullable String label) {
        if (label == null) {
            return null;
        }

        String trimmed = label.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Regroups the (already sorted) alarm list into label sections: the main
     * label's section first, the remaining labelled sections alphabetically,
     * and the no-label section last. Order within a section is the list's
     * existing order, untouched.
     */
    private void rebuildRows() {
        List<Row> rows = new ArrayList<>();

        if (!mItems.isEmpty()) {
            SharedPreferences prefs = DeskClockApplication.getDefaultSharedPreferences(mContext);
            final String mainLabel = SettingsDAO.getMainAlarmLabel(prefs);

            Map<String, List<AlarmItemHolder>> byLabel = new LinkedHashMap<>();
            for (AlarmItemHolder holder : mItems) {
                String key = sectionKeyOf(holder.item.label);
                byLabel.computeIfAbsent(key, k -> new ArrayList<>()).add(holder);
            }

            List<String> keys = new ArrayList<>(byLabel.keySet());
            keys.sort((a, b) -> {
                boolean aMain = a != null && a.equals(mainLabel);
                boolean bMain = b != null && b.equals(mainLabel);
                if (aMain != bMain) {
                    return aMain ? -1 : 1;
                }
                if (a == null) {
                    return 1;
                }
                if (b == null) {
                    return -1;
                }
                return String.CASE_INSENSITIVE_ORDER.compare(a, b);
            });

            for (String key : keys) {
                List<AlarmItemHolder> section = byLabel.get(key);
                boolean isMain = key != null && key.equals(mainLabel);

                rows.add(Row.header(key, isMain));
                for (int i = 0; i < section.size(); i++) {
                    rows.add(Row.alarm(section.get(i), key, isMain, i, section.size()));
                }
            }
        }

        mRows = rows;
    }

    public void updateConfiguration(@NonNull UiConfig.Fonts fonts, boolean is24HourMode, @NonNull Weekdays.Order weekdayOrder) {
        boolean hasChanged = (mIs24HourMode != is24HourMode)
            || (mWeekdayOrder != weekdayOrder)
            || !Objects.equals(mFonts, fonts);

        mFonts = fonts;
        mIs24HourMode = is24HourMode;
        mWeekdayOrder = weekdayOrder;

        if (hasChanged) {
            generateTimeFormats();

            if (getItemCount() > 0) {
                notifyItemRangeChanged(0, getItemCount(), PAYLOAD_UPDATE_SETTINGS);
            }
        }
    }

    private void generateTimeFormats() {
        Typeface alarmFont = mFonts.alarmClockFont() != null ? mFonts.alarmClockFont() : mFonts.bold();
        mFormat12 = ClockUtils.get12ModeFormat(false, 0.5f, alarmFont, "sans-serif", Typeface.BOLD, false);
        mFormat24 = ClockUtils.get24ModeFormat(false, false);
    }

    @SuppressLint("NotifyDataSetChanged")
    public void setItems(@NonNull List<AlarmItemHolder> items) {
        Iterator<AlarmItemHolder> iterator = items.iterator();

        while (iterator.hasNext()) {
            AlarmItemHolder holder = iterator.next();

            if (holder.item != null && AlarmVisualCache.isDismissed(holder.item.id)) {
                if (holder.item.isDeleteAfterUse()) {
                    // Remove the alarm from the list immediately!
                    iterator.remove();
                } else if (!holder.item.daysOfWeek.isRepeating()) {
                    // Standard one-time alarm. Just force the switch to OFF visually.
                    holder.item.enabled = false;
                }
            }
        }

        mAllItems = new ArrayList<>(items);

        applyFilter(mCurrentQuery);
    }

    public void filter(@Nullable String query) {
        mCurrentQuery = query == null ? "" : query;

        applyFilter(mCurrentQuery);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void applyFilter(@NonNull String query) {
        if (query.trim().isEmpty()) {
            mItems = new ArrayList<>(mAllItems);
        } else {
            mItems = new ArrayList<>();

            String cleanedQuery = Utils.removeSpecialCharacters(query).toLowerCase(mDateFormat.locale());

            for (AlarmItemHolder holder : mAllItems) {
                if (holder.cleanedLabel.contains(cleanedQuery)) {
                    mItems.add(holder);
                }
            }
        }

        rebuildRows();

        notifyDataSetChanged();
    }

    public void removeItem(@NonNull AlarmItemHolder itemHolder) {
        mAllItems.remove(itemHolder);

        // Find the alarm's display row (and whether its section survives)
        // before mutating, so the removal can be notified precisely.
        int rowPosition = RecyclerView.NO_POSITION;
        boolean sectionSurvives = false;

        for (int i = 0; i < mRows.size(); i++) {
            Row row = mRows.get(i);
            if (row.holder == itemHolder) {
                rowPosition = i;
                sectionSurvives = row.sectionSize > 1;
                break;
            }
        }

        mItems.remove(itemHolder);
        rebuildRows();

        if (rowPosition == RecyclerView.NO_POSITION || !sectionSurvives) {
            // The whole section went away with this alarm (or the row was not
            // displayed): fall back to a full refresh.
            notifyDataSetChanged();
        } else {
            notifyItemRemoved(rowPosition);
            // Section-mates may have changed shape (top/middle/bottom).
            notifyItemRangeChanged(0, getItemCount(), PAYLOAD_UPDATE_BACKGROUND);
        }
    }

    public void swapItems(int fromPosition, int toPosition) {
        if (fromPosition < 0 || toPosition < 0
            || fromPosition >= mRows.size() || toPosition >= mRows.size()) {
            return;
        }

        Row fromRow = mRows.get(fromPosition);
        Row toRow = mRows.get(toPosition);

        // Headers never move; the touch helper already refuses to target
        // them, this is a safety net.
        if (fromRow.holder == null || toRow.holder == null) {
            return;
        }

        int fromIndex = mItems.indexOf(fromRow.holder);
        int toIndex = mItems.indexOf(toRow.holder);

        if (fromIndex == -1 || toIndex == -1) {
            return;
        }

        Collections.swap(mItems, fromIndex, toIndex);

        if (mCurrentQuery.trim().isEmpty()) {
            mAllItems = new ArrayList<>(mItems);
        }

        rebuildRows();

        notifyItemMoved(fromPosition, toPosition);
        notifyItemRangeChanged(0, getItemCount(), PAYLOAD_UPDATE_BACKGROUND);
    }

    public List<AlarmItemHolder> getItems() {
        return mItems;
    }

    public List<AlarmItemHolder> getAllItems() {
        return mAllItems;
    }

    public interface AlarmStateProvider {
        boolean isRepeatDayStyleEnabled(long alarmId);
        boolean canPreemptivelyDismiss(@NonNull Alarm alarm);
        boolean isDismissButtonDisplayed();
    }

}
