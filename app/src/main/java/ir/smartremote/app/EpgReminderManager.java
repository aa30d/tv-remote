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
 * for upcoming EPG programs.
 */
public class EpgReminderManager {
    private static final String TAG = "EpgReminderManager";
    private static final String PREFS_NAME = "epg_reminders_prefs";
    private static final String KEY_REMINDERS = "reminders_json";
    private static final String KEY_LEAD_MIN = "notify_lead_minutes";
    private static final String KEY_SOUND_URI = "notify_sound_uri";
    private static final String KEY_TTS = "notify_tts";

    /** Sound modes stored in prefs. */
    public static final String SOUND_DEFAULT = "";
    public static final String SOUND_SILENT = "silent";

    public static final String EXTRA_KEY = "reminder_key";
    public static final String EXTRA_UID = "channel_uid";
    public static final String EXTRA_CHANNEL_NAME = "channel_name";
    public static final String EXTRA_TITLE = "program_title";
    public static final String EXTRA_START_MS = "program_start_ms";
    public static final String EXTRA_START_TIME = "program_start_time";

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

    /** Alarm trigger time for a program that starts at {@code startMs}. */
    public static long triggerAtMs(Context context, long startMs) {
        long lead = getLeadMinutes(context) * 60_000L;
        long trigger = startMs - lead;
        long now = System.currentTimeMillis();
        // Never fire in the past; if the lead time has already slipped by, notify soon.
        return trigger > now ? trigger : now + 1500L;
    }

    public static boolean isScheduled(Context context, String uid, long startMs) {
        if (startMs <= System.currentTimeMillis()) return false;
        String key = makeKey(uid, startMs);
        JSONObject map = loadMap(context);
        return map.has(key);
    }

    public static boolean scheduleReminder(Context context, String uid, String channelName,
                                           String title, long startMs) {
        long now = System.currentTimeMillis();
        if (startMs <= now) return false;

        String key = makeKey(uid, startMs);
        String startTime = EpgProgram.formatTimeHHmm(startMs);
        String safeChannel = channelName != null ? channelName : uid;
        String safeTitle = title != null ? title : "";

        JSONObject map = loadMap(context);
        pruneExpired(map, now);

        try {
            JSONObject entry = new JSONObject();
            entry.put("uid", uid);
            entry.put("channelName", safeChannel);
            entry.put("title", safeTitle);
            entry.put("startMs", startMs);
            entry.put("startTime", startTime);
            map.put(key, entry);
            saveMap(context, map);
        } catch (Exception e) {
            Log.w(TAG, "Failed saving reminder", e);
        }

        scheduleAlarm(context, key, uid, safeChannel, safeTitle, startMs, startTime);
        return true;
    }

    public static void cancelReminder(Context context, String uid, long startMs) {
        String key = makeKey(uid, startMs);
        removeReminderRecord(context, key);

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = buildBroadcastPendingIntent(context, key, uid, "", "", startMs, "");
        am.cancel(pi);
        pi.cancel();
    }

    public static void removeReminderRecord(Context context, String key) {
        if (key == null || key.isEmpty()) return;
        JSONObject map = loadMap(context);
        if (map.has(key)) {
            map.remove(key);
            saveMap(context, map);
        }
    }

    public static void rescheduleAllPending(Context context) {
        long now = System.currentTimeMillis();
        JSONObject map = loadMap(context);
        boolean pruned = pruneExpired(map, now);
        if (pruned) {
            saveMap(context, map);
        }

        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject entry = map.optJSONObject(key);
            if (entry == null) continue;
            long startMs = entry.optLong("startMs", 0L);
            if (startMs <= now) continue;
            String uid = entry.optString("uid", "");
            String chName = entry.optString("channelName", uid);
            String title = entry.optString("title", "");
            String startTime = entry.optString("startTime", EpgProgram.formatTimeHHmm(startMs));
            scheduleAlarm(context, key, uid, chName, title, startMs, startTime);
        }
    }

    private static void scheduleAlarm(Context context, String key, String uid, String channelName,
                                      String title, long startMs, String startTime) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        // Fire "lead minutes" before the airing (global setting, default: on time).
        final long triggerAt = triggerAtMs(context, startMs);
        PendingIntent pi = buildBroadcastPendingIntent(context, key, uid, channelName, title, startMs, startTime);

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

    private static PendingIntent buildBroadcastPendingIntent(Context context, String key, String uid,
                                                             String channelName, String title,
                                                             long startMs, String startTime) {
        Intent intent = new Intent(context.getApplicationContext(), EpgReminderReceiver.class);
        intent.setAction(EpgReminderReceiver.ACTION_PROGRAM_REMINDER);
        intent.putExtra(EXTRA_KEY, key);
        intent.putExtra(EXTRA_UID, uid);
        intent.putExtra(EXTRA_CHANNEL_NAME, channelName);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_START_MS, startMs);
        intent.putExtra(EXTRA_START_TIME, startTime);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context.getApplicationContext(), key.hashCode(), intent, flags);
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

    private static JSONObject loadMap(Context context) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        try {
            return new JSONObject(sp.getString(KEY_REMINDERS, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveMap(Context context, JSONObject map) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_REMINDERS, map.toString()).apply();
    }
}
