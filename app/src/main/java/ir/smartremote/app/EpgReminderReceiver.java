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

public class EpgReminderReceiver extends BroadcastReceiver {
    private static final String TAG = "EpgReminderReceiver";
    public static final String ACTION_PROGRAM_REMINDER = "ir.smartremote.app.ACTION_PROGRAM_REMINDER";
    public static final String CHANNEL_ID = "epg_program_reminders";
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

        String key = intent.getStringExtra(EpgReminderManager.EXTRA_KEY);
        if (key != null && !key.isEmpty()) {
            EpgReminderManager.removeReminderRecord(context, key);
        }

        String uid = intent.getStringExtra(EpgReminderManager.EXTRA_UID);
        String channelName = intent.getStringExtra(EpgReminderManager.EXTRA_CHANNEL_NAME);
        String title = intent.getStringExtra(EpgReminderManager.EXTRA_TITLE);
        String startTime = intent.getStringExtra(EpgReminderManager.EXTRA_START_TIME);

        if (channelName == null || channelName.isEmpty()) channelName = "شبکه تلویزیونی";
        if (title == null || title.isEmpty()) title = "برنامه مورد نظر";

        ensureNotificationChannel(context);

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

        String body = (startTime != null && !startTime.isEmpty())
                ? (title + " • شروع از ساعت " + startTime)
                : title;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_schedule)
                .setContentTitle("پخش برنامه از " + channelName)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(
                        "برنامه «" + title + "» هم‌اکنون در " + channelName + " شروع شد."))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)
                .setVibrate(new long[]{0L, 400L, 200L, 400L})
                .setLights(0xFF00B0F0, 1000, 1000)
                .setAutoCancel(true)
                .setContentIntent(contentPi);

        try {
            NotificationManagerCompat nm = NotificationManagerCompat.from(context);
            if (nm.areNotificationsEnabled()) {
                nm.notify(notifId, builder.build());
            }
        } catch (SecurityException se) {
            Log.w(TAG, "Missing notification permission", se);
        }
    }

    public static void ensureNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "یادآور پخش برنامه‌ها",
                NotificationManager.IMPORTANCE_HIGH
        );
        channel.setDescription("اعلان زمان شروع برنامه‌های انتخاب‌شده در جدول پخش");
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{0L, 400L, 200L, 400L});
        android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                .build();
        channel.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI, attrs);
        channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(channel);
    }
}
