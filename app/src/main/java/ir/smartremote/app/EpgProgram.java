package ir.smartremote.app;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class EpgProgram {
    public final String title;
    public final String description;
    public final long startMs;
    public final long endMs;
    public final int durationSeconds;

    public EpgProgram(String title, String description, long startMs, long endMs, int durationSeconds) {
        this.title = title != null ? title.trim() : "";
        this.description = description != null ? description.trim() : "";
        this.startMs = startMs;
        this.endMs = Math.max(startMs, endMs);
        int derived = (int) Math.max(0L, (this.endMs - this.startMs) / 1000L);
        this.durationSeconds = durationSeconds > 0 ? durationSeconds : derived;
    }

    public boolean isActiveAt(long nowMs) {
        return nowMs >= startMs && nowMs < endMs;
    }

    public int getProgressPermille(long nowMs) {
        long total = endMs - startMs;
        if (total <= 0) return 0;
        long elapsed = nowMs - startMs;
        if (elapsed <= 0) return 0;
        if (elapsed >= total) return 1000;
        return (int) ((elapsed * 1000L) / total);
    }

    public static String formatTimeHHmm(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.US);
        sdf.setTimeZone(TimeZone.getDefault());
        return sdf.format(new Date(epochMs));
    }

    public String getStartTimeFormatted() {
        return formatTimeHHmm(startMs);
    }

    public String getEndTimeFormatted() {
        return formatTimeHHmm(endMs);
    }

    public String getDurationLabel() {
        if (durationSeconds < 60) {
            return durationSeconds + " ثانیه";
        }
        int totalMin = Math.max(1, Math.round(durationSeconds / 60f));
        if (totalMin < 60) {
            return totalMin + " دقیقه";
        }
        int h = totalMin / 60;
        int m = totalMin % 60;
        if (m == 0) {
            return h + " ساعت";
        }
        return h + " ساعت و " + m + " دقیقه";
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("title", title);
            obj.put("description", description);
            obj.put("startMs", startMs);
            obj.put("endMs", endMs);
            obj.put("durationSeconds", durationSeconds);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static EpgProgram fromJson(JSONObject obj) {
        if (obj == null) return null;
        String title = obj.optString("title", "").trim();
        if (title.isEmpty()) return null;
        String desc = obj.optString("description", "");
        long startMs = obj.optLong("startMs", 0L);
        long endMs = obj.optLong("endMs", 0L);
        int durSec = obj.optInt("durationSeconds", 0);
        if (startMs <= 0L) return null;
        if (endMs <= startMs && durSec > 0) {
            endMs = startMs + durSec * 1000L;
        }
        return new EpgProgram(title, desc, startMs, endMs, durSec);
    }
}
