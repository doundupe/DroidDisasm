package dev.droiddisasm.update;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** One published release from the project's release feed. */
public final class ReleaseInfo {

    public final String tag;
    public final String title;
    public final String notes;
    public final String pageUrl;
    public final String apkName;
    public final String apkUrl;
    public final long apkSize;

    private ReleaseInfo(String tag, String title, String notes, String pageUrl,
                        String apkName, String apkUrl, long apkSize) {
        this.tag = tag;
        this.title = title;
        this.notes = notes;
        this.pageUrl = pageUrl;
        this.apkName = apkName;
        this.apkUrl = apkUrl;
        this.apkSize = apkSize;
    }

    public static ReleaseInfo fromJson(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        String tag = root.optString("tag_name", "").trim();
        if (tag.isEmpty()) throw new IllegalArgumentException("release has no tag");

        String apkName = "";
        String apkUrl = "";
        long apkSize = 0;
        JSONArray assets = root.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String name = asset.optString("name", "");
                if (!name.toLowerCase(Locale.US).endsWith(".apk")) continue;
                apkName = name;
                apkUrl = asset.optString("browser_download_url", "");
                apkSize = asset.optLong("size", 0);
                break;
            }
        }
        return new ReleaseInfo(tag,
                root.optString("name", tag),
                root.optString("body", ""),
                root.optString("html_url", ""),
                apkName, apkUrl, apkSize);
    }

    /** Version without the leading {@code v}. */
    public String version() {
        if (tag.isEmpty()) return tag;
        char first = tag.charAt(0);
        return first == 'v' || first == 'V' ? tag.substring(1) : tag;
    }

    public boolean hasApk() {
        return !apkUrl.isEmpty();
    }

    public boolean isNewerThan(String current) {
        return compare(version(), current) > 0;
    }

    /** Dotted numeric comparison; missing or non-numeric parts count as zero. */
    static int compare(String left, String right) {
        String[] a = left.split("[^0-9]+");
        String[] b = right.split("[^0-9]+");
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            long x = numberAt(a, i);
            long y = numberAt(b, i);
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static long numberAt(String[] parts, int index) {
        if (index >= parts.length) return 0;
        String text = parts[index];
        if (text.isEmpty()) return 0;
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException error) {
            return 0;
        }
    }
}
