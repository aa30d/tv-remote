package ir.smartremote.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Persists the user's followed-program rules and resolves their air times
 * from the cached EPG schedules.
 */
public class FollowedProgramManager {

    private static final String TAG = "FollowedProgramManager";
    private static final String PREFS_NAME = "followed_programs_prefs";
    private static final String KEY_RULES = "rules_json";

    /** Repeated airings of the same pattern closer than this are merged. */
    public static final long REPEAT_MERGE_WINDOW_MS = 30L * 60L * 1000L;

    /** One concrete airing of a followed rule (rule + channel + program). */
    public static class Airing {
        public final FollowedProgram rule;
        public final ChannelItem channel;
        public final EpgProgram program;

        public Airing(FollowedProgram rule, ChannelItem channel, EpgProgram program) {
            this.rule = rule;
            this.channel = channel;
            this.program = program;
        }
    }

    private final SharedPreferences prefs;

    public FollowedProgramManager(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<FollowedProgram> load() {
        String raw = prefs.getString(KEY_RULES, "[]");
        try {
            return FollowedProgram.listFromJson(new JSONArray(raw));
        } catch (Exception e) {
            Log.w(TAG, "Failed to read followed programs", e);
            return new ArrayList<>();
        }
    }

    public void save(List<FollowedProgram> rules) {
        prefs.edit().putString(KEY_RULES, FollowedProgram.listToJson(rules).toString()).apply();
    }

    public void upsert(FollowedProgram rule) {
        if (rule == null) return;
        List<FollowedProgram> rules = load();
        boolean replaced = false;
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id != null && rules.get(i).id.equals(rule.id)) {
                rules.set(i, rule);
                replaced = true;
                break;
            }
        }
        if (!replaced) rules.add(rule);
        save(rules);
    }

    public void remove(String ruleId) {
        if (ruleId == null) return;
        List<FollowedProgram> rules = load();
        for (int i = rules.size() - 1; i >= 0; i--) {
            if (ruleId.equals(rules.get(i).id)) rules.remove(i);
        }
        save(rules);
    }

    public FollowedProgram findById(String ruleId) {
        if (ruleId == null) return null;
        for (FollowedProgram rule : load()) {
            if (ruleId.equals(rule.id)) return rule;
        }
        return null;
    }

    /**
     * Returns every airing scheduled today (Tehran time) for the given channels,
     * sorted by start time. Programs that already ended are included so the
     * section can show the whole day.
     */
    public List<Airing> getTodayAirings(List<ChannelItem> channels, EpgManager epgManager) {
        return getTodayAirings(channels, epgManager, 0);
    }

    /**
     * Today's airings of every followed rule.
     *
     * @param minDurationMinutes programs shorter than this are ignored (the
     *                           default is 5 minutes; ads and few-second
     *                           "motion posters" are dropped this way).
     *
     * Repeats of the same rule/channel closer than 30 minutes are merged: only
     * the earliest one is kept (the rest are continuations of it).
     */
    public List<Airing> getTodayAirings(List<ChannelItem> channels, EpgManager epgManager,
                                        int minDurationMinutes) {
        List<Airing> out = new ArrayList<>();
        List<FollowedProgram> rules = load();
        if (rules.isEmpty() || channels == null || epgManager == null) return out;

        long dayStart = startOfTodayTehranMs();
        long dayEnd = dayStart + 24L * 60L * 60L * 1000L;
        int minSeconds = Math.max(0, minDurationMinutes) * 60;

        for (ChannelItem channel : channels) {
            if (channel == null) continue;
            ChannelSchedule schedule = epgManager.getValidSchedule(channel.uid);
            if (schedule == null) continue;
            for (EpgProgram program : schedule.programs) {
                if (program.startMs < dayStart || program.startMs >= dayEnd) continue;
                if (minSeconds > 0 && program.durationSeconds < minSeconds) continue;
                for (FollowedProgram rule : rules) {
                    if (rule.matches(channel.uid, program)) {
                        out.add(new Airing(rule, channel, program));
                        break;
                    }
                }
            }
        }

        Collections.sort(out, new Comparator<Airing>() {
            @Override
            public int compare(Airing a, Airing b) {
                return Long.compare(a.program.startMs, b.program.startMs);
            }
        });
        return mergeRepeats(out);
    }

    /**
     * Keeps only the earliest airing when the same rule repeats on the same
     * channel shortly afterwards (e.g. "قسمت ۱", a short break, then
     * "ادامه قسمت ۱").
     *
     * The gap is measured between the <b>end of the previous program</b> and the
     * <b>start of the new one</b>: if it is under {@link #REPEAT_MERGE_WINDOW_MS}
     * the new entry is a continuation and is dropped.
     */
    public static List<Airing> mergeRepeats(List<Airing> airings) {
        List<Airing> kept = new ArrayList<>();
        if (airings == null) return kept;
        java.util.Map<String, Long> lastKeptEnd = new java.util.HashMap<>();
        for (Airing airing : airings) {
            String key = (airing.channel != null ? airing.channel.uid : "")
                    + "|" + (airing.rule != null ? airing.rule.id : "");
            Long previousEnd = lastKeptEnd.get(key);
            if (previousEnd != null
                    && airing.program.startMs - previousEnd < REPEAT_MERGE_WINDOW_MS) {
                // Same programme continuing after an ad break / short insert.
                lastKeptEnd.put(key, Math.max(previousEnd, airing.program.endMs));
                continue;
            }
            lastKeptEnd.put(key, airing.program.endMs);
            kept.add(airing);
        }
        return kept;
    }

    /** Upcoming airings only (used for quick previews and notifications). */
    public List<Airing> getUpcomingAirings(List<ChannelItem> channels, EpgManager epgManager,
                                           long nowMs, int minDurationMinutes) {
        List<Airing> all = getTodayAirings(channels, epgManager, minDurationMinutes);
        List<Airing> upcoming = new ArrayList<>();
        for (Airing airing : all) {
            if (airing.program.endMs > nowMs) upcoming.add(airing);
        }
        return upcoming;
    }

    /**
     * Matches the rules against an arbitrary list of programs (used by the
     * live preview inside the follow dialog). Each entry of {@code programs}
     * belongs to {@code channelUid}.
     */
    public List<EpgProgram> previewMatches(FollowedProgram rule, String channelUid,
                                           List<EpgProgram> programs, boolean requireTime,
                                           int minDurationMinutes) {
        List<EpgProgram> out = new ArrayList<>();
        if (rule == null || programs == null) return out;
        int minSeconds = Math.max(0, minDurationMinutes) * 60;
        long lastKeptEnd = -1L;
        for (EpgProgram program : programs) {
            if (program == null) continue;
            if (minSeconds > 0 && program.durationSeconds < minSeconds) continue;
            if (!rule.matchesAllChannels() && rule.channelUid != null
                    && !rule.channelUid.equals(channelUid)) {
                continue;
            }
            boolean titleOk = rule.matchesTitle(program.title);
            boolean timeOk = !requireTime || rule.matchesTime(program);
            if (!titleOk || !timeOk) continue;
            // Compare the end of the previous match with the start of this one.
            if (lastKeptEnd >= 0 && program.startMs - lastKeptEnd < REPEAT_MERGE_WINDOW_MS) {
                lastKeptEnd = Math.max(lastKeptEnd, program.endMs);
                continue;
            }
            lastKeptEnd = program.endMs;
            out.add(program);
        }
        return out;
    }

    public static long startOfTodayTehranMs() {
        Calendar cal = Calendar.getInstance(ChannelSchedule.TEHRAN_TZ);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }
}
