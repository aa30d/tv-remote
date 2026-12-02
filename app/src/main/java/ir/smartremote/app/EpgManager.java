package ir.smartremote.app;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates daily EPG fetching (from iribtv.ir/conductor or Sepehr API),
 * disk caching until the end time of the last program, duration filtering,
 * and live updates. Current-program display priority: EPG schedule first,
 * then Sepehr apiProgram fallback.
 */
public class EpgManager {
    private static final String TAG = "EpgManager";

    public static final String SOURCE_IRIB = "iribtv";
    public static final String SOURCE_SEPEHR = "sepehr";

    public interface SingleListener {
        void onResult(ChannelSchedule schedule, String errorMessage);
    }

    public interface BatchListener {
        void onProgress(String uid, int completed, int total, boolean success);
        void onFinished(int succeeded, int total);
    }

    private final File cacheDir;
    private final SepehrApiClient sepehrApi;
    private final IribConductorClient iribClient;
    private final Map<String, ChannelSchedule> schedules = new ConcurrentHashMap<>();
    private final ExecutorService singlePool = Executors.newCachedThreadPool();
    private final ExecutorService batchPool = Executors.newFixedThreadPool(3);
    private final AtomicBoolean batchCancelled = new AtomicBoolean(false);

    public EpgManager(Context context, SepehrApiClient sepehrApi) {
        this.cacheDir = new File(context.getApplicationContext().getFilesDir(), "epg_cache");
        if (!this.cacheDir.exists()) {
            this.cacheDir.mkdirs();
        }
        this.sepehrApi = sepehrApi;
        this.iribClient = new IribConductorClient();
        loadCachedSchedules();
    }

    private void loadCachedSchedules() {
        File[] files = cacheDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".json")) continue;
            try (FileInputStream fis = new FileInputStream(f)) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
                JSONObject obj = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                ChannelSchedule sched = ChannelSchedule.fromJson(obj);
                if (sched != null) {
                    // Older cache files expire at Tehran midnight; re-derive the
                    // expiry from the last program so a schedule lives exactly as
                    // long as it has programs.
                    long lastEnd = sched.getLastProgramEndMs();
                    if (lastEnd > 0 && sched.expiresAtMs != lastEnd) {
                        sched = new ChannelSchedule(sched.uid, sched.source, sched.tehranDate,
                                sched.fetchedAtMs, lastEnd, sched.programs);
                    }
                }
                if (sched != null && sched.isValidNow()) {
                    schedules.put(sched.uid, sched);
                } else {
                    f.delete();
                }
            } catch (Exception e) {
                f.delete();
            }
        }
    }

    private File getCacheFile(String uid) {
        String safe = uid.replaceAll("[^a-zA-Z0-9_-]", "_");
        return new File(cacheDir, safe + ".json");
    }

    private void saveSchedule(ChannelSchedule schedule) {
        if (schedule == null || schedule.programs.isEmpty()) return;
        schedules.put(schedule.uid, schedule);
        File out = getCacheFile(schedule.uid);
        File tmp = new File(cacheDir, out.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(schedule.toJson().toString().getBytes(StandardCharsets.UTF_8));
            if (out.exists()) out.delete();
            tmp.renameTo(out);
        } catch (Exception e) {
            Log.w(TAG, "Failed saving EPG cache for " + schedule.uid, e);
        }
    }

    public ChannelSchedule getValidSchedule(String uid) {
        if (uid == null) return null;
        ChannelSchedule s = schedules.get(uid);
        if (s == null) return null;
        if (!s.isValidNow()) {
            schedules.remove(uid);
            File f = getCacheFile(uid);
            if (f.exists()) f.delete();
            return null;
        }
        return s;
    }

    public boolean hasValidSchedule(String uid) {
        return getValidSchedule(uid) != null;
    }

    public int getValidScheduleCount(List<ChannelItem> channels) {
        if (channels == null) return 0;
        int count = 0;
        for (ChannelItem ch : channels) {
            if (hasValidSchedule(ch.uid)) count++;
        }
        return count;
    }

    /**
     * Checks if cached schedule matches the desired source (accounting for channels unavailable on iribtv.ir).
     */
    public boolean hasMatchingValidSchedule(String uid, String preferredSource) {
        ChannelSchedule existing = getValidSchedule(uid);
        if (existing == null) return false;
        if (preferredSource == null) return true;
        if (SOURCE_IRIB.equals(preferredSource) && !IribConductorClient.isSupported(uid)) {
            return SOURCE_SEPEHR.equals(existing.source);
        }
        return preferredSource.equals(existing.source);
    }

    public boolean purgeExpired() {
        boolean removedAny = false;
        for (String uid : schedules.keySet()) {
            ChannelSchedule s = schedules.get(uid);
            if (s != null && !s.isValidNow()) {
                schedules.remove(uid);
                File f = getCacheFile(uid);
                if (f.exists()) f.delete();
                removedAny = true;
            }
        }
        return removedAny;
    }

    /**
     * Applies cached valid schedules to all channels (updating program, nextProgram, and progress).
     * Returns true if any channel item changed visually.
     */
    public boolean applySchedulesToChannels(List<ChannelItem> channels, int minDurationMinutes) {
        if (channels == null) return false;
        long now = System.currentTimeMillis();
        boolean changed = false;

        for (ChannelItem ch : channels) {
            ChannelSchedule sched = getValidSchedule(ch.uid);
            if (sched != null) {
                ChannelSchedule.CurrentNextResult res = sched.findCurrentAndNext(now, minDurationMinutes);
                String newProgram = res.current != null ? res.current.title : ch.apiProgram;
                String newNext = res.next != null
                        ? (res.next.getStartTimeFormatted() + " • " + res.next.title)
                        : null;
                int newProgress = res.current != null ? res.progressPermille : -1;
                long elapsed = res.current != null ? (now - res.current.startMs) : -1L;
                boolean newJustStarted = res.currentMatchesMinDuration
                        && res.current != null
                        && elapsed >= 0L
                        && elapsed < 60_000L;

                if (!ch.hasValidEpg
                        || ch.isJustStarted != newJustStarted
                        || !equalsNullable(ch.program, newProgram)
                        || !equalsNullable(ch.nextProgram, newNext)
                        || ch.programProgress != newProgress) {
                    ch.hasValidEpg = true;
                    ch.isJustStarted = newJustStarted;
                    ch.program = newProgram;
                    ch.nextProgram = newNext;
                    ch.programProgress = newProgress;
                    changed = true;
                }
            } else {
                if (ch.hasValidEpg || ch.isJustStarted || ch.nextProgram != null || ch.programProgress != -1
                        || !equalsNullable(ch.program, ch.apiProgram)) {
                    ch.hasValidEpg = false;
                    ch.isJustStarted = false;
                    ch.program = ch.apiProgram;
                    ch.nextProgram = null;
                    ch.programProgress = -1;
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean equalsNullable(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    /**
     * Builds a schedule whose expiry is the end time of its last program.
     */
    private ChannelSchedule buildSchedule(String uid, String source, String tehranDate,
                                          long fetchedAtMs, List<EpgProgram> programs) {
        long expiresAt = 0L;
        for (EpgProgram p : programs) {
            if (p.endMs > expiresAt) expiresAt = p.endMs;
        }
        if (expiresAt <= 0L) {
            expiresAt = ChannelSchedule.getNextTehranMidnightMs();
        }
        return new ChannelSchedule(uid, source, tehranDate, fetchedAtMs, expiresAt, programs);
    }

    public void fetchChannelScheduleAsync(final ChannelItem channel, final String preferredSource,
                                          final boolean forceRefresh, final boolean allowFallback,
                                          final SingleListener listener) {
        singlePool.execute(() -> {
            try {
                ChannelSchedule sched = fetchChannelScheduleSync(channel, preferredSource, forceRefresh, allowFallback);
                if (sched != null && !sched.programs.isEmpty()) {
                    listener.onResult(sched, null);
                } else {
                    String msg = (SOURCE_IRIB.equals(preferredSource) && !IribConductorClient.isSupported(channel.uid) && !allowFallback)
                            ? "این شبکه در پایگاه اطلاع‌رسانی صداوسیما موجود نیست"
                            : "برنامه‌ای برای امروز یافت نشد";
                    listener.onResult(null, msg);
                }
            } catch (Exception e) {
                listener.onResult(null, "خطا در دریافت جدول پخش: " + e.getMessage());
            }
        });
    }

    public ChannelSchedule fetchChannelScheduleSync(ChannelItem channel, String preferredSource,
                                                    boolean forceRefresh, boolean allowFallback) throws Exception {
        if (channel == null) return null;

        if (!forceRefresh && hasValidSchedule(channel.uid)) {
            return getValidSchedule(channel.uid);
        }

        String tehranDate = ChannelSchedule.getTodayTehranDate();
        long now = System.currentTimeMillis();
        Exception lastErr = null;

        if (SOURCE_IRIB.equals(preferredSource)) {
            if (IribConductorClient.isSupported(channel.uid)) {
                try {
                    List<EpgProgram> list = iribClient.fetchChannelSchedule(channel.uid, tehranDate);
                    if (!list.isEmpty()) {
                        ChannelSchedule sched = buildSchedule(channel.uid, SOURCE_IRIB, tehranDate, now, list);
                        saveSchedule(sched);
                        return sched;
                    }
                } catch (Exception e) {
                    lastErr = e;
                    Log.w(TAG, "IRIB fetch failed for " + channel.uid + ": " + e.getMessage());
                }
            }
            if (!allowFallback) {
                if (lastErr != null) throw lastErr;
                return null;
            }
            // Fallback to Sepehr (always used for irinn, ofogh, uhd, ifilmfa, irinn2, or empty/failed iribtv)
            if (channel.id > 0) {
                String json = sepehrApi.fetchChannelEpgJson(channel.id, tehranDate);
                List<EpgProgram> list = SepehrApiClient.parseChannelEpg(json);
                if (!list.isEmpty()) {
                    ChannelSchedule sched = buildSchedule(channel.uid, SOURCE_SEPEHR, tehranDate, now, list);
                    saveSchedule(sched);
                    return sched;
                }
            }
            if (lastErr != null) throw lastErr;
            return null;
        } else {
            // Sepehr primary
            if (channel.id > 0) {
                try {
                    String json = sepehrApi.fetchChannelEpgJson(channel.id, tehranDate);
                    List<EpgProgram> list = SepehrApiClient.parseChannelEpg(json);
                    if (!list.isEmpty()) {
                        ChannelSchedule sched = buildSchedule(channel.uid, SOURCE_SEPEHR, tehranDate, now, list);
                        saveSchedule(sched);
                        return sched;
                    }
                } catch (Exception e) {
                    lastErr = e;
                    Log.w(TAG, "Sepehr EPG fetch failed for " + channel.uid + ": " + e.getMessage());
                }
            }
            if (allowFallback && IribConductorClient.isSupported(channel.uid)) {
                List<EpgProgram> list = iribClient.fetchChannelSchedule(channel.uid, tehranDate);
                if (!list.isEmpty()) {
                    ChannelSchedule sched = buildSchedule(channel.uid, SOURCE_IRIB, tehranDate, now, list);
                    saveSchedule(sched);
                    return sched;
                }
            }
            if (lastErr != null) throw lastErr;
            return null;
        }
    }

    public void fetchAllSchedules(final List<ChannelItem> channels, final String preferredSource,
                                  final boolean forceRefresh, final BatchListener listener) {
        batchCancelled.set(false);
        final int total = channels != null ? channels.size() : 0;
        if (total == 0) {
            listener.onFinished(0, 0);
            return;
        }

        // If every channel already has a valid schedule for today, force re-fetch so action is meaningful.
        boolean allCached = true;
        if (!forceRefresh) {
            for (ChannelItem ch : channels) {
                if (!hasValidSchedule(ch.uid)) {
                    allCached = false;
                    break;
                }
            }
        }
        final boolean effectiveForce = forceRefresh || allCached;

        final AtomicInteger completed = new AtomicInteger(0);
        final AtomicInteger succeeded = new AtomicInteger(0);

        for (final ChannelItem ch : channels) {
            batchPool.execute(() -> {
                if (batchCancelled.get()) return;
                boolean ok = false;
                try {
                    ChannelSchedule s = fetchChannelScheduleSync(ch, preferredSource, effectiveForce, true);
                    ok = (s != null && !s.programs.isEmpty());
                    if (ok) succeeded.incrementAndGet();
                } catch (Exception e) {
                    Log.w(TAG, "Batch EPG failed for " + ch.uid + ": " + e.getMessage());
                }
                int done = completed.incrementAndGet();
                if (!batchCancelled.get()) {
                    listener.onProgress(ch.uid, done, total, ok);
                    if (done >= total) {
                        listener.onFinished(succeeded.get(), total);
                    }
                }
            });
        }
    }

    public void cancelBatch() {
        batchCancelled.set(true);
    }

    public void shutdown() {
        batchCancelled.set(true);
        singlePool.shutdownNow();
        batchPool.shutdownNow();
    }
}
