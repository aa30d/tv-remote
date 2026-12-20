package ir.smartremote.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import ir.smartremote.app.ir.IrManager;

public class EpgReminderReceiver extends BroadcastReceiver {
    private static final String TAG = "EpgReminderReceiver";
    public static final String ACTION_PROGRAM_REMINDER = "ir.smartremote.app.ACTION_PROGRAM_REMINDER";
    /** «بگیر» notification button: dial the channel right now. */
    public static final String ACTION_DIAL_NOW = "ir.smartremote.app.ACTION_DIAL_NOW";
    /** Scheduled «بگیر» reminder: dial the channel when the program starts. */
    public static final String ACTION_AUTO_DIAL = "ir.smartremote.app.ACTION_AUTO_DIAL";
    /** Fires at program end and removes the reminder notification. */
    public static final String ACTION_DISMISS_NOTIFICATION = "ir.smartremote.app.ACTION_DISMISS_NOTIFICATION";
    public static final String CHANNEL_ID_PREFIX = "epg_program_reminders";
    public static final String EXTRA_OPEN_CHANNEL_UID = "extra_open_channel_uid";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            EpgReminderManager.rescheduleAllPending(context);
            return;
        }

        if (EpgReminderReceiver.ACTION_DISMISS_NOTIFICATION.equals(action)) {
            int notifId = intent.getIntExtra(EpgReminderManager.EXTRA_NOTIF_ID, -1);
            if (notifId >= 0) {
                NotificationManagerCompat.from(context).cancel(notifId);
            }
            return;
        }

        if (ACTION_DIAL_NOW.equals(action)) {
            String uid = intent.getStringExtra(EpgReminderManager.EXTRA_UID);
            dialChannel(context, uid);
            // The «بگیر» button replaces the reminder: dismiss the notification.
            int notifId = intent.getIntExtra(EpgReminderManager.EXTRA_NOTIF_ID, -1);
            if (notifId >= 0) {
                NotificationManagerCompat.from(context).cancel(notifId);
            }
            return;
        }

        if (ACTION_AUTO_DIAL.equals(action)) {
            String key = intent.getStringExtra(EpgReminderManager.EXTRA_KEY);
            if (key != null && !key.isEmpty()) {
                EpgReminderManager.removeDialRecord(context, key);
            }
            String uid = intent.getStringExtra(EpgReminderManager.EXTRA_UID);
            dialChannel(context, uid);
            return;
        }

        String key = intent.getStringExtra(EpgReminderManager.EXTRA_KEY);
        if (key != null && !key.isEmpty()) {
            EpgReminderManager.removeReminderRecord(context, key);
        }

        String uid = intent.getStringExtra(EpgReminderManager.EXTRA_UID);
        String channelName = intent.getStringExtra(EpgReminderManager.EXTRA_CHANNEL_NAME);
        String title = intent.getStringExtra(EpgReminderManager.EXTRA_TITLE);
        String startTime = intent.getStringExtra(EpgReminderManager.EXTRA_START_TIME);
        long endMs = intent.getLongExtra(EpgReminderManager.EXTRA_END_MS, 0L);

        if (channelName == null || channelName.isEmpty()) channelName = "شبکه تلویزیونی";
        if (title == null || title.isEmpty()) title = "برنامه مورد نظر";

        ensureNotificationChannel(context);
        final String channelId = channelId(context);

        long startMs = intent.getLongExtra(EpgReminderManager.EXTRA_START_MS, 0L);
        long now = System.currentTimeMillis();
        int minutesLeft = startMs > now ? (int) Math.round((startMs - now) / 60_000.0) : 0;
        String leadText = minutesLeft >= 1
                ? ("حدود " + minutesLeft + " دقیقه دیگر")
                : "هم‌اکنون";

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (uid != null && !uid.isEmpty()) {
            openIntent.putExtra(EXTRA_OPEN_CHANNEL_UID, uid);
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        int notifId = (key != null && !key.isEmpty()) ? key.hashCode() : (int) System.currentTimeMillis();
        PendingIntent contentPi = PendingIntent.getActivity(context, notifId, openIntent, piFlags);

        // «بگیر» action: tune the TV to this channel immediately.
        Intent dialIntent = new Intent(context.getApplicationContext(), EpgReminderReceiver.class);
        dialIntent.setAction(ACTION_DIAL_NOW);
        dialIntent.putExtra(EpgReminderManager.EXTRA_UID, uid);
        dialIntent.putExtra(EpgReminderManager.EXTRA_NOTIF_ID, notifId);
        PendingIntent dialPi = PendingIntent.getBroadcast(context.getApplicationContext(),
                notifId ^ 0xD1, dialIntent, piFlags);

        String body = (startTime != null && !startTime.isEmpty())
                ? (title + " • ساعت " + startTime)
                : title;

        boolean ttsEnabled = EpgReminderManager.isTtsEnabled(context);
        boolean silent = ttsEnabled || EpgReminderManager.SOUND_SILENT.equals(EpgReminderManager.getSoundUri(context));

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_schedule)
                .setContentTitle("پخش برنامه از " + channelName)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(
                        "برنامه «" + title + "» " + leadText + " در " + channelName + " شروع می‌شود."))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setVibrate(new long[]{0L, 400L, 200L, 400L})
                .setLights(0xFF00B0F0, 1000, 1000)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .addAction(R.drawable.ic_tune, "بگیر", dialPi);

        // Auto-remove the notification when the program ends.
        if (endMs > now) {
            builder.setTimeoutAfter(endMs - now);
            EpgReminderManager.scheduleAutoCancelAlarm(context, notifId, endMs);
        }

        if (silent) {
            builder.setSound(null);
            builder.setDefaults(NotificationCompat.DEFAULT_VIBRATE | NotificationCompat.DEFAULT_LIGHTS);
        } else {
            // Pre-O the builder controls the sound; from O on the channel does.
            String soundUri = EpgReminderManager.getSoundUri(context);
            if (EpgReminderManager.SOUND_DEFAULT.equals(soundUri)) {
                builder.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI);
                builder.setDefaults(NotificationCompat.DEFAULT_ALL);
            } else {
                builder.setSound(android.net.Uri.parse(soundUri));
                builder.setDefaults(NotificationCompat.DEFAULT_VIBRATE | NotificationCompat.DEFAULT_LIGHTS);
            }
        }

        try {
            NotificationManagerCompat nm = NotificationManagerCompat.from(context);
            if (nm.areNotificationsEnabled()) {
                nm.notify(notifId, builder.build());
            }
        } catch (SecurityException se) {
            Log.w(TAG, "Missing notification permission", se);
        }

        if (ttsEnabled) {
            TtsSpeaker.speak(context, "برنامه " + title + " در شبکه " + channelName + " " + leadText + " شروع می‌شود");
        }
    }

    /**
     * Sends the saved IR channel code of {@code uid} (auto-dial / «بگیر»).
     * Runs on a background thread under {@code goAsync()} so the IR digit
     * sequence can finish before the broadcast is recycled.
     */
    private void dialChannel(final Context context, final String uid) {
        final String code = EpgReminderManager.loadChannelCode(context, uid);
        if (code == null || code.isEmpty()) {
            Log.w(TAG, "No channel code saved for uid=" + uid + ", skipping auto-dial");
            return;
        }
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                IrManager ir = new IrManager(context.getApplicationContext());
                ir.dialCode(code);
                // dialCode() sends asynchronously with inter-digit gaps; give it
                // enough wall time before tearing the IR thread down again.
                try {
                    Thread.sleep(4000L);
                } catch (InterruptedException ignored) {
                }
                ir.release();
            } catch (Exception e) {
                Log.w(TAG, "Auto-dial failed", e);
            } finally {
                result.finish();
            }
        }, "smartremote-auto-dial").start();
    }

    /** Channel id derived from the sound settings (channel sounds are immutable). */
    public static String channelId(Context context) {
        String sound = EpgReminderManager.getSoundUri(context);
        boolean tts = EpgReminderManager.isTtsEnabled(context);
        String tag = tts ? "tts" : sound;
        return CHANNEL_ID_PREFIX + "_" + Integer.toHexString(tag != null ? tag.hashCode() : 0);
    }

    public static void ensureNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String id = channelId(context);
        if (nm.getNotificationChannel(id) != null) return;

        NotificationChannel channel = new NotificationChannel(
                id,
                "یادآور پخش برنامه‌ها",
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription("اعلان زمان شروع برنامه‌های انتخاب‌شده در جدول پخش");
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{0L, 400L, 200L, 400L});

        boolean tts = EpgReminderManager.isTtsEnabled(context);
        String soundUri = EpgReminderManager.getSoundUri(context);
        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                .build();
        if (tts || EpgReminderManager.SOUND_SILENT.equals(soundUri)) {
            channel.setSound(null, null);
        } else if (EpgReminderManager.SOUND_DEFAULT.equals(soundUri)) {
            channel.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI, attrs);
        } else {
            channel.setSound(android.net.Uri.parse(soundUri), attrs);
        }
        channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(channel);
    }
}
