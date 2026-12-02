package ir.smartremote.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class ChannelSchedule {
    public static final TimeZone TEHRAN_TZ = TimeZone.getTimeZone("Asia/Tehran");

    public static class CurrentNextResult {
        public final EpgProgram current;
        public final EpgProgram next;
        public final int progressPermille;
        public final boolean currentMatchesMinDuration;

        public CurrentNextResult(EpgProgram current, EpgProgram next, int progressPermille,
                                 boolean currentMatchesMinDuration) {
            this.current = current;
            this.next = next;
            this.progressPermille = progressPermille;
            this.currentMatchesMinDuration = currentMatchesMinDuration;
        }
    }

    public final String uid;
    public final String source; // "iribtv" | "sepehr"
    public final String tehranDate; // yyyy-MM-dd
    public final long fetchedAtMs;
    public final long expiresAtMs; // Next Tehran midnight (00:00:00.000)
    public final List<EpgProgram> programs;

    public ChannelSchedule(String uid, String source, String tehranDate, long fetchedAtMs,
                           long expiresAtMs, List<EpgProgram> programs) {
        this.uid = uid;
        this.source = source;
        this.tehranDate = tehranDate;
        this.fetchedAtMs = fetchedAtMs;
        this.expiresAtMs = expiresAtMs;
        List<EpgProgram> copy = programs != null ? new ArrayList<>(programs) : new ArrayList<>();
        Collections.sort(copy, new Comparator<EpgProgram>() {
            @Override
            public int compare(EpgProgram a, EpgProgram b) {
                return Long.compare(a.startMs, b.startMs);
            }
        });
        this.programs = Collections.unmodifiableList(copy);
    }

    public static String getTodayTehranDate() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(TEHRAN_TZ);
        return sdf.format(new Date());
    }

    public static long getNextTehranMidnightMs() {
        Calendar cal = Calendar.getInstance(TEHRAN_TZ);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_MONTH, 1);
        return cal.getTimeInMillis();
    }

    public boolean isValidNow() {
        if (programs.isEmpty()) return false;
        long now = System.currentTimeMillis();
        // Expiry is the end time of the last program (see EpgManager).
        // Date check removed: a schedule fetched for today stays valid
        // into the early morning until its last program ends.
        return now < expiresAtMs;
    }

    public long getLastProgramEndMs() {
        long max = 0L;
        for (EpgProgram p : programs) {
            if (p.endMs > max) max = p.endMs;
        }
        return max;
    }

    public List<EpgProgram> getFilteredPrograms(int minDurationMinutes) {
        return getFilteredPrograms(minDurationMinutes, System.currentTimeMillis());
    }

    /**
     * Filters by minimum duration, but the current program and the next
     * upcoming program are always kept even when shorter than the minimum.
     */
    public List<EpgProgram> getFilteredPrograms(int minDurationMinutes, long nowMs) {
        if (minDurationMinutes <= 0) return programs;
        int minSec = minDurationMinutes * 60;

        EpgProgram current = null;
        for (int i = programs.size() - 1; i >= 0; i--) {
            if (programs.get(i).isActiveAt(nowMs)) {
                current = programs.get(i);
                break;
            }
        }
        EpgProgram next = null;
        for (int i = 0; i < programs.size(); i++) {
            EpgProgram p = programs.get(i);
            if (p == current) continue;
            if (p.startMs > nowMs) {
                next = p;
                break;
            }
        }

        List<EpgProgram> out = new ArrayList<>();
        for (EpgProgram p : programs) {
            if (p.durationSeconds >= minSec || p == current || p == next) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * Resolves current program, next upcoming program (respecting minDurationMinutes filter),
     * and current progress (0..1000).
     */
    public CurrentNextResult findCurrentAndNext(long nowMs, int minDurationMinutes) {
        int minSec = minDurationMinutes > 0 ? minDurationMinutes * 60 : 0;

        EpgProgram current = null;
        boolean matchesMin = false;
        // Prefer matching a program that satisfies the duration filter (scan backward so latest-starting active wins)
        for (int i = programs.size() - 1; i >= 0; i--) {
            EpgProgram p = programs.get(i);
            if (p.durationSeconds >= minSec && p.isActiveAt(nowMs)) {
                current = p;
                matchesMin = true;
                break;
            }
        }
        // If nowMs is inside a filtered-out short break/ad, fall back to the active unfiltered item
        if (current == null && minSec > 0) {
            for (int i = programs.size() - 1; i >= 0; i--) {
                EpgProgram p = programs.get(i);
                if (p.isActiveAt(nowMs)) {
                    current = p;
                    matchesMin = false;
                    break;
                }
            }
        }

        // The next program shown on the channel card skips entries shorter than
        // the minimum duration filter (promos, breaks). The EPG sheet itself
        // lists every program.
        EpgProgram next = null;
        for (int i = 0; i < programs.size(); i++) {
            EpgProgram p = programs.get(i);
            if (p == current) continue;
            if (p.startMs > nowMs && p.durationSeconds >= minSec) {
                next = p;
                break;
            }
        }
        if (next == null && minSec > 0) {
            // Nothing long enough ahead: fall back to the immediate next entry.
            for (int i = 0; i < programs.size(); i++) {
                EpgProgram p = programs.get(i);
                if (p == current) continue;
                if (p.startMs > nowMs) {
                    next = p;
                    break;
                }
            }
        }

        int progress = current != null ? current.getProgressPermille(nowMs) : -1;
        return new CurrentNextResult(current, next, progress, matchesMin);
    }

    public JSONObject toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("uid", uid);
            root.put("source", source);
            root.put("tehranDate", tehranDate);
            root.put("fetchedAtMs", fetchedAtMs);
            root.put("expiresAtMs", expiresAtMs);
            JSONArray arr = new JSONArray();
            for (EpgProgram p : programs) {
                arr.put(p.toJson());
            }
            root.put("programs", arr);
        } catch (Exception ignored) {
        }
        return root;
    }

    public static ChannelSchedule fromJson(JSONObject root) {
        if (root == null) return null;
        String uid = root.optString("uid", "").trim();
        String source = root.optString("source", "sepehr");
        String date = root.optString("tehranDate", "");
        long fetchedAt = root.optLong("fetchedAtMs", 0L);
        long expiresAt = root.optLong("expiresAtMs", 0L);
        if (uid.isEmpty() || date.isEmpty() || expiresAt <= 0L) return null;

        JSONArray arr = root.optJSONArray("programs");
        List<EpgProgram> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                EpgProgram p = EpgProgram.fromJson(arr.optJSONObject(i));
                if (p != null) list.add(p);
            }
        }
        return new ChannelSchedule(uid, source, date, fetchedAt, expiresAt, list);
    }
}
