package ir.smartremote.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A user-defined "follow program" rule (دنبال کردن برنامه‌ها).
 *
 * A rule is matched against every EPG program of a channel: by broadcast days,
 * an optional broadcast time (or time range) and a regular expression over the
 * program name. The user can pick a channel explicitly or leave it null to
 * match the program on every channel.
 */
public class FollowedProgram {

    /** Words stripped from the program name when building the default regex. */
    public static final String[] STRIP_WORDS = {
            "مجموعه داستانی",
            "مجموعه تلویزیونی",
            "مجموعه",
            "فیلم",
            "سینمایی"
    };

    /** Persian weekday labels, index 0 = شنبه ... index 6 = جمعه. */
    public static final String[] DAY_LABELS = {
            "شنبه", "یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه"
    };

    public String id;
    public String channelUid;   // empty/null => any channel
    public String channelName;  // display only
    public String name;         // rule title
    public int daysMask;        // bit 0 = شنبه ... bit 6 = جمعه
    public int startMinutes;    // -1 = any time, otherwise minutes from Tehran midnight
    public int endMinutes;      // -1 = no upper bound (single start time)
    public String regex;        // regular expression over the program title
    public boolean notifyEnabled; // notifications are OFF by default
    public boolean dialEnabled;   // auto-dial («بگیر») at air time, OFF by default

    public FollowedProgram() {
        this.id = String.valueOf(System.currentTimeMillis());
        this.daysMask = 0x7F; // every day
        this.startMinutes = -1;
        this.endMinutes = -1;
        this.regex = "";
        this.notifyEnabled = false;
        this.dialEnabled = false;
        this.channelUid = "";
        this.channelName = "";
        this.name = "";
    }

    public boolean matchesAllChannels() {
        return channelUid == null || channelUid.isEmpty();
    }

    /**
     * Converts a Calendar.DAY_OF_WEEK value to the Persian weekday index
     * (0 = شنبه ... 6 = جمعه).
     */
    public static int persianDayIndex(int calendarDayOfWeek) {
        return calendarDayOfWeek % 7;
    }

    public static int todayPersianDayIndex() {
        Calendar cal = Calendar.getInstance(ChannelSchedule.TEHRAN_TZ);
        return persianDayIndex(cal.get(Calendar.DAY_OF_WEEK));
    }

    public boolean isDaySelected(int index) {
        return index >= 0 && index < 7 && (daysMask & (1 << index)) != 0;
    }

    public void setDaySelected(int index, boolean selected) {
        if (index < 0 || index > 6) return;
        if (selected) {
            daysMask |= (1 << index);
        } else {
            daysMask &= ~(1 << index);
        }
    }

    public boolean isEveryDay() {
        return daysMask == 0x7F;
    }

    public String describeDays() {
        if (isEveryDay()) return "هر روز";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if (isDaySelected(i)) {
                if (sb.length() > 0) sb.append("، ");
                sb.append(DAY_LABELS[i]);
            }
        }
        return sb.length() > 0 ? sb.toString() : "هیچ روزی";
    }

    public String describeTime() {
        if (startMinutes < 0) return "هر ساعت";
        if (endMinutes > startMinutes) {
            return formatMinutes(startMinutes) + " تا " + formatMinutes(endMinutes);
        }
        return "ساعت " + formatMinutes(startMinutes);
    }

    public static String formatMinutes(int minutes) {
        int m = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60);
    }

    /** Parses "H:mm" / "HH:mm" into minutes from midnight, or -1 when invalid/empty. */
    public static int parseMinutes(String raw) {
        if (raw == null) return -1;
        String value = toEnglishDigits(raw.trim());
        if (value.isEmpty()) return -1;
        String[] parts = value.split("[:.]");
        try {
            int h = Integer.parseInt(parts[0].trim());
            int m = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 0;
            if (h < 0 || h > 24 || m < 0 || m > 59) return -1;
            if (h == 24 && m > 0) return -1;
            return (h * 60 + m) % 1440;
        } catch (Exception e) {
            return -1;
        }
    }

    public static String toEnglishDigits(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : value.toCharArray()) {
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

    /** Normalises Persian/Arabic variants and removes ZWNJ + diacritics. */
    public static String normalize(String text) {
        if (text == null) return "";
        String value = text
                .replace('\u064A', '\u06CC') // ي -> ی
                .replace('\u0643', '\u06A9') // ك -> ک
                .replace('\u200C', ' ')      // ZWNJ -> space
                .replace('\u200F', ' ')
                .replace('\u200E', ' ');
        value = value.replaceAll("[\\u064B-\\u065F\\u0670]", "");
        return value.replaceAll("\\s+", " ").trim();
    }

    /**
     * Keeps only Persian letters, English letters and digits, while lower-casing
     * Latin characters.
     */
    public static String stripToLettersAndDigits(String text) {
        String normalized = normalize(text);
        StringBuilder sb = new StringBuilder();
        for (char c : normalized.toCharArray()) {
            boolean persianLetter = (c >= '\u0621' && c <= '\u063A') || (c >= '\u0641' && c <= '\u064A')
                    || c == '\u067E' || c == '\u0686' || c == '\u0698' || c == '\u06A9'
                    || c == '\u06AF' || c == '\u06CC';
            boolean englishLetter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            boolean digit = (c >= '0' && c <= '9') || (c >= '\u06F0' && c <= '\u06F9');
            if (persianLetter || englishLetter || digit) {
                sb.append(c);
            } else {
                sb.append(' ');
            }
        }
        return sb.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Builds the default regex for a program name: removes the words
     * [مجموعه داستانی، مجموعه، مجموعه تلویزیونی، فیلم، سینمایی] and every character
     * that is not a Persian/English letter or a digit, then joins the remaining
     * tokens with {@code .*} so extra decorations in the name still match.
     */
    public static String buildDefaultRegex(String programName) {
        String value = normalize(programName);
        if (value.isEmpty()) return "";
        // Longest words first so "مجموعه داستانی" is removed before "مجموعه".
        String[] words = STRIP_WORDS.clone();
        for (int i = 0; i < words.length; i++) {
            for (int j = i + 1; j < words.length; j++) {
                if (words[j].length() > words[i].length()) {
                    String tmp = words[i];
                    words[i] = words[j];
                    words[j] = tmp;
                }
            }
        }
        for (String word : words) {
            value = value.replace(normalize(word), " ");
        }
        String cleaned = stripToLettersAndDigits(value);
        if (cleaned.isEmpty()) return "";
        // Ordinary regex: the tokens only contain letters/digits, so no
        // \Q...\E quoting is needed (as requested by the user).
        String[] tokens = cleaned.split(" ");
        StringBuilder sb = new StringBuilder();
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            if (sb.length() > 0) sb.append(".*");
            sb.append(token);
        }
        return sb.toString();
    }

    /** True when the given program title matches this rule's regex. */
    public boolean matchesTitle(String title) {
        String pattern = regex != null ? regex.trim() : "";
        if (pattern.isEmpty()) {
            // No regex: fall back to a plain "contains" check of the rule name.
            String needle = stripToLettersAndDigits(name);
            if (needle.isEmpty()) return false;
            return stripToLettersAndDigits(title).contains(needle);
        }
        try {
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(normalize(title))
                    .find();
        } catch (Exception e) {
            String needle = stripToLettersAndDigits(pattern);
            return !needle.isEmpty() && stripToLettersAndDigits(title).contains(needle);
        }
    }

    /** Validates the regex, returns an error message or null when it compiles. */
    public String validateRegex() {
        String pattern = regex != null ? regex.trim() : "";
        if (pattern.isEmpty()) return null;
        try {
            Pattern.compile(pattern);
            return null;
        } catch (Exception e) {
            return "عبارت منظم نامعتبر است";
        }
    }

    /** True when the program starts on a selected weekday and inside the time window. */
    public boolean matchesTime(EpgProgram program) {
        if (program == null) return false;
        Calendar cal = Calendar.getInstance(ChannelSchedule.TEHRAN_TZ);
        cal.setTimeInMillis(program.startMs);
        int dayIndex = persianDayIndex(cal.get(Calendar.DAY_OF_WEEK));
        if (!isDaySelected(dayIndex)) return false;
        if (startMinutes < 0) return true;
        int programMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (endMinutes > startMinutes) {
            return programMinutes >= startMinutes && programMinutes <= endMinutes;
        }
        if (endMinutes >= 0 && endMinutes < startMinutes) {
            // Range crossing midnight.
            return programMinutes >= startMinutes || programMinutes <= endMinutes;
        }
        return programMinutes == startMinutes;
    }

    /** Full match: channel + day + time + name regex. */
    public boolean matches(String uid, EpgProgram program) {
        if (program == null) return false;
        if (!matchesAllChannels() && channelUid != null && !channelUid.equals(uid)) return false;
        return matchesTime(program) && matchesTitle(program.title);
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("channelUid", channelUid != null ? channelUid : "");
            obj.put("channelName", channelName != null ? channelName : "");
            obj.put("name", name != null ? name : "");
            obj.put("daysMask", daysMask);
            obj.put("startMinutes", startMinutes);
            obj.put("endMinutes", endMinutes);
            obj.put("regex", regex != null ? regex : "");
            obj.put("notifyEnabled", notifyEnabled);
            obj.put("dialEnabled", dialEnabled);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static FollowedProgram fromJson(JSONObject obj) {
        if (obj == null) return null;
        FollowedProgram rule = new FollowedProgram();
        rule.id = obj.optString("id", rule.id);
        rule.channelUid = obj.optString("channelUid", "");
        rule.channelName = obj.optString("channelName", "");
        rule.name = obj.optString("name", "");
        rule.daysMask = obj.optInt("daysMask", 0x7F);
        rule.startMinutes = obj.optInt("startMinutes", -1);
        rule.endMinutes = obj.optInt("endMinutes", -1);
        rule.regex = obj.optString("regex", "");
        rule.notifyEnabled = obj.optBoolean("notifyEnabled", false);
        rule.dialEnabled = obj.optBoolean("dialEnabled", false);
        return rule;
    }

    public static JSONArray listToJson(List<FollowedProgram> list) {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (FollowedProgram rule : list) {
            if (rule != null) arr.put(rule.toJson());
        }
        return arr;
    }

    public static List<FollowedProgram> listFromJson(JSONArray arr) {
        List<FollowedProgram> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            FollowedProgram rule = fromJson(arr.optJSONObject(i));
            if (rule != null) out.add(rule);
        }
        return out;
    }
}
