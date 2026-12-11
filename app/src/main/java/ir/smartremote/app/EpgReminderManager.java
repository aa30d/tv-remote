package ir.smartremote.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * Persists and schedules local AlarmManager notifications ("خبرم کن")
 * and auto-dial triggers ("بگیر") for upcoming EPG programs.
 *
 * <ul>
 *   <li>Notify reminders fire {@code lead} minutes before the airing and post a
 *       notification carrying a «بگیر» action button. The notification is removed
 *       automatically when the program ends.</li>
 *   <li>Dial reminders fire exactly at the program start and tune the TV to the
 *       channel by sending its IR code — no user interaction.</li>
 * </ul>
 */
public class EpgReminderManager {
    private static final String TAG = "EpgReminderManager";
    private static final String PREFS_NAME = "epg_reminders_prefs";
    private static final String KEY_REMINDERS = "reminders_json";
    private static final String KEY_DIAL_REMINDERS = "dial_reminders_json";
    private static final String KEY_LEAD_MIN = "notify_lead_minutes";
    private static final String KEY_SOUND_URI = "notify_sound_uri";
    private static final String KEY_TTS = "notify_tts";

    /** Prefs file + key where MainActivity stores the uid → IR code map. */
    public static final String CODES_PREFS_NAME = "smart_remote_native_prefs";
    public static final String CODES_KEY = "channel_codes_json";

    /** Sound modes stored in prefs. */
    public static final String SOUND_DEFAULT = "";
    public static final String SOUND_SILENT = "silent";

    public static final String EXTRA_KEY = "reminder_key";
    public static final String EXTRA_UID = "channel_uid";
    public static final String EXTRA_CHANNEL_NAME = "channel_name";
    public static final String EXTRA_TITLE = "program_title";
    public static final String EXTRA_START_MS = "program_start_ms";
    public static final String EXTRA_START_TIME = "program_start_time";
    public static final String EXTRA_END_MS = "program_end_ms";
    public static final String EXTRA_NOTIF_ID = "notification_id";

    public static String makeKey(String uid, long startMs) {
        return (uid != null ? uid : "") + "|" + startMs;
    }

    // ==================== Global notification preferences ====================

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** How many minutes before the airing the reminder fires (0 = on time). */
    public static int getLeadMinutes(Context context) {
        return Math.max(0, prefs(context).getInt(KEY_LEAD_MIN, 0));
    }

    public static void setLeadMinutes(Context context, int minutes) {
        prefs(context).edit().putInt(KEY_LEAD_MIN, Math.max(0, minutes)).apply();
    }

    /** {@link #SOUND_DEFAULT}, {@link #SOUND_SILENT} or a content:// / file:// uri. */
    public static String getSoundUri(Context context) {
        return prefs(context).getString(KEY_SOUND_URI, SOUND_DEFAULT);
    }

    public static void setSoundUri(Context context, String uri) {
        prefs(context).edit().putString(KEY_SOUND_URI, uri != null ? uri : SOUND_DEFAULT).apply();
    }

    public static boolean isTtsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_TTS, false);
    }

    public static void setTtsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_TTS, enabled).apply();
    }

    /** Looks up the saved IR channel code (uid → code) written by MainActivity. */
    public static String loadChannelCode(Context context, String uid) {
        if (uid == null || uid.isEmpty()) return "";
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(CODES_PREFS_NAME, Context.MODE_PRIVATE);
        try {
            JSONObject obj = new JSONObject(sp.getString(CODES_KEY, "{}"));
            return obj.optString(uid, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Alarm trigger time for a program that starts at {@code startMs}. */
    public static long triggerAtMs(Context context, long startMs) {
        long lead = getLeadMinutes(context) * 60_000L;
        long trigger = startMs - lead;
        long now = System.currentTimeMillis();
        // Never fire in the past; if the lead time has already slipped by, notify soon.
        return trigger > now ? trigger : now + 1500L;
    }

    // ==================== Notify reminders («خبرم کن») ====================

    public static boolean isScheduled(Context context, String uid, long startMs) {
        if (startMs <= System.currentTimeMillis()) return false;
        String key = makeKey(uid, startMs);
        JSONObject map = loadMap(context, KEY_REMINDERS);
        return map.has(key);
    }

    public static boolean scheduleReminder(Context context, String uid, String channelName,
                                           String title, long startMs) {
        return scheduleReminder(context, uid, channelName, title, startMs, 0L);
    }

    public static boolean scheduleReminder(Context context, String uid, String channelName,
                                           String title, long startMs, long endMs) {
        long now = System.currentTimeMillis();
        if (startMs <= now) return false;

        String key = makeKey(uid, startMs);
        String startTime = EpgProgram.formatTimeHHmm(startMs);
        String safeChannel = channelName != null ? channelName : uid;
        String safeTitle = title != null ? title : "";

        JSONObject map = loadMap(context, KEY_REMINDERS);
        pruneExpired(map, now);

        try {
            JSONObject entry = new JSONObject();
            entry.put("uid", uid);
            entry.put("channelName", safeChannel);
            entry.put("title", safeTitle);
            entry.put("startMs", startMs);
            entry.put("startTime", startTime);
            entry.put("endMs", endMs);
            map.put(key, entry);
            saveMap(context, KEY_REMINDERS, map);
        } catch (Exception e) {
            Log.w(TAG, "Failed saving reminder", e);
        }

        scheduleAlarm(context, key, uid, safeChannel, safeTitle, startMs, startTime, endMs);
        return true;
    }

    public static void cancelReminder(Context context, String uid, long startMs) {
        String key = makeKey(uid, startMs);
        removeReminderRecord(context, KEY_REMINDERS, key);

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = buildBroadcastPendingIntent(context, EpgReminderReceiver.ACTION_PROGRAM_REMINDER,
                key.hashCode(), key, uid, "", "", startMs, "", 0L);
        am.cancel(pi);
        pi.cancel();
    }

    public static void removeReminderRecord(Context context, String key) {
        removeReminderRecord(context, KEY_REMINDERS, key);
    }

    public static void removeDialRecord(Context context, String key) {
        removeReminderRecord(context, KEY_DIAL_REMINDERS, key);
    }

    // ==================== Auto-dial reminders («بگیر») ====================

    public static boolean isDialScheduled(Context context, String uid, long startMs) {
        if (startMs <= System.currentTimeMillis()) return false;
        String key = makeKey(uid, startMs);
        JSONObject map = loadMap(context, KEY_DIAL_REMINDERS);
        return map.has(key);
    }

    /** Schedules an automatic IR channel dial exactly when the program starts. */
    public static boolean scheduleDialReminder(Context context, String uid, String channelName,
                                               String title, long startMs) {
        long now = System.currentTimeMillis();
        if (startMs <= now) return false;

        String key = makeKey(uid, startMs);
        String startTime = EpgProgram.formatTimeHHmm(startMs);
        String safeChannel = channelName != null ? channelName : uid;
        String safeTitle = title != null ? title : "";

        JSONObject map = loadMap(context, KEY_DIAL_REMINDERS);
        pruneExpired(map, now);

        try {
            JSONObject entry = new JSONObject();
            entry.put("uid", uid);
            entry.put("channelName", safeChannel);
            entry.put("title", safeTitle);
            entry.put("startMs", startMs);
            entry.put("startTime", startTime);
            map.put(key, entry);
            saveMap(context, KEY_DIAL_REMINDERS, map);
        } catch (Exception e) {
            Log.w(TAG, "Failed saving dial reminder", e);
        }

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return true;
        PendingIntent pi = buildBroadcastPendingIntent(context, EpgReminderReceiver.ACTION_AUTO_DIAL,
                dialRequestCode(key), key, uid, safeChannel, safeTitle, startMs, startTime, 0L);
        scheduleExactish(am, startMs, pi);
        return true;
    }

    public static void cancelDialReminder(Context context, String uid, long startMs) {
        String key = makeKey(uid, startMs);
        removeReminderRecord(context, KEY_DIAL_REMINDERS, key);

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = buildBroadcastPendingIntent(context, EpgReminderReceiver.ACTION_AUTO_DIAL,
                dialRequestCode(key), key, uid, "", "", startMs, "", 0L);
        am.cancel(pi);
        pi.cancel();
    }

    private static int dialRequestCode(String key) {
        return (key != null ? key.hashCode() : 0) ^ 0xD1A1;
    }

    // ==================== Notification auto-removal at program end ====================

    /** Cancels the posted reminder notification when its program ends. */
    public static void scheduleAutoCancelAlarm(Context context, int notifId, long endMs) {
        if (endMs <= System.currentTimeMillis()) return;
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent intent = new Intent(context.getApplicationContext(), EpgReminderReceiver.class);
        intent.setAction(EpgReminderReceiver.ACTION_DISMISS_NOTIFICATION);
        intent.putExtra(EXTRA_NOTIF_ID, notifId);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getBroadcast(context.getApplicationContext(),
                notifId ^ 0x0CA11, intent, flags);
        scheduleExactish(am, endMs, pi);
    }

    // ==================== Scheduling plumbing ====================

    public static void rescheduleAllPending(Context context) {
        long now = System.currentTimeMillis();

        JSONObject map = loadMap(context, KEY_REMINDERS);
        if (pruneExpired(map, now)) {
            saveMap(context, KEY_REMINDERS, map);
        }
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject entry = map.optJSONObject(key);
            if (entry == null) continue;
            long startMs = entry.optLong("startMs", 0L);
            if (startMs <= now) continue;
            scheduleAlarm(context, key,
                    entry.optString("uid", ""),
                    entry.optString("channelName", ""),
                    entry.optString("title", ""),
                    startMs,
                    entry.optString("startTime", EpgProgram.formatTimeHHmm(startMs)),
                    entry.optLong("endMs", 0L));
        }

        JSONObject dialMap = loadMap(context, KEY_DIAL_REMINDERS);
        if (pruneExpired(dialMap, now)) {
            saveMap(context, KEY_DIAL_REMINDERS, dialMap);
        }
        Iterator<String> dialKeys = dialMap.keys();
        while (dialKeys.hasNext()) {
            String key = dialKeys.next();
            JSONObject entry = dialMap.optJSONObject(key);
            if (entry == null) continue;
            long startMs = entry.optLong("startMs", 0L);
            if (startMs <= now) continue;
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) continue;
            PendingIntent pi = buildBroadcastPendingIntent(context, EpgReminderReceiver.ACTION_AUTO_DIAL,
                    dialRequestCode(key), key,
                    entry.optString("uid", ""),
                    entry.optString("channelName", ""),
                    entry.optString("title", ""),
                    startMs,
                    entry.optString("startTime", EpgProgram.formatTimeHHmm(startMs)), 0L);
            scheduleExactish(am, startMs, pi);
        }
    }

    private static void scheduleAlarm(Context context, String key, String uid, String channelName,
                                      String title, long startMs, String startTime, long endMs) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        // Fire "lead minutes" before the airing (global setting, default: on time).
        final long triggerAt = triggerAtMs(context, startMs);
        PendingIntent pi = buildBroadcastPendingIntent(context, EpgReminderReceiver.ACTION_PROGRAM_REMINDER,
                key.hashCode(), key, uid, channelName, title, startMs, startTime, endMs);

        // Exact alarms are the normal path: with SCHEDULE_EXACT_ALARM /
        // USE_EXACT_ALARM declared, setExactAndAllowWhileIdle fires on time even
        // during Doze with the screen off or the app killed.
        // When the user revoked the exact-alarm permission we fall back to
        // setAlarmClock, the only remaining guarantee of an on-time wake-up.
        boolean canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (!canExact) {
            try {
                PendingIntent showIntent = buildShowIntent(context, key, uid);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showIntent), pi);
                return;
            } catch (SecurityException se) {
                Log.w(TAG, "setAlarmClock unavailable, falling back to inexact alarm", se);
            }
        }
        scheduleExactish(am, triggerAt, pi);
    }

    private static void scheduleExactish(AlarmManager am, long triggerAt, PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (SecurityException se) {
            Log.w(TAG, "Exact alarm fallback due to SecurityException", se);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        }
    }

    private static PendingIntent buildShowIntent(Context context, String key, String uid) {
        Intent intent = new Intent(context.getApplicationContext(), MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (uid != null && !uid.isEmpty()) {
            intent.putExtra(EpgReminderReceiver.EXTRA_OPEN_CHANNEL_UID, uid);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        int reqCode = (key != null ? key.hashCode() : 0) ^ 0x5A5A;
        return PendingIntent.getActivity(context.getApplicationContext(), reqCode, intent, flags);
    }

    private static PendingIntent buildBroadcastPendingIntent(Context context, String action,
                                                             int requestCode, String key, String uid,
                                                             String channelName, String title,
                                                             long startMs, String startTime, long endMs) {
        Intent intent = new Intent(context.getApplicationContext(), EpgReminderReceiver.class);
        intent.setAction(action);
        intent.putExtra(EXTRA_KEY, key);
        intent.putExtra(EXTRA_UID, uid);
        intent.putExtra(EXTRA_CHANNEL_NAME, channelName);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_START_MS, startMs);
        intent.putExtra(EXTRA_START_TIME, startTime);
        intent.putExtra(EXTRA_END_MS, endMs);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context.getApplicationContext(), requestCode, intent, flags);
    }

    private static boolean pruneExpired(JSONObject map, long nowMs) {
        boolean changed = false;
        Iterator<String> it = map.keys();
        while (it.hasNext()) {
            String k = it.next();
            JSONObject obj = map.optJSONObject(k);
            if (obj == null || obj.optLong("startMs", 0L) <= nowMs - 60_000L) {
                it.remove();
                changed = true;
            }
        }
        return changed;
    }

    private static JSONObject loadMap(Context context, String mapKey) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            return new JSONObject(sp.getString(mapKey, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveMap(Context context, String mapKey, JSONObject map) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(mapKey, map.toString()).apply();
    }

    private static void removeReminderRecord(Context context, String mapKey, String key) {
        if (key == null || key.isEmpty()) return;
        JSONObject map = loadMap(context, mapKey);
        if (map.has(key)) {
            map.remove(key);
            saveMap(context, mapKey, map);
        }
    }
}
