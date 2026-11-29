package ir.smartremote.app;

import android.util.Log;

import androidx.core.text.HtmlCompat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Fetches and parses daily TV broadcast schedules from https://iribtv.ir/conductor?ch=...
 */
public class IribConductorClient {
    private static final String TAG = "IribConductorClient";
    private static final String BASE_URL = "https://iribtv.ir/conductor?ch=";
    private static final String UA = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    // Sepehr UID -> iribtv.ir/conductor ?ch= ID(s)
    private static final Map<String, List<String>> CHANNEL_MAP = new HashMap<>();
    static {
        CHANNEL_MAP.put("tv1", Collections.singletonList("tv1"));
        CHANNEL_MAP.put("tv2", Collections.singletonList("tv2"));
        CHANNEL_MAP.put("tv3", Collections.singletonList("tv3"));
        CHANNEL_MAP.put("tv4", Collections.singletonList("tv4"));
        CHANNEL_MAP.put("tv5", Collections.singletonList("tv5"));
        CHANNEL_MAP.put("amouzesh", Collections.singletonList("tv7"));
        CHANNEL_MAP.put("quran", Collections.singletonList("qurantv"));
        CHANNEL_MAP.put("namayesh", Collections.singletonList("namayeshtv"));
        CHANNEL_MAP.put("nasim", Collections.singletonList("tvnasim"));
        CHANNEL_MAP.put("salamat", Collections.singletonList("salamattv"));
        CHANNEL_MAP.put("tamasha", Collections.singletonList("tamashatv"));
        CHANNEL_MAP.put("mostanad", Collections.singletonList("doctv"));
        CHANNEL_MAP.put("varzesh", Collections.singletonList("varzeshtv"));
        CHANNEL_MAP.put("pouya", Arrays.asList("pooyatv", "nahaltv"));
        CHANNEL_MAP.put("omid", Collections.singletonList("omidtv"));
    }

    // Channels explicitly not available in https://iribtv.ir/conductor
    private static final Set<String> UNAVAILABLE_UIDS = new HashSet<>(Arrays.asList(
            "irinn", "ofogh", "uhd", "ifilmfa", "irinn2"
    ));

    private static final Pattern TR_PATTERN = Pattern.compile("<tr\\b[^>]*>(.*?)</tr>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TD_PATTERN = Pattern.compile("<td\\b[^>]*>(.*?)</td>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern STRONG_PATTERN = Pattern.compile("<(?:strong|b)\\b[^>]*>(.*?)</(?:strong|b)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern LINK_TITLE_PATTERN = Pattern.compile("<a\\b[^>]*\\btitle\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern START_TIME_PATTERN = Pattern.compile("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");
    private static final Pattern DURATION_HMS_PATTERN = Pattern.compile("(\\d{1,2}):(\\d{2}):(\\d{2})");
    private static final Pattern DURATION_MS_PATTERN = Pattern.compile("(\\d{1,2}):(\\d{2})");
    private static final Pattern TAG_PATTERN = Pattern.compile("<[^>]+>");

    public static boolean isSupported(String sepehrUid) {
        if (sepehrUid == null) return false;
        if (UNAVAILABLE_UIDS.contains(sepehrUid)) return false;
        return CHANNEL_MAP.containsKey(sepehrUid);
    }

    public static List<String> getIribIds(String sepehrUid) {
        if (!isSupported(sepehrUid)) return Collections.emptyList();
        List<String> ids = CHANNEL_MAP.get(sepehrUid);
        return ids != null ? ids : Collections.emptyList();
    }

    public List<EpgProgram> fetchChannelSchedule(String sepehrUid, String tehranDate) throws IOException {
        List<String> iribIds = getIribIds(sepehrUid);
        if (iribIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<EpgProgram> merged = new ArrayList<>();
        IOException lastError = null;
        boolean anySuccess = false;

        for (String iribId : iribIds) {
            try {
                String html = fetchHtml(BASE_URL + iribId);
                List<EpgProgram> parsed = parseConductorHtml(html, tehranDate);
                merged.addAll(parsed);
                anySuccess = true;
            } catch (IOException e) {
                lastError = e;
                Log.w(TAG, "Failed fetching iribtv conductor for " + iribId + ": " + e.getMessage());
            }
        }

        if (!anySuccess && lastError != null) {
            throw lastError;
        }

        if (merged.size() > 1) {
            Collections.sort(merged, new Comparator<EpgProgram>() {
                @Override
                public int compare(EpgProgram a, EpgProgram b) {
                    return Long.compare(a.startMs, b.startMs);
                }
            });
            // Deduplicate if same startMs and title
            List<EpgProgram> deduped = new ArrayList<>(merged.size());
            for (EpgProgram p : merged) {
                if (!deduped.isEmpty()) {
                    EpgProgram prev = deduped.get(deduped.size() - 1);
                    if (prev.startMs == p.startMs && prev.title.equals(p.title)) {
                        continue;
                    }
                }
                deduped.add(p);
            }
            return deduped;
        }
        return merged;
    }

    private String fetchHtml(String initialUrl) throws IOException {
        String current = initialUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 5; hop++) {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                conn.setRequestProperty("Accept-Language", "fa-IR,fa;q=0.9,en;q=0.7");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("Referer", "https://iribtv.ir/");

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                InputStream is = conn.getInputStream();
                String enc = conn.getContentEncoding();
                if (enc != null && enc.toLowerCase(Locale.US).contains("gzip")) {
                    is = new GZIPInputStream(is);
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) {
                    baos.write(buf, 0, n);
                }
                return new String(baos.toByteArray(), StandardCharsets.UTF_8);
            }
            throw new IOException("Too many redirects");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static List<EpgProgram> parseConductorHtml(String html, String tehranDate) {
        List<EpgProgram> result = new ArrayList<>();
        if (html == null || html.isEmpty()) return result;

        int baseYear;
        int baseMonth;
        int baseDay;
        try {
            String[] parts = tehranDate.split("-");
            baseYear = Integer.parseInt(parts[0]);
            baseMonth = Integer.parseInt(parts[1]) - 1;
            baseDay = Integer.parseInt(parts[2]);
        } catch (Exception e) {
            Calendar nowCal = Calendar.getInstance(ChannelSchedule.TEHRAN_TZ);
            baseYear = nowCal.get(Calendar.YEAR);
            baseMonth = nowCal.get(Calendar.MONTH);
            baseDay = nowCal.get(Calendar.DAY_OF_MONTH);
        }

        int prevHour = -1;
        long prevEndMs = -1L;
        int parsedRows = 0;
        boolean rolledPastMidnight = false;

        Matcher trMatcher = TR_PATTERN.matcher(html);
        while (trMatcher.find()) {
            String trHtml = trMatcher.group(1);
            List<String> cells = new ArrayList<>(4);
            Matcher tdMatcher = TD_PATTERN.matcher(trHtml);
            while (tdMatcher.find()) {
                cells.add(tdMatcher.group(1));
            }
            if (cells.size() < 3) continue;

            String timeText = normalizeDigits(stripHtmlToSingleLine(cells.get(0)));
            Matcher tm = START_TIME_PATTERN.matcher(timeText);
            if (!tm.find()) continue;

            int hour = safeParseInt(tm.group(1), -1);
            int minute = safeParseInt(tm.group(2), -1);
            int second = tm.group(3) != null ? safeParseInt(tm.group(3), 0) : 0;
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
                continue;
            }

            String durText = normalizeDigits(stripHtmlToSingleLine(cells.get(2)));
            int durSeconds = parseDurationSeconds(durText);

            String cell1 = cells.get(1);
            String title = extractTitle(cell1);
            if (title.isEmpty()) continue;
            String description = extractDescription(cell1);

            Calendar cal = Calendar.getInstance(ChannelSchedule.TEHRAN_TZ);
            cal.set(Calendar.YEAR, baseYear);
            cal.set(Calendar.MONTH, baseMonth);
            cal.set(Calendar.DAY_OF_MONTH, baseDay);
            cal.set(Calendar.HOUR_OF_DAY, hour);
            cal.set(Calendar.MINUTE, minute);
            cal.set(Calendar.SECOND, second);
            cal.set(Calendar.MILLISECOND, 0);

            if (parsedRows > 0 && hour < 4 && prevHour >= 20) {
                rolledPastMidnight = true;
            }
            if (rolledPastMidnight) {
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }

            long startMs = cal.getTimeInMillis();
            // iribtv.ir displays start time truncated to HH:mm; chain sub-minute items accurately
            if (prevEndMs > startMs && (prevEndMs - startMs) < 60_000L) {
                startMs = prevEndMs;
            }

            int effectiveDur = durSeconds > 0 ? durSeconds : 60;
            long endMs = startMs + effectiveDur * 1000L;

            result.add(new EpgProgram(title, description, startMs, endMs, effectiveDur));
            prevHour = hour;
            prevEndMs = endMs;
            parsedRows++;
        }

        return result;
    }

    private static int parseDurationSeconds(String text) {
        if (text == null || text.isEmpty()) return 0;
        Matcher hms = DURATION_HMS_PATTERN.matcher(text);
        if (hms.find()) {
            int h = safeParseInt(hms.group(1), 0);
            int m = safeParseInt(hms.group(2), 0);
            int s = safeParseInt(hms.group(3), 0);
            return h * 3600 + m * 60 + s;
        }
        Matcher ms = DURATION_MS_PATTERN.matcher(text);
        if (ms.find()) {
            int m = safeParseInt(ms.group(1), 0);
            int s = safeParseInt(ms.group(2), 0);
            return m * 60 + s;
        }
        return 0;
    }

    private static String extractTitle(String cellHtml) {
        if (cellHtml == null) return "";
        Matcher strong = STRONG_PATTERN.matcher(cellHtml);
        if (strong.find()) {
            String t = stripHtmlToSingleLine(strong.group(1));
            if (!t.isEmpty()) return t;
        }
        Matcher linkTitle = LINK_TITLE_PATTERN.matcher(cellHtml);
        if (linkTitle.find()) {
            String t = decodeHtml(linkTitle.group(1)).trim();
            if (!t.isEmpty()) return t;
        }
        String plain = stripHtmlToMultiLine(cellHtml);
        int nl = plain.indexOf('\n');
        return (nl >= 0 ? plain.substring(0, nl) : plain).trim();
    }

    private static String extractDescription(String cellHtml) {
        if (cellHtml == null) return "";
        Matcher strong = STRONG_PATTERN.matcher(cellHtml);
        String withoutTitle = strong.find() ? strong.replaceFirst("") : cellHtml;
        String text = stripHtmlToMultiLine(withoutTitle);
        return cleanDescription(text);
    }

    private static String cleanDescription(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String[] lines = raw.split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.replace('\u00A0', ' ').trim();
            if (trimmed.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(trimmed);
        }
        return sb.toString();
    }

    private static String stripHtmlToSingleLine(String html) {
        if (html == null) return "";
        String noTags = TAG_PATTERN.matcher(html).replaceAll(" ");
        return decodeHtml(noTags).replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String stripHtmlToMultiLine(String html) {
        if (html == null) return "";
        String withBreaks = html
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(?:p|div|li)>", "\n");
        String noTags = TAG_PATTERN.matcher(withBreaks).replaceAll("");
        return decodeHtml(noTags);
    }

    private static String decodeHtml(String text) {
        if (text == null || text.isEmpty()) return "";
        // Preserve newlines while decoding entities via HtmlCompat
        String withBr = text.replace("\n", "<br/>");
        return HtmlCompat.fromHtml(withBr, HtmlCompat.FROM_HTML_MODE_LEGACY).toString();
    }

    private static String normalizeDigits(String input) {
        if (input == null) return "";
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '\u06F0' && c <= '\u06F9') {
                sb.append((char) ('0' + (c - '\u06F0')));
            } else if (c >= '\u0660' && c <= '\u0669') {
                sb.append((char) ('0' + (c - '\u0660')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int safeParseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
