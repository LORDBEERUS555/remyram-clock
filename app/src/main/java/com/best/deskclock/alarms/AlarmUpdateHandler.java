/*
 * Copyright (C) 2015 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.best.deskclock.alarms;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.HapticFeedbackConstantsCompat;

import com.best.deskclock.R;
import com.best.deskclock.base.AppExecutors;
import com.best.deskclock.data.SettingsDAO;
import com.best.deskclock.events.Events;
import com.best.deskclock.provider.Alarm;
import com.best.deskclock.provider.AlarmInstance;
import com.best.deskclock.provider.ClockContract;
import com.best.deskclock.uicomponents.toast.SnackbarManager;
import com.best.deskclock.utils.AlarmUtils;
import com.best.deskclock.utils.FileUtils;
import com.best.deskclock.utils.LogUtils;
import com.best.deskclock.utils.Utils;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * API for asynchronously mutating a single alarm.
 */
public final class AlarmUpdateHandler {

    private final Context mAppContext;
    private final SharedPreferences mPrefs;
    private final Typeface mFont;
    private final ScrollHandler mScrollHandler;
    private final View mSnackbarAnchor;
    private final boolean mIsVibrationsEnabled;

    private Alarm mDeletedAlarm;

    private String mSyncToastLabel = null;

    public AlarmUpdateHandler(@NonNull Context context, @NonNull SharedPreferences prefs, @NonNull Typeface font,
                              @Nullable ScrollHandler scrollHandler, @Nullable ViewGroup snackbarAnchor, boolean isVibrationsEnabled) {

        mAppContext = context.getApplicationContext();
        mPrefs = prefs;
        mFont = font;
        mScrollHandler = scrollHandler;
        mSnackbarAnchor = snackbarAnchor;
        mIsVibrationsEnabled = isVibrationsEnabled;
    }

    /**
     * Adds a new alarm on the background.
     *
     * @param alarm The alarm to be added.
     */
    public void asyncAddAlarm(@NonNull Alarm alarm) {
        asyncAddAlarm(alarm, true, null);
    }

    /**
     * Adds a new alarm on the background.
     *
     * @param alarm The alarm to be added.
     * @param listener A callback invoked on the main thread once the alarm has been successfully saved, providing the newly created alarm
     *                 with its generated database ID. Can be null.
     */
    public void asyncAddAlarm(@Nullable Alarm alarm, boolean showSnackbar, @Nullable OnAlarmSavedListener listener) {
        AppExecutors.getDiskIO().execute(() -> {
            AlarmInstance instance = null;
            Alarm newAlarm = null;

            if (alarm != null) {
                Events.sendAlarmEvent(R.string.action_create, R.string.label_deskclock);
                ContentResolver cr = mAppContext.getContentResolver();

                // Add alarm to db
                newAlarm = alarm.addAlarm(cr);

                // Be ready to scroll to this alarm on UI later.
                if (mScrollHandler != null) {
                    mScrollHandler.setSmoothScrollStableId(newAlarm.id);
                }

                // Create and add instance to db
                if (newAlarm.enabled) {
                    instance = setupAlarmInstance(newAlarm);
                }
            }

            final AlarmInstance finalInstance = instance;
            final Alarm finalNewAlarm = newAlarm;

            AppExecutors.getMainThread().post(() -> {
                if (showSnackbar && finalInstance != null && mSnackbarAnchor != null) {
                    LogUtils.v("Alarm created: " + finalInstance);
                    AlarmUtils.popAlarmSetSnackbar(mSnackbarAnchor, mFont, finalInstance.getAlarmTime().getTimeInMillis());
                }

                if (listener != null && finalNewAlarm != null) {
                    listener.onAlarmSaved(finalNewAlarm);
                }
            });
        });
    }

    /**
     * Modifies an alarm on the background, and optionally show a toast when done.
     *
     * @param alarm       The alarm to be modified.
     * @param popToast    whether a toast should be displayed when done.
     * @param minorUpdate if true, don't affect any currently snoozed instances.
     */
    public void asyncUpdateAlarm(@NonNull Alarm alarm, boolean popToast, boolean minorUpdate) {
        asyncUpdateAlarm(alarm, popToast, minorUpdate, true);
    }

    /**
     * @param propagateGroupSettings if true, after saving, the synced settings
     *                               (see {@link #copySyncedGroupSettings}) are copied to
     *                               every other alarm sharing a group (category) with
     *                               this one. Internal saves that must not cascade —
     *                               group toggle-all, label sync, and propagation
     *                               itself — pass false; that flag is the
     *                               re-entrancy guard.
     */
    public void asyncUpdateAlarm(@NonNull Alarm alarm, boolean popToast, boolean minorUpdate,
                          boolean propagateGroupSettings) {
        AppExecutors.getDiskIO().execute(() -> {
            ContentResolver cr = mAppContext.getContentResolver();

            // Update alarm
            alarm.updateAlarm(cr);

            if (propagateGroupSettings) {
                propagateGroupSettings(cr, alarm);
            }

            if (minorUpdate) {
                // Just update the instance in the database and update notifications.
                // Display a toast message for newly created alarms if the user took the opportunity to edit minor fields.
                final List<AlarmInstance> instanceList = AlarmInstance.getInstancesByAlarmId(cr, alarm.id);

                Long tempTime = null;

                for (AlarmInstance instance : instanceList) {
                    // Make a copy of the existing instance
                    final AlarmInstance newInstance = new AlarmInstance(instance);
                    // Copy over minor change data to the instance; we don't know
                    // exactly which minor field changed, so just copy them all.
                    newInstance.mLabel = alarm.label;
                    newInstance.mSyncByLabel = alarm.syncByLabel;
                    newInstance.mVibrate = alarm.vibrate;
                    newInstance.mVibrationPattern = alarm.vibrationPattern;
                    newInstance.mFlash = alarm.flash;
                    newInstance.mRingtone = alarm.alert;
                    newInstance.mAutoSilenceDuration = alarm.autoSilenceDuration;
                    newInstance.mSnoozeDuration = alarm.snoozeDuration;
                    newInstance.mMissedAlarmRepeatLimit = alarm.missedAlarmRepeatLimit;
                    newInstance.mCrescendoDuration = alarm.crescendoDuration;
                    newInstance.mAlarmVolume = alarm.alarmVolume;
                    newInstance.mTimeZone = alarm.timeZone;

                    // If the alarm is in Missed state, mark it as Dismissed and clear its notification.
                    if (newInstance.mAlarmState == AlarmInstance.MISSED_STATE) {
                        LogUtils.i("Minor update: resetting missed alarm " + instance.mId);
                        newInstance.mAlarmState = AlarmInstance.DISMISSED_STATE;
                        AlarmNotifications.clearNotification(mAppContext, newInstance);
                    }
                    // Since we copied the mId of the old instance and the mId is used
                    // as the primary key in the AlarmInstance table, this will replace
                    // the existing instance.
                    newInstance.updateInstance(cr);
                    // Update the notification for this instance.
                    String languageCode = SettingsDAO.getLanguageCode(mPrefs);
                    int globalIntentId = SettingsDAO.getGlobalIntentId(mPrefs);

                    AlarmNotifications.updateNotification(mAppContext, newInstance, languageCode, globalIntentId);

                    if (popToast && tempTime == null) {
                        tempTime = newInstance.getAlarmTime().getTimeInMillis();
                    }
                }

                if (popToast && tempTime != null && mSnackbarAnchor != null) {
                    final Long timeToDisplay = tempTime;
                    AppExecutors.getMainThread().post(() ->
                        AlarmUtils.popAlarmSetSnackbar(mSnackbarAnchor, mFont, timeToDisplay)
                    );
                }

                return;
            }

            // Otherwise, this is a major update and we're going to re-create the alarm.
            AlarmStateManager.deleteAllInstances(mAppContext, mPrefs, alarm.id);

            final AlarmInstance finalInstance = alarm.enabled ? setupAlarmInstance(alarm) : null;
            Long tempTime = null;

            if (popToast && finalInstance != null) {
                if (mSyncToastLabel != null) {
                    String labelToSearch = mSyncToastLabel;
                    mSyncToastLabel = null;
                    AlarmInstance next = AlarmInstance.getNextAlarmInstanceByLabel(cr, labelToSearch);
                    if (next != null) {
                        tempTime = next.getAlarmTime().getTimeInMillis();
                    }
                } else {
                    tempTime = finalInstance.getAlarmTime().getTimeInMillis();
                }
            }

            final Long timeToDisplay = tempTime;

            if (timeToDisplay != null && mSnackbarAnchor != null) {
                AppExecutors.getMainThread().post(() ->
                    AlarmUtils.popAlarmSetSnackbar(mSnackbarAnchor, mFont, timeToDisplay)
                );
            }

        });
    }

    /**
     * Deletes an alarm on the background.
     *
     * @param alarm The alarm to be deleted.
     */
    public void asyncDeleteAlarm(@Nullable Alarm alarm) {
        AppExecutors.getDiskIO().execute(() -> {
            // Activity may be closed at this point , make sure data is still valid
            if (alarm == null) {
                // Nothing to do here, just return.
                return;
            }
            AlarmStateManager.deleteAllInstances(mAppContext, mPrefs, alarm.id);
            final boolean deleted = Alarm.deleteAlarm(mAppContext.getContentResolver(), alarm.id);

            if (deleted && alarm.categoryIds != null) {
                // v1.4: if the deleted alarm belonged to a linked set, keep
                // the set healthy — a deleted main is replaced by the first
                // remaining member, and a set left with fewer than two
                // alarms dissolves. Plain dialog-made groups (no recorded
                // main) are untouched, exactly as upstream.
                ContentResolver cr = mAppContext.getContentResolver();
                for (long categoryId : alarm.categoryIds) {
                    if (categoryId != Alarm.DEFAULT_CATEGORY_ID
                        && SettingsDAO.getLinkMainAlarmId(mPrefs, categoryId) != Alarm.INVALID_ID) {
                        maintainLinkSet(cr, mPrefs, categoryId);
                    }
                }
            }

            AppExecutors.getMainThread().post(() -> {
                if (deleted) {
                    mDeletedAlarm = alarm;
                    showUndoBar();
                }
            });
        });
    }

    /**
     * Synchronizes the enabled state of all alarms sharing the same label and
     * synchronization setting as the given source alarm.
     *
     * @param sourceAlarm the alarm whose label and sync settings define the group
     * @param newState    the enabled state to apply to all matching alarms
     */
    public void asyncSyncAlarmsWithSameLabel(@NonNull Alarm sourceAlarm, boolean newState) {
        if (sourceAlarm.label == null || sourceAlarm.label.trim().isEmpty()) {
            // No label: nothing to synchronize
            return;
        }

        AppExecutors.getDiskIO().execute(() -> {
            ContentResolver cr = mAppContext.getContentResolver();
            List<Alarm> alarms = Alarm.getAlarms(cr, null);

            for (Alarm alarm : alarms) {
                if (alarm.id != sourceAlarm.id
                    && sourceAlarm.label.equals(alarm.label)
                    && sourceAlarm.syncByLabel == alarm.syncByLabel) {

                    if (alarm.enabled != newState) {
                        alarm.enabled = newState;

                        alarm.fixDateIfPast();

                        // We reuse the existing method to update the DB and reschedule timers
                        asyncUpdateAlarm(alarm, false, false, false);
                        LogUtils.d("Sync alarm " + alarm.id + " with label " + alarm.label);
                    }
                }
            }
        });
    }

    /**
     * Copies ONLY the synced settings from {@code source} onto {@code target}.
     *
     * <p>THE TIME RULE (Mal, absolute, both directions): hour, minutes,
     * daysOfWeek and the one-shot date (year/month/day) are never copied here,
     * so linking can never change another alarm's time. Also never copied:
     * enabled (only the group toggle changes it, deliberately), id,
     * categoryIds (membership is per-alarm), label and syncByLabel
     * (identifiers, per-alarm), deleteAfterUse, pause dates, manualSortOrder,
     * backgroundImage/blurIntensity, lock, taskName/taskUrl and timeZone.
     */
    static void copySyncedGroupSettings(@NonNull Alarm source, @NonNull Alarm target) {
        target.alert = source.alert;
        target.vibrate = source.vibrate;
        target.vibrationPattern = source.vibrationPattern;
        target.flash = source.flash;
        target.crescendoDuration = source.crescendoDuration;
        target.autoSilenceDuration = source.autoSilenceDuration;
        target.snoozeDuration = source.snoozeDuration;
        target.missedAlarmRepeatLimit = source.missedAlarmRepeatLimit;
        target.alarmVolume = source.alarmVolume;
        target.mathHardnessLevel = source.mathHardnessLevel;
        target.disableDND = source.disableDND;
    }

    /**
     * After an alarm in one or more groups (categories other than Default)
     * is saved, copy its synced settings to every other member of those
     * groups. Members are saved as minor updates, so their instances and
     * times are never recreated or touched. Runs on the disk-IO thread.
     */
    private void propagateGroupSettings(@NonNull ContentResolver cr, @NonNull Alarm source) {
        if (source.categoryIds == null) {
            return;
        }

        Set<Long> groupIds = new HashSet<>();
        for (long categoryId : source.categoryIds) {
            if (categoryId != Alarm.DEFAULT_CATEGORY_ID) {
                groupIds.add(categoryId);
            }
        }
        if (groupIds.isEmpty()) {
            return;
        }

        for (Alarm member : Alarm.getAlarms(cr, null)) {
            if (member.id == source.id || member.categoryIds == null) {
                continue;
            }
            boolean sharesGroup = false;
            for (long categoryId : member.categoryIds) {
                if (groupIds.contains(categoryId)) {
                    sharesGroup = true;
                    break;
                }
            }
            if (!sharesGroup) {
                continue;
            }
            copySyncedGroupSettings(source, member);
            // Minor update, no further propagation: the re-entrancy guard.
            asyncUpdateAlarm(member, false, true, false);
            LogUtils.d("Group settings synced to alarm " + member.id);
        }
    }

    /**
     * Group master toggle: sets ONLY {@code enabled} on every member of the
     * group, each saved through the normal major-update path so instances
     * re-register exactly as if toggled one by one. Times and settings are
     * never touched, and these saves never trigger settings propagation.
     */
    public void asyncSetGroupEnabled(long categoryId, boolean enabled) {
        if (categoryId == Alarm.DEFAULT_CATEGORY_ID) {
            return;
        }
        AppExecutors.getDiskIO().execute(() -> {
            ContentResolver cr = mAppContext.getContentResolver();
            for (Alarm member : Alarm.getAlarmsByCategory(cr, categoryId)) {
                if (member.enabled != enabled) {
                    member.enabled = enabled;
                    member.fixDateIfPast();
                    asyncUpdateAlarm(member, false, false, false);
                }
            }
        });
    }

    // *******************************************************************
    // ** v1.4 — LINK FLOW (Mal's design) **
    //
    // A linked set is modelled on the EXISTING group machinery, with no
    // database schema change:
    //   * the set itself is a row in the categories table (same insert the
    //     group picker's "New group" performs), named after what Mal put
    //     down — the main alarm's label, editable in the link bar;
    //   * membership is the category ID in each member's categoryIds, so
    //     settings sync (propagateGroupSettings) and the group master
    //     toggle (asyncSetGroupEnabled) work on linked sets unchanged,
    //     and times never sync (copySyncedGroupSettings never copies
    //     time fields — the standing rule, by construction);
    //   * the MAIN (anchor) alarm is recorded in SharedPreferences via
    //     SettingsDAO's link-main helpers, keyed by category ID.
    // *******************************************************************

    /**
     * Saves a linked set chosen in the alarm list's link-selection mode.
     *
     * <p>Move semantics: an alarm chosen for this set leaves any OTHER
     * linked set it belonged to (never duplicated); plain dialog-made
     * groups are not linked sets and are left alone. Alarms newly joining
     * the set immediately receive the main alarm's synced settings.
     * Afterwards every set that lost members — and the saved set itself —
     * goes through {@link #maintainLinkSet}: a set whose main vanished
     * promotes its first remaining member, and a set left with fewer than
     * two alarms dissolves (membership stripped, category deleted, main
     * forgotten). Unlinking every member of an existing set is therefore
     * how a set is deleted from this flow.
     *
     * @param mainAlarmId       the anchor alarm Mal long-pressed
     * @param existingCategoryId the set being re-edited, or a value &le; 0
     *                          to create a new set named {@code setName}
     * @param selectedIds       member alarm IDs chosen via the circles
     *                          (the main is added implicitly)
     * @param listener          main-thread result callback; {@code dissolved}
     *                          is true when the save ended with no set
     *                          (everything unlinked)
     */
    public void asyncSaveLinkSet(long mainAlarmId, long existingCategoryId,
                                 @NonNull Set<Long> selectedIds, @NonNull String setName,
                                 @Nullable OnLinkSavedListener listener) {
        final Set<Long> selectedSnapshot = new HashSet<>(selectedIds);

        AppExecutors.getDiskIO().execute(() -> {
            ContentResolver cr = mAppContext.getContentResolver();

            Map<Long, Alarm> byId = new HashMap<>();
            for (Alarm alarm : Alarm.getAlarms(cr, null)) {
                byId.put(alarm.id, alarm);
            }

            Alarm main = byId.get(mainAlarmId);
            if (main == null) {
                // The main alarm vanished mid-flow; nothing sensible to save.
                return;
            }

            Set<Long> desired = new HashSet<>(selectedSnapshot);
            desired.add(mainAlarmId);

            // Resolve or create the set's category row.
            long setId = existingCategoryId;
            LinkedHashMap<Long, String> categories = Alarm.getCategories(cr);
            if (setId <= 0 || !categories.containsKey(setId)) {
                ContentValues values = new ContentValues();
                values.put(ClockContract.CategoryColumns.NAME, setName);
                Uri newUri = cr.insert(ClockContract.CategoryColumns.CONTENT_URI, values);
                if (newUri == null) {
                    return;
                }
                setId = ContentUris.parseId(newUri);
            } else if (!setName.isEmpty() && !setName.equals(categories.get(setId))) {
                // Re-edit with a new name from the link bar: rename the set.
                // (An empty name only arrives on the unlink-everything path,
                // where the set is about to be dissolved anyway.)
                ContentValues values = new ContentValues();
                values.put(ClockContract.CategoryColumns.NAME, setName);
                cr.update(ContentUris.withAppendedId(
                    ClockContract.CategoryColumns.CONTENT_URI, setId), values, null, null);
            }

            SettingsDAO.setLinkMainAlarmId(mPrefs, setId, mainAlarmId);

            Set<Long> affectedOldSets = new HashSet<>();

            for (Alarm alarm : byId.values()) {
                boolean shouldBeMember = desired.contains(alarm.id);
                long[] current = alarm.categoryIds != null
                    ? alarm.categoryIds
                    : new long[]{Alarm.DEFAULT_CATEGORY_ID};
                List<Long> ids = new ArrayList<>();
                for (long id : current) {
                    ids.add(id);
                }
                boolean changed = false;

                if (shouldBeMember) {
                    // Move, never duplicate: leave every OTHER linked set.
                    for (int i = ids.size() - 1; i >= 0; i--) {
                        long otherId = ids.get(i);
                        if (otherId != setId && otherId != Alarm.DEFAULT_CATEGORY_ID
                            && SettingsDAO.getLinkMainAlarmId(mPrefs, otherId) != Alarm.INVALID_ID) {
                            ids.remove(i);
                            affectedOldSets.add(otherId);
                            changed = true;
                        }
                    }
                    if (!ids.contains(setId)) {
                        ids.add(setId);
                        changed = true;
                    }
                } else if (ids.contains(setId)) {
                    ids.remove(Long.valueOf(setId));
                    changed = true;
                }

                if (!changed) {
                    continue;
                }

                if (ids.isEmpty()) {
                    ids.add(Alarm.DEFAULT_CATEGORY_ID);
                }
                long[] newIds = new long[ids.size()];
                for (int i = 0; i < ids.size(); i++) {
                    newIds[i] = ids.get(i);
                }
                alarm.categoryIds = newIds;

                if (shouldBeMember && alarm.id != mainAlarmId) {
                    // Joining the set: take the main's synced settings right
                    // away (never its time) and save as a minor update so
                    // live instances pick the settings up in place.
                    copySyncedGroupSettings(main, alarm);
                    saveAlarmMinorSync(cr, alarm);
                } else {
                    // Membership-only change (the main itself, or an alarm
                    // leaving the set): a column update is enough — firing
                    // times and instances are not affected by membership.
                    Alarm.updateCategoryIds(cr, alarm.id, newIds);
                }
            }

            for (long oldSetId : affectedOldSets) {
                if (oldSetId != setId) {
                    maintainLinkSet(cr, mPrefs, oldSetId);
                }
            }

            final boolean dissolved = maintainLinkSet(cr, mPrefs, setId);
            final long finalSetId = setId;

            if (listener != null) {
                AppExecutors.getMainThread().post(() ->
                    listener.onLinkSaved(finalSetId, setName, dissolved));
            }
        });
    }

    /**
     * Keeps a linked set healthy after membership changed underneath it.
     *
     * <p>With two or more members: if the recorded main is no longer a
     * member (it was deleted, or moved into another set), the first
     * remaining member (in alarm-list order) is promoted to main. With
     * fewer than two members a set cannot exist: the lone member's
     * membership is stripped, the category row is deleted and the recorded
     * main is forgotten — no orphans, no dangling category IDs.
     *
     * <p>Must only be called for LINKED sets (a recorded main exists);
     * plain dialog-made groups keep upstream behaviour. Runs on the
     * caller's thread — call from a background thread.
     *
     * @return true if the set was dissolved.
     */
    static boolean maintainLinkSet(@NonNull ContentResolver cr, @NonNull SharedPreferences prefs,
                                   long categoryId) {
        List<Alarm> members = Alarm.getAlarmsByCategory(cr, categoryId);

        if (members.size() >= 2) {
            long mainId = SettingsDAO.getLinkMainAlarmId(prefs, categoryId);
            boolean mainPresent = false;
            for (Alarm member : members) {
                if (member.id == mainId) {
                    mainPresent = true;
                    break;
                }
            }
            if (!mainPresent) {
                SettingsDAO.setLinkMainAlarmId(prefs, categoryId, members.get(0).id);
            }
            return false;
        }

        for (Alarm member : members) {
            Alarm.updateCategoryIds(cr, member.id,
                withoutCategoryId(member.categoryIds, categoryId));
        }
        Alarm.deleteCategory(cr, categoryId);
        SettingsDAO.clearLinkMainAlarmId(prefs, categoryId);
        return true;
    }

    /** {@code ids} with {@code categoryId} removed; never empty (falls back to Default). */
    private static long[] withoutCategoryId(@Nullable long[] ids, long categoryId) {
        List<Long> kept = new ArrayList<>();
        if (ids != null) {
            for (long id : ids) {
                if (id != categoryId) {
                    kept.add(id);
                }
            }
        }
        if (kept.isEmpty()) {
            kept.add(Alarm.DEFAULT_CATEGORY_ID);
        }
        long[] result = new long[kept.size()];
        for (int i = 0; i < kept.size(); i++) {
            result[i] = kept.get(i);
        }
        return result;
    }

    /**
     * Synchronous twin of the minor-update branch of
     * {@link #asyncUpdateAlarm}: writes the alarm row and copies the minor
     * fields onto its live instances, without rescheduling anything and
     * without a toast. Used by the link flow, whose caller is already on
     * the disk-IO thread and needs every write landed before the set is
     * re-read for housekeeping.
     */
    private void saveAlarmMinorSync(@NonNull ContentResolver cr, @NonNull Alarm alarm) {
        alarm.updateAlarm(cr);

        final List<AlarmInstance> instanceList = AlarmInstance.getInstancesByAlarmId(cr, alarm.id);

        for (AlarmInstance instance : instanceList) {
            final AlarmInstance newInstance = new AlarmInstance(instance);
            newInstance.mLabel = alarm.label;
            newInstance.mSyncByLabel = alarm.syncByLabel;
            newInstance.mVibrate = alarm.vibrate;
            newInstance.mVibrationPattern = alarm.vibrationPattern;
            newInstance.mFlash = alarm.flash;
            newInstance.mRingtone = alarm.alert;
            newInstance.mAutoSilenceDuration = alarm.autoSilenceDuration;
            newInstance.mSnoozeDuration = alarm.snoozeDuration;
            newInstance.mMissedAlarmRepeatLimit = alarm.missedAlarmRepeatLimit;
            newInstance.mCrescendoDuration = alarm.crescendoDuration;
            newInstance.mAlarmVolume = alarm.alarmVolume;
            newInstance.mTimeZone = alarm.timeZone;

            if (newInstance.mAlarmState == AlarmInstance.MISSED_STATE) {
                LogUtils.i("Link flow: resetting missed alarm " + instance.mId);
                newInstance.mAlarmState = AlarmInstance.DISMISSED_STATE;
                AlarmNotifications.clearNotification(mAppContext, newInstance);
            }

            newInstance.updateInstance(cr);

            String languageCode = SettingsDAO.getLanguageCode(mPrefs);
            int globalIntentId = SettingsDAO.getGlobalIntentId(mPrefs);
            AlarmNotifications.updateNotification(mAppContext, newInstance, languageCode, globalIntentId);
        }
    }

    /**
     * Instructs the next alarm update operation to display a toast based on the earliest upcoming
     * alarm instance that shares the specified label, rather than the specific instance being updated.
     *
     * <p>This label is consumed once during the next call to {@code asyncUpdateAlarm()}
     * where {@code popToast} is {@code true}. It is used when enabling a group of synchronized
     * alarms to ensure that only one toast is shown, corresponding to the earliest upcoming alarm
     * within that specific synchronized group.</p>
     *
     * @param label the label of the synchronized alarm group to calculate the next upcoming time for
     */
    public void useSyncToastForLabel(@NonNull String label) {
        mSyncToastLabel = label;
    }

    /**
     * Hides any undo toast.
     */
    public void hideUndoBar() {
        mDeletedAlarm = null;
        SnackbarManager.dismiss();
    }

    private void showUndoBar() {
        if (mSnackbarAnchor == null) {
            return;
        }

        final Alarm alarmBeingDeleted = mDeletedAlarm;
        final AtomicBoolean isUndone = new AtomicBoolean(false);

        final Context localizedContext = Utils.getLocalizedContext(mAppContext, SettingsDAO.getLanguageCode(mPrefs));
        final Snackbar snackbar = Snackbar.make(mSnackbarAnchor, localizedContext.getString(R.string.alarm_deleted),
            Snackbar.LENGTH_LONG).setAction(R.string.alarm_undo, v -> {
            isUndone.set(true);

            if (mDeletedAlarm != null) {
                Utils.performHapticFeedback(v, mIsVibrationsEnabled, HapticFeedbackConstantsCompat.VIRTUAL_KEY);

                final Alarm alarmToRestore = mDeletedAlarm;

                mDeletedAlarm = null;

                asyncAddAlarm(alarmToRestore);
            }
        });

        // Remove the alarm background image if the alarm is deleted and not restored using the Undo button.
        snackbar.addCallback(new Snackbar.Callback() {
            @Override
            public void onDismissed(Snackbar transientBottomBar, int event) {
                // Permanently delete the background image of the deleted alarm if the user does not click the Undo button.
                if (!isUndone.get()) {
                    if (alarmBeingDeleted != null && !TextUtils.isEmpty(alarmBeingDeleted.backgroundImage)) {
                        final String imagePath = alarmBeingDeleted.backgroundImage;

                        // Delete the file in the background to avoid blocking the interface.
                        AppExecutors.getDiskIO().execute(() -> {
                            FileUtils.clearFile(imagePath);
                            LogUtils.i("Background image file permanently deleted : " + imagePath);
                        });
                    }
                }
            }
        });

        SnackbarManager.show(snackbar, mFont);
    }

    @NonNull
    private AlarmInstance setupAlarmInstance(@NonNull Alarm alarm) {
        final ContentResolver cr = mAppContext.getContentResolver();
        AlarmInstance newInstance = alarm.createInstanceAfter(Calendar.getInstance(alarm.getTimeZone()));
        newInstance.addInstance(cr);
        // Register instance to state manager
        AlarmStateManager.registerInstance(mAppContext, mPrefs, newInstance, true);
        return newInstance;
    }

    /**
     * Callback for the v1.4 link flow: invoked on the main thread once a
     * linked set has been saved (or dissolved) by {@link #asyncSaveLinkSet}.
     */
    public interface OnLinkSavedListener {

        /**
         * @param categoryId the set that was saved (already deleted again
         *                   when {@code dissolved} is true)
         * @param setName    the name Mal gave the set
         * @param dissolved  true when the save left fewer than two alarms
         *                   in the set, so it was dissolved instead
         */
        void onLinkSaved(long categoryId, @NonNull String setName, boolean dissolved);
    }

    /**
     * Callback interface used to listen for the completion of an alarm save operation.
     */
    public interface OnAlarmSavedListener {

        /**
         * Invoked when the alarm has been successfully saved to the database.
         *
         * @param savedAlarm The newly saved alarm, including its generated database ID.
         */
        void onAlarmSaved(@NonNull Alarm savedAlarm);
    }

}
