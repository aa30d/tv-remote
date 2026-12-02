package ir.smartremote.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Two-level persistent disk + in-memory LruCache for channel thumbnails,
 * captured live frames (Telewebion / Sepehr), Sepehr previews, and channel logos.
 */
public class ImageCacheManager {
    public static final String MODE_TELEWEBION = "telewebion";
    public static final String MODE_SEPEHR = "sepehr";
    public static final String MODE_SEPEHR_PREVIEW = "sepehr_preview";

    private static final String UA = "Mozilla/5.0 (Android 12; Mobile; rv:161.0) Gecko/161.0 Firefox/161.0";

    public interface PreviewRefreshListener {
        void onProgress(String uid, int completed, int total, boolean success);
        void onFinished(int succeeded, int total);
    }

    private final File diskDir;
    private final LruCache<String, Bitmap> memCache;
    private final ExecutorService loaderPool = Executors.newFixedThreadPool(4);
    private final ExecutorService previewPool = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> inFlight = Collections.synchronizedSet(new HashSet<>());
    private final AtomicBoolean previewRefreshCancelled = new AtomicBoolean(false);

    private volatile String imageMode = MODE_TELEWEBION;

    public ImageCacheManager(Context context) {
        this.diskDir = new File(context.getApplicationContext().getFilesDir(), "channel_thumbs");
        if (!this.diskDir.exists()) {
            this.diskDir.mkdirs();
        }
        int maxMemKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheSizeKb = Math.min(28 * 1024, Math.max(4 * 1024, maxMemKb / 7));
        this.memCache = new LruCache<String, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    public void setImageMode(String mode) {
        if (MODE_SEPEHR.equals(mode) || MODE_SEPEHR_PREVIEW.equals(mode)) {
            this.imageMode = mode;
        } else {
            this.imageMode = MODE_TELEWEBION;
        }
    }

    public String getImageMode() {
        return imageMode;
    }

    public File getLegacyFrameFile(String uid) {
        return new File(diskDir, sanitize(uid) + "_frame.jpg");
    }

    public File getFrameFile(String uid, String source) {
        String suffix = MODE_SEPEHR.equals(source) ? "_frame_sp.jpg" : "_frame_tw.jpg";
        return new File(diskDir, sanitize(uid) + suffix);
    }

    public File getPreviewFile(String uid) {
        return new File(diskDir, sanitize(uid) + "_preview.jpg");
    }

    public File getLogoFile(String uid) {
        return new File(diskDir, sanitize(uid) + "_logo.png");
    }

    private String sanitize(String uid) {
        return uid.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    /** Cached thumbnails older than this (with no valid schedule) are discarded. */
    public static final long STALE_IMAGE_MAX_AGE_MS = 60L * 60L * 1000L;

    /**
     * Deletes every cached image of a channel (captured frames for both sources,
     * legacy frame and Sepehr preview) and drops it from the memory cache, so the
     * next bind downloads a fresh image. Used when a program has ended.
     */
    public void expireChannelImages(String uid) {
        if (uid == null) return;
        String s = sanitize(uid);
        String[] names = {
                s + "_frame.jpg",
                s + "_frame_tw.jpg",
                s + "_frame_sp.jpg",
                s + "_preview.jpg"
        };
        for (String name : names) {
            File f = new File(diskDir, name);
            if (f.exists()) f.delete();
        }
        memCache.remove(MODE_TELEWEBION + ":" + uid);
        memCache.remove(MODE_SEPEHR + ":" + uid);
        memCache.remove(MODE_SEPEHR_PREVIEW + ":" + uid);
    }

    /**
     * Removes cached thumbnails that are stale: files older than one hour that
     * belong to channels with no valid (fresh) schedule, plus files of channels
     * that no longer exist. Channels in {@code keepUids} with a valid schedule
     * are preserved.
     */
    public void expireStaleImages(Set<String> keepUids) {
        File[] files = diskDir.listFiles();
        if (files == null) return;
        Set<String> keep = new HashSet<>();
        if (keepUids != null) {
            for (String uid : keepUids) {
                if (uid != null) keep.add(sanitize(uid));
            }
        }
        long now = System.currentTimeMillis();
        boolean removedAny = false;
        for (File f : files) {
            if (!f.isFile()) continue;
            String name = f.getName();
            if (name.endsWith(".tmp")) {
                f.delete();
                continue;
            }
            if (!(name.endsWith(".jpg") || name.endsWith(".png"))) continue;
            String base = name;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            String uid = base;
            for (String suffix : new String[]{"_frame_tw", "_frame_sp", "_frame", "_preview", "_logo"}) {
                if (uid.endsWith(suffix)) {
                    uid = uid.substring(0, uid.length() - suffix.length());
                    break;
                }
            }
            if (keep.contains(uid)) continue;
            boolean stale = (now - f.lastModified()) > STALE_IMAGE_MAX_AGE_MS;
            if (stale && f.delete()) removedAny = true;
        }
        if (removedAny) {
            memCache.evictAll();
        }
    }

    /**
     * Saves a captured first-frame bitmap to persistent disk cache + updates memory cache immediately.
     */
    public boolean saveCapturedFrame(String uid, String source, Bitmap bitmap) {
        if (uid == null || bitmap == null) return false;
        String normSource = MODE_SEPEHR.equals(source) ? MODE_SEPEHR : MODE_TELEWEBION;
        File outFile = getFrameFile(uid, normSource);
        File tmp = new File(diskDir, outFile.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos);
        } catch (Exception e) {
            return false;
        }
        if (outFile.exists()) outFile.delete();
        if (!tmp.renameTo(outFile)) return false;

        Bitmap decoded = decodeIfExists(outFile, Bitmap.Config.RGB_565);
        if (decoded != null) {
            memCache.put(normSource + ":" + uid, decoded);
        }
        return true;
    }

    /**
     * Loads channel thumbnail into ImageView respecting current imageMode:
     * - MODE_SEPEHR_PREVIEW: strictly Sepehr preview image (never captured HLS frame)
     * - MODE_TELEWEBION / MODE_SEPEHR: captured frame for that source -> Sepehr preview fallback -> network download
     */
    public void loadChannelThumbnail(final ChannelItem channel, final ImageView imageView) {
        final String uid = channel.uid;
        final String mode = this.imageMode;
        final String cacheKey = mode + ":" + uid;
        imageView.setTag(cacheKey);

        Bitmap cached = memCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            imageView.setImageBitmap(cached);
            return;
        }

        imageView.setImageDrawable(null);
        imageView.setBackgroundColor(0xFF163D5B);

        loaderPool.execute(() -> {
            Bitmap bmp = null;
            if (!MODE_SEPEHR_PREVIEW.equals(mode)) {
                bmp = decodeIfExists(getFrameFile(uid, mode), Bitmap.Config.RGB_565);
                if (bmp == null && MODE_TELEWEBION.equals(mode)) {
                    bmp = decodeIfExists(getLegacyFrameFile(uid), Bitmap.Config.RGB_565);
                }
            }
            if (bmp == null) {
                bmp = decodeIfExists(getPreviewFile(uid), Bitmap.Config.RGB_565);
            }

            if (bmp != null) {
                memCache.put(cacheKey, bmp);
                final Bitmap finalBmp = bmp;
                mainHandler.post(() -> {
                    if (cacheKey.equals(imageView.getTag())) {
                        imageView.setImageBitmap(finalBmp);
                    }
                });
                return;
            }

            String flightKey = "thumb:" + uid;
            if (!inFlight.add(flightKey)) return;
            try {
                Bitmap netBmp = downloadAndSavePreview(uid, channel.previewUrl, false);
                if (netBmp == null && channel.iconUrl != null && !channel.iconUrl.equals(channel.previewUrl)) {
                    netBmp = downloadAndSavePreview(uid, channel.iconUrl, false);
                }
                if (netBmp != null) {
                    memCache.put(cacheKey, netBmp);
                    final Bitmap finalBmp = netBmp;
                    mainHandler.post(() -> {
                        if (cacheKey.equals(imageView.getTag())) {
                            imageView.setImageBitmap(finalBmp);
                        }
                    });
                }
            } finally {
                inFlight.remove(flightKey);
            }
        });
    }

    /**
     * Loads channel logo (PNG with transparency) into the given ImageView, falling back to ic_satellite.
     */
    public void loadChannelLogo(final ChannelItem channel, final ImageView imageView) {
        if (channel == null || imageView == null) return;
        final String uid = channel.uid;
        final String logoKey = "logo:" + uid;
        imageView.setTag(logoKey);

        Bitmap cached = memCache.get(logoKey);
        if (cached != null && !cached.isRecycled()) {
            imageView.setImageBitmap(cached);
            return;
        }

        imageView.setImageResource(R.drawable.ic_satellite);

        if (channel.iconUrl == null || channel.iconUrl.trim().isEmpty()) {
            return;
        }

        loaderPool.execute(() -> {
            Bitmap bmp = decodeIfExists(getLogoFile(uid), Bitmap.Config.ARGB_8888);
            if (bmp != null) {
                memCache.put(logoKey, bmp);
                final Bitmap finalBmp = bmp;
                mainHandler.post(() -> {
                    if (logoKey.equals(imageView.getTag())) {
                        imageView.setImageBitmap(finalBmp);
                    }
                });
                return;
            }

            if (!inFlight.add(logoKey)) return;
            try {
                Bitmap netBmp = downloadAndSaveLogo(uid, channel.iconUrl);
                if (netBmp != null) {
                    memCache.put(logoKey, netBmp);
                    final Bitmap finalBmp = netBmp;
                    mainHandler.post(() -> {
                        if (logoKey.equals(imageView.getTag())) {
                            imageView.setImageBitmap(finalBmp);
                        }
                    });
                }
            } finally {
                inFlight.remove(logoKey);
            }
        });
    }

    /**
     * Force-refreshes Sepehr preview images from network for all channels.
     */
    public void refreshAllPreviews(final List<ChannelItem> channels, final PreviewRefreshListener listener) {
        previewRefreshCancelled.set(false);
        final int total = channels != null ? channels.size() : 0;
        if (total == 0) {
            if (listener != null) listener.onFinished(0, 0);
            return;
        }

        final AtomicInteger completed = new AtomicInteger(0);
        final AtomicInteger succeeded = new AtomicInteger(0);

        for (final ChannelItem ch : channels) {
            previewPool.execute(() -> {
                if (previewRefreshCancelled.get()) return;
                boolean ok = false;
                try {
                    Bitmap bmp = downloadAndSavePreview(ch.uid, ch.previewUrl, true);
                    if (bmp == null && ch.iconUrl != null && !ch.iconUrl.equals(ch.previewUrl)) {
                        bmp = downloadAndSavePreview(ch.uid, ch.iconUrl, true);
                    }
                    if (bmp != null) {
                        memCache.put(MODE_SEPEHR_PREVIEW + ":" + ch.uid, bmp);
                        // Also refresh fallback cache entries if no captured frame exists
                        if (!getFrameFile(ch.uid, MODE_TELEWEBION).exists() && !getLegacyFrameFile(ch.uid).exists()) {
                            memCache.put(MODE_TELEWEBION + ":" + ch.uid, bmp);
                        }
                        if (!getFrameFile(ch.uid, MODE_SEPEHR).exists()) {
                            memCache.put(MODE_SEPEHR + ":" + ch.uid, bmp);
                        }
                        ok = true;
                        succeeded.incrementAndGet();
                    }
                } catch (Exception ignored) {
                }
                int done = completed.incrementAndGet();
                if (!previewRefreshCancelled.get() && listener != null) {
                    listener.onProgress(ch.uid, done, total, ok);
                    if (done >= total) {
                        listener.onFinished(succeeded.get(), total);
                    }
                }
            });
        }
    }

    public void cancelPreviewRefresh() {
        previewRefreshCancelled.set(true);
    }

    private Bitmap decodeIfExists(File file, Bitmap.Config config) {
        if (file == null || !file.exists() || file.length() < 64) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = config;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap downloadAndSavePreview(String uid, String urlStr, boolean bypassHttpCache) {
        byte[] bytes = downloadBytes(urlStr, bypassHttpCache);
        if (bytes == null || bytes.length < 64) return null;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (bmp == null) return null;

        File outFile = getPreviewFile(uid);
        File tmp = new File(diskDir, outFile.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            bmp.compress(Bitmap.CompressFormat.JPEG, 84, fos);
        } catch (Exception e) {
            return bmp;
        }
        if (outFile.exists()) outFile.delete();
        tmp.renameTo(outFile);
        return bmp;
    }

    private Bitmap downloadAndSaveLogo(String uid, String urlStr) {
        byte[] bytes = downloadBytes(urlStr, false);
        if (bytes == null || bytes.length < 64) return null;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (bmp == null) return null;

        // Downscale oversized logos to keep memory footprint lean
        if (bmp.getWidth() > 160 || bmp.getHeight() > 160) {
            float scale = Math.min(160f / bmp.getWidth(), 160f / bmp.getHeight());
            int tw = Math.max(1, Math.round(bmp.getWidth() * scale));
            int th = Math.max(1, Math.round(bmp.getHeight() * scale));
            Bitmap scaled = Bitmap.createScaledBitmap(bmp, tw, th, true);
            if (scaled != bmp) {
                bmp.recycle();
                bmp = scaled;
            }
        }

        File outFile = getLogoFile(uid);
        File tmp = new File(diskDir, outFile.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        } catch (Exception e) {
            return bmp;
        }
        if (outFile.exists()) outFile.delete();
        tmp.renameTo(outFile);
        return bmp;
    }

    private byte[] downloadBytes(String urlStr, boolean bypassHttpCache) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        String current = urlStr.trim();
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 5; hop++) {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setUseCaches(!bypassHttpCache);
                if (bypassHttpCache) {
                    conn.setRequestProperty("Cache-Control", "no-cache");
                    conn.setRequestProperty("Pragma", "no-cache");
                }
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Referer", "https://sepehrtv.ir/");

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) return null;
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) return null;

                try (InputStream is = conn.getInputStream()) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
                    return baos.toByteArray();
                }
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    public void shutdown() {
        previewRefreshCancelled.set(true);
        loaderPool.shutdownNow();
        previewPool.shutdownNow();
    }
}
