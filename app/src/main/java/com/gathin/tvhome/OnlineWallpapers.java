package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bing's "picture of the day", kept apart from the pictures that ship with the launcher: the downloads live in
 * {@code wallpapers-online/}, so the wallpaper picker can offer them as their own choice and the default
 * rotation never mixes them in.
 *
 * <p>Switched on from config.json in the launcher's external files folder:
 * <pre>
 *   "online_wallpapers": "bing",        // any other value, or no key: nothing is fetched
 *   "online_wallpapers_keep": 8,        // how many pictures to keep on the TV (1..30)
 *   "online_wallpapers_hour": 6         // local hour from which the daily fetch may run (0..23)
 * </pre>
 *
 * The fetch runs once per calendar day, at the first moment the launcher is awake at or after that hour: a TV
 * that was off at 06:00 catches up the next time it is switched on, because the check compares the date of the
 * last successful fetch with today's, not a timer. Every fetch deletes the downloads beyond
 * {@code online_wallpapers_keep}, oldest first, so the cache cannot grow without a bound.
 */
final class OnlineWallpapers {
    private static final String TAG = "TvHome.OnlineWallpapers";
    /** The picker's special choice: rotate through the downloaded pictures only. */
    static final String CHOICE = "bing";
    static final String DIR_NAME = "wallpapers-online";
    private static final String PREFS = "online_wallpapers";
    private static final String LAST_DATE = "last_fetch_date";
    private static final int DEFAULT_KEEP = 8;
    private static final int DEFAULT_HOUR = 6;
    private static final String FEED =
            "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=ru-RU";
    private static final int TIMEOUT_MS = 8_000;
    /** One fetch at a time: the minute tick and a start can both ask for one. */
    private static final AtomicBoolean FETCHING = new AtomicBoolean(false);

    private OnlineWallpapers() {
    }

    /** Where the downloaded pictures live; the launcher creates it, so it can list it on Android 11 and later. */
    static File dir(Context context) {
        File root = context.getExternalFilesDir(null);
        return root == null ? null : new File(root, DIR_NAME);
    }

    /** The downloaded pictures, newest first; empty when the feature is off or nothing was fetched yet. */
    static List<File> images(Context context) {
        return downloaded(dir(context));
    }

    /** True when config.json names a picture source the launcher knows. */
    static boolean enabled(Context context) {
        return "bing".equalsIgnoreCase(source(context));
    }

    /** The configured source ("bing"), or empty. */
    static String source(Context context) {
        JSONObject config = readConfig(context);
        return config == null ? "" : config.optString("online_wallpapers", "");
    }

    static int keep(Context context) {
        JSONObject config = readConfig(context);
        return config == null ? DEFAULT_KEEP : Math.max(1, Math.min(30, config.optInt("online_wallpapers_keep", DEFAULT_KEEP)));
    }

    static int hour(Context context) {
        JSONObject config = readConfig(context);
        return config == null ? DEFAULT_HOUR : Math.max(0, Math.min(23, config.optInt("online_wallpapers_hour", DEFAULT_HOUR)));
    }

    /**
     * Fetches when a new day has started since the last success and the clock has reached the configured hour.
     * Called on every Home start and from the minute tick, so a TV that was off at that hour catches up as soon
     * as it is switched on (and the check reaches that hour, or later in the day).
     */
    static void refreshIfDue(Activity activity) {
        if (!enabled(activity)) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        LocalDate today = LocalDate.now();
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String last = prefs.getString(LAST_DATE, "");
        if (today.format(DateTimeFormatter.ISO_LOCAL_DATE).equals(last)) return;
        if (java.time.LocalTime.now().getHour() < hour(activity)) return;
        if (!FETCHING.compareAndSet(false, true)) return;
        Thread thread = new Thread(() -> {
            boolean ok = false;
            int added = 0;
            try {
                added = refresh(activity);
                ok = true;
            } catch (Throwable e) {
                Log.w(TAG, "fetch failed: " + e);
            } finally {
                FETCHING.set(false);
            }
            if (ok) {
                prefs.edit().putString(LAST_DATE, today.format(DateTimeFormatter.ISO_LOCAL_DATE)).apply();
                if (added > 0 && !activity.isFinishing() && !activity.isDestroyed()) {
                    final int count = added;
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        Toast.makeText(activity,
                                activity.getString(R.string.online_wallpapers_added, count),
                                Toast.LENGTH_SHORT).show();
                        activity.recreate();
                    });
                }
            }
        }, "online-wallpapers");
        thread.setDaemon(true);
        thread.start();
    }

    /** Downloads whatever is missing; returns how many pictures were added. */
    private static int refresh(Context context) throws Exception {
        File dir = dir(context);
        if (dir == null) return 0;
        if (!dir.isDirectory() && !dir.mkdirs()) return 0;
        int keep = keep(context);

        String feed = readText(FEED);
        JSONArray images = new JSONObject(feed).optJSONArray("images");
        if (images == null) return 0;

        int added = 0;
        for (int i = 0; i < images.length(); i++) {
            JSONObject item = images.optJSONObject(i);
            if (item == null) continue;
            String url = item.optString("url", "");
            if (url.isEmpty()) continue;
            File target = new File(dir, "bing-" + safeName(url) + ".jpg");
            if (target.isFile() && target.length() > 0) continue;
            if (download("https://www.bing.com" + url, target)) added++;
        }
        // Newest first by time; everything past the allowed number is deleted, so the cache stays bounded.
        List<File> all = downloaded(dir);
        int removed = 0;
        for (int i = keep; i < all.size(); i++) {
            if (all.get(i).delete()) removed++;
            else Log.w(TAG, "cannot delete " + all.get(i).getName());
        }
        Log.i(TAG, "added " + added + ", kept " + Math.min(keep, all.size()) + ", removed " + removed);
        return added;
    }

    /** The downloaded pictures in the folder, newest first. */
    private static List<File> downloaded(File dir) {
        File[] entries = dir == null ? null : dir.listFiles((d, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".jpg") && !name.startsWith("."));
        List<File> result = entries == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(entries));
        result.sort(Comparator.comparingLong(File::lastModified).reversed());
        return result;
    }

    /** A stable file name out of Bing's picture id, e.g. OHR.NorwayRunde_ROW1_1920x1080 -> OHR.NorwayRunde_ROW1. */
    private static String safeName(String url) {
        String id = url;
        int at = id.indexOf("id=");
        if (at >= 0) id = id.substring(at + 3);
        int amp = id.indexOf('&');
        if (amp >= 0) id = id.substring(0, amp);
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpeg")) id = id.substring(0, id.length() - 5);
        else if (lower.endsWith(".jpg")) id = id.substring(0, id.length() - 4);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < id.length() && out.length() < 80; i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            out.append(ok ? c : '-');
        }
        return out.length() == 0 ? String.valueOf(url.hashCode()) : out.toString();
    }

    private static boolean download(String address, File target) {
        InputStream in = null;
        FileOutputStream out = null;
        File temp = new File(target.getParentFile(), target.getName() + ".part");
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) CleanHome");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return false;
            in = connection.getInputStream();
            out = new FileOutputStream(temp);
            byte[] buffer = new byte[8192];
            int total = 0, n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                total += n;
                if (total > 6 * 1024 * 1024) break;
            }
            out.flush();
            out.close();
            out = null;
            if (total < 20 * 1024 || !looksLikeJpeg(temp)) {
                temp.delete();
                return false;
            }
            if (target.exists() && !target.delete()) return false;
            return temp.renameTo(target);
        } catch (Throwable e) {
            Log.w(TAG, "download failed: " + e);
            temp.delete();
            return false;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    private static boolean looksLikeJpeg(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            int first = in.read(), second = in.read();
            return first == 0xFF && second == 0xD8;
        } catch (Exception e) {
            return false;
        }
    }

    private static JSONObject readConfig(Context context) {
        File root = context.getExternalFilesDir(null);
        if (root == null) return null;
        File file = new File(root, Config.FILE_NAME);
        try {
            return file.isFile() ? new JSONObject(readText(file.getAbsolutePath())) : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static String readText(String address) throws Exception {
        HttpURLConnection connection = address.startsWith("http")
                ? (HttpURLConnection) new URL(address).openConnection() : null;
        InputStream in;
        if (connection != null) {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) CleanHome");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + connection.getResponseCode());
            }
            in = connection.getInputStream();
        } else {
            in = new java.io.FileInputStream(address);
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return buffer.toString(StandardCharsets.UTF_8.name());
        } finally {
            closeQuietly(in);
        }
    }

    private static void closeQuietly(java.io.Closeable stream) {
        if (stream == null) return;
        try {
            stream.close();
        } catch (Exception ignored) {
        }
    }
}
