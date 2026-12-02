package ir.smartremote.app;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sepehr TV API client with verified OAuth 1.0 HMAC-SHA1 request signing.
 */
public class SepehrApiClient {
    private static final String TAG = "SepehrApiClient";

    private static final String CONSUMER_KEY = "QKORpgyu9mpw3MZUUwu8Mm4qxYMsXq3L";
    private static final String CONSUMER_SECRET = "jtroj3hkyjlU06j7MtJimJ1I3PTTpx39";

    private static final String SESSION_URL = "https://sepehrtv.ir/api/auth/session";
    private static final String CHANNELS_BASE_URL = "https://sepehrapi.sepehrtv.ir/beta/v0/channels/2";
    private static final String EPG_BASE_URL = "https://sepehrapi.sepehrtv.ir/beta/v0/epg/tvprogram";
    private static final String CACHE_FILE = "sepehr_channels_cache.json";

    private static final String NONCE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long WARMUP_TTL_MS = 10 * 60 * 1000L;

    private final Context context;
    private volatile long lastWarmupAtMs = 0L;

    public SepehrApiClient(Context context) {
        this.context = context.getApplicationContext();
        if (CookieHandler.getDefault() == null) {
            CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        }
    }

    public String fetchChannelsJson() throws Exception {
        warmupSessionIfNeeded(true);

        Map<String, String> query = new TreeMap<>();
        query.put("page", "1");
        query.put("page_size", "100");

        String fullUrl = CHANNELS_BASE_URL + "?page=1&page_size=100";
        String body = executeSignedGet(CHANNELS_BASE_URL, fullUrl, query);
        saveCachedChannelsJson(body);
        return body;
    }

    public String fetchChannelEpgJson(int channelId, String tehranDate) throws Exception {
        if (channelId <= 0) {
            throw new IllegalArgumentException("Invalid Sepehr channelId: " + channelId);
        }
        warmupSessionIfNeeded(false);

        Map<String, String> query = new TreeMap<>();
        query.put("channel_id", String.valueOf(channelId));
        query.put("date", tehranDate);
        query.put("include_media_resources", "false");
        query.put("include_details", "true");

        String fullUrl = EPG_BASE_URL
                + "?channel_id=" + channelId
                + "&date=" + percentEncode(tehranDate)
                + "&include_media_resources=false"
                + "&include_details=true";
        return executeSignedGet(EPG_BASE_URL, fullUrl, query);
    }

    private String executeSignedGet(String baseUrl, String fullUrl, Map<String, String> query) throws Exception {
        String authHeader = buildOAuthHeader("GET", baseUrl, query);

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(fullUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "okhttp/4.9.0");
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "fa-IR");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Origin", "https://sepehrtv.ir");
            conn.setRequestProperty("Referer", "https://sepehrtv.ir/");
            conn.setRequestProperty("Authorization", authHeader);

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (stream == null) {
                throw new RuntimeException("HTTP " + code);
            }
            String encoding = conn.getContentEncoding();
            if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
                stream = new GZIPInputStream(stream);
            }
            String body = readAllUtf8(stream);
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code + ": " + body.substring(0, Math.min(180, body.length())));
            }
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private synchronized void warmupSessionIfNeeded(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - lastWarmupAtMs) < WARMUP_TTL_MS) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(SESSION_URL).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 12; Mobile; rv:161.0) Gecko/161.0 Firefox/161.0");
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Language", "fa-IR");
            conn.setRequestProperty("Referer", "https://sepehrtv.ir/live");
            conn.getResponseCode();
            lastWarmupAtMs = System.currentTimeMillis();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public String getCachedOrSeedChannelsJson() {
        File f = new File(context.getFilesDir(), CACHE_FILE);
        if (f.exists() && f.length() > 10) {
            try (InputStream is = new FileInputStream(f)) {
                return readAllUtf8(is);
            } catch (Exception ignored) {
            }
        }
        try (InputStream is = context.getAssets().open("default_channels.json")) {
            return readAllUtf8(is);
        } catch (Exception e) {
            return "{\"list\":[]}";
        }
    }

    private void saveCachedChannelsJson(String json) {
        try (FileOutputStream fos = new FileOutputStream(new File(context.getFilesDir(), CACHE_FILE))) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "Failed to cache channels", e);
        }
    }

    public static List<ChannelItem> parseChannels(String rawJson, Map<String, String> savedCodes, boolean overwriteCodesFromApi) {
        List<ChannelItem> result = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray list = root.optJSONArray("list");
            if (list == null) return result;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String uid = item.optString("uid", "").trim();
                if (uid.isEmpty()) continue;

                int id = item.optInt("id", 0);
                String name = item.optString("name", uid);
                String defaultNum = item.has("number") && !item.isNull("number")
                        ? String.valueOf(item.optInt("number")) : "";

                String code;
                if (overwriteCodesFromApi) {
                    code = defaultNum;
                } else if (savedCodes != null && savedCodes.containsKey(uid)) {
                    code = savedCodes.get(uid);
                } else {
                    code = defaultNum;
                }

                String program = "پخش زنده";
                JSONObject curProg = item.optJSONObject("currentProgram");
                if (curProg != null) {
                    String title = curProg.optString("title", "").trim();
                    if (!title.isEmpty()) program = title;
                }

                String streamSrc = "";
                JSONArray streams = item.optJSONArray("streams");
                if (streams != null && streams.length() > 0) {
                    JSONObject s0 = streams.optJSONObject(0);
                    if (s0 != null) streamSrc = s0.optString("src", "");
                }

                String icon = item.optString("icon", item.optString("poster", ""));
                String preview = item.optString("preview", "");
                if (preview.isEmpty() || "null".equals(preview)) {
                    preview = item.optString("cover", "");
                }
                if (preview.isEmpty() || "null".equals(preview)) {
                    preview = icon;
                }

                result.add(new ChannelItem(id, uid, name, defaultNum, program, code, icon, preview, streamSrc));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse channels JSON", e);
        }
        return result;
    }

    private static class RawSepehrProgram {
        final String title;
        final String description;
        final long startMs;
        final long endMs;
        final int durationMin;
        final int durationSec;

        RawSepehrProgram(String title, String description, long startMs, long endMs, int durationMin, int durationSec) {
            this.title = title;
            this.description = description;
            this.startMs = startMs;
            this.endMs = endMs;
            this.durationMin = durationMin;
            this.durationSec = durationSec;
        }
    }

    public static List<EpgProgram> parseChannelEpg(String rawJson) {
        List<RawSepehrProgram> rawList = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray list = root.optJSONArray("list");
            if (list == null) list = root.optJSONArray("data");
            if (list == null) list = root.optJSONArray("programs");
            if (list == null) return Collections.emptyList();

            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;

                String title = cleanJsonString(item.optString("title", ""));
                if (title.isEmpty()) title = cleanJsonString(item.optString("name", ""));
                if (title.isEmpty()) continue;

                String desc = cleanJsonString(item.optString("descSummary", ""));
                if (desc.isEmpty()) desc = cleanJsonString(item.optString("description", ""));
                if (desc.isEmpty()) desc = cleanJsonString(item.optString("desc", ""));
                if (desc.isEmpty()) desc = cleanJsonString(item.optString("summary", ""));

                long startMs = parseEpochMs(item, "start");
                if (startMs <= 0L) startMs = parseEpochMs(item, "startTime");
                if (startMs <= 0L) continue;

                long endMs = parseEpochMs(item, "end");
                if (endMs <= 0L) endMs = parseEpochMs(item, "stop");
                if (endMs <= 0L) endMs = parseEpochMs(item, "endTime");

                int durMin = item.isNull("duration") ? -1 : item.optInt("duration", -1);
                int durSec = item.isNull("durationSeconds") ? -1 : item.optInt("durationSeconds", -1);

                rawList.add(new RawSepehrProgram(title, desc, startMs, endMs, durMin, durSec));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse Sepehr EPG JSON", e);
            return Collections.emptyList();
        }

        Collections.sort(rawList, new Comparator<RawSepehrProgram>() {
            @Override
            public int compare(RawSepehrProgram a, RawSepehrProgram b) {
                return Long.compare(a.startMs, b.startMs);
            }
        });

        List<EpgProgram> result = new ArrayList<>(rawList.size());
        for (int i = 0; i < rawList.size(); i++) {
            RawSepehrProgram cur = rawList.get(i);
            long endMs = cur.endMs;
            int durSec;

            if (endMs > cur.startMs) {
                durSec = (int) Math.max(1L, (endMs - cur.startMs) / 1000L);
            } else if (cur.durationSec > 0) {
                durSec = cur.durationSec;
                endMs = cur.startMs + durSec * 1000L;
            } else if (cur.durationMin > 0) {
                durSec = cur.durationMin * 60;
                endMs = cur.startMs + durSec * 1000L;
            } else {
                // Missing/zero duration (e.g., short interlude): derive from next program start
                long nextStart = -1L;
                for (int j = i + 1; j < rawList.size(); j++) {
                    if (rawList.get(j).startMs > cur.startMs) {
                        nextStart = rawList.get(j).startMs;
                        break;
                    }
                }
                if (nextStart > cur.startMs) {
                    long gap = Math.min(nextStart - cur.startMs, 30 * 60_000L);
                    endMs = cur.startMs + Math.max(1000L, gap);
                } else {
                    endMs = cur.startMs + 5 * 60_000L;
                }
                durSec = (int) Math.max(1L, (endMs - cur.startMs) / 1000L);
            }

            result.add(new EpgProgram(cur.title, cur.description, cur.startMs, endMs, durSec));
        }
        return result;
    }

    private static String cleanJsonString(String s) {
        if (s == null) return "";
        String t = s.trim();
        return "null".equalsIgnoreCase(t) ? "" : t;
    }

    private static long parseEpochMs(JSONObject obj, String key) {
        if (!obj.has(key) || obj.isNull(key)) return -1L;
        Object raw = obj.opt(key);
        if (raw instanceof Number) {
            long v = ((Number) raw).longValue();
            if (v > 1_000_000_000_000L) return v;
            if (v > 1_000_000_000L) return v * 1000L;
            return -1L;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return -1L;
        try {
            long v = Long.parseLong(s);
            if (v > 1_000_000_000_000L) return v;
            if (v > 1_000_000_000L) return v * 1000L;
        } catch (NumberFormatException ignored) {
        }
        // Fallback ISO-8601 attempts (API 21+ compatible, avoiding Java 7 'X' pattern)
        String normalizedTz = s.replaceAll("([+-]\\d{2}):(\\d{2})$", "$1$2");
        String[] patterns = new String[]{
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd HH:mm:ss"
        };
        for (String pat : patterns) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(pat, Locale.US);
                if (pat.endsWith("'Z'")) {
                    sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
                } else {
                    sdf.setTimeZone(ChannelSchedule.TEHRAN_TZ);
                }
                Date d = sdf.parse(normalizedTz);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {
            }
        }
        return -1L;
    }

    public static String buildOAuthHeader(String method, String baseUrl, Map<String, String> queryParams) throws Exception {
        Map<String, String> oauth = new TreeMap<>();
        oauth.put("oauth_consumer_key", CONSUMER_KEY);
        oauth.put("oauth_nonce", randomNonce(32));
        oauth.put("oauth_signature_method", "HMAC-SHA1");
        oauth.put("oauth_timestamp", String.valueOf(System.currentTimeMillis() / 1000L));
        oauth.put("oauth_token", "");
        oauth.put("oauth_version", "1.0");

        TreeMap<String, String> allParams = new TreeMap<>();
        if (queryParams != null) allParams.putAll(queryParams);
        allParams.putAll(oauth);

        StringBuilder paramBuilder = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> entry : allParams.entrySet()) {
            if (!first) paramBuilder.append('&');
            first = false;
            paramBuilder.append(percentEncode(entry.getKey()))
                    .append('=')
                    .append(percentEncode(entry.getValue()));
        }

        String baseString = method.toUpperCase(Locale.US)
                + "&" + percentEncode(baseUrl)
                + "&" + percentEncode(paramBuilder.toString());

        String signingKey = percentEncode(CONSUMER_SECRET) + "&";
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(signingKey.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        String signature = Base64.encodeToString(mac.doFinal(baseString.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        oauth.put("oauth_signature", signature);

        StringBuilder header = new StringBuilder("OAuth ");
        boolean hFirst = true;
        for (Map.Entry<String, String> entry : oauth.entrySet()) {
            if (!hFirst) header.append(", ");
            hFirst = false;
            header.append(percentEncode(entry.getKey()))
                    .append("=\"")
                    .append(percentEncode(entry.getValue()))
                    .append("\"");
        }
        return header.toString();
    }

    public static String percentEncode(String s) {
        if (s == null) return "";
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((c >> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return sb.toString();
    }

    private static String randomNonce(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(NONCE_CHARS.charAt(RANDOM.nextInt(NONCE_CHARS.length())));
        }
        return sb.toString();
    }

    private static String readAllUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }
}
