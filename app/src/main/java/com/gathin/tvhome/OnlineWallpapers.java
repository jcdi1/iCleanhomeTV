package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bing's "picture of the day" for several markets, kept apart from the pictures that ship with the launcher: the
 * downloads live in {@code wallpapers-online/}, so the wallpaper picker can offer them as their own choice and the
 * default rotation never mixes them in.
 *
 * <p>Switched on from config.json in the launcher's external files folder:
 * <pre>
 *   "online_wallpapers": "bing",          // any other value, or no key: nothing is fetched
 *   "online_wallpapers_keep": 24,         // how many pictures to keep on the TV (1..60)
 *   "online_wallpapers_every_hours": 3,   // how often to look for new ones (1..24)
 *   "online_wallpapers_markets": "ru-RU,en-US,de-DE,fr-FR,ja-JP,zh-CN,it-IT,en-GB"
 * </pre>
 *
 * <p>A TV set does not boot every day: it goes to standby and comes back with the same process, so a once-a-day
 * fetch tied to a wall-clock hour (06:00 was the old rule) never ran in a home where nobody switches the TV on
 * early. The fetch is therefore driven by an interval and a wall-clock timestamp: it runs on the first moment the
 * launcher is awake after {@code online_wallpapers_every_hours} have passed since the last success, whatever the
 * time of day, and a night in standby counts as elapsed time. Home checks on start, on every return to the screen
 * (also {@code ACTION_SCREEN_ON}, for firmware that never pauses the launcher in standby) and on the minute tick.
 *
 * <p>One market's feed returns eight pictures, the newest first: one new subject a day, and each market can add a
 * regional one. Several markets are read, and the archive page behind the first eight is read once while the
 * collection is still filling up, so a new TV starts with two or three weeks of pictures instead of one. Because a
 * subject appears in every market under a different id (the same photo, cropped for the market), the file is named
 * after the subject: the second copy is simply found already there and skipped. Every fetch deletes the downloads
 * beyond {@code online_wallpapers_keep}, oldest first, so the cache cannot grow without a bound.
 */
final class OnlineWallpapers {
    private static final String TAG = "TvHome.OnlineWallpapers";
    /** The picker's special choice: rotate through the downloaded pictures only. */
    static final String CHOICE = "bing";
    static final String DIR_NAME = "wallpapers-online";
    private static final String PREFS = "online_wallpapers";
    /** Epoch millis of the last successful fetch. A date instead would only allow one look per calendar day. */
    private static final String LAST_FETCH = "last_fetch_ms";
    /** Epoch millis of the last attempt, so an offline TV does not retry on every resume and every minute. */
    private static final String LAST_ATTEMPT = "last_attempt_ms";
    private static final long RETRY_MS = 10 * 60_000L;
    private static final int DEFAULT_KEEP = 24;
    private static final int DEFAULT_EVERY_HOURS = 3;
    private static final String DEFAULT_MARKETS = "ru-RU,en-US,de-DE,fr-FR,ja-JP,zh-CN,it-IT,en-GB";
    /** The newest page of every market's archive; idx 8 is the eight days before it. */
    private static final int PAGE_NEWEST = 0;
    private static final int PAGE_OLDER = 8;
    private static final String FEED =
            "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&mkt=";
    private static final int TIMEOUT_MS = 8_000;
    /** One fetch at a time: the minute tick, a start and a wake can all ask for one. */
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
        return config == null ? DEFAULT_KEEP
                : Math.max(1, Math.min(60, config.optInt("online_wallpapers_keep", DEFAULT_KEEP)));
    }

    /** How many hours may pass between two fetches; an old {@code online_wallpapers_hour} key is no longer read. */
    static int everyHours(Context context) {
        JSONObject config = readConfig(context);
        return config == null ? DEFAULT_EVERY_HOURS
                : Math.max(1, Math.min(24, config.optInt("online_wallpapers_every_hours", DEFAULT_EVERY_HOURS)));
    }

    /** The markets whose picture of the day is collected: each has its own, so there is more than one a day. */
    static List<String> markets(Context context) {
        JSONObject config = readConfig(context);
        return parseMarkets(config == null ? "" : config.optString("online_wallpapers_markets", ""));
    }

    /** A comma-separated market list, refused entries dropped; the built-in list when nothing usable is left. */
    static List<String> parseMarkets(String configured) {
        List<String> result = new ArrayList<>();
        if (configured != null) {
            for (String part : configured.split(",")) {
                String market = part.trim();
                // "xx" or "xx-YY": what Bing accepts as a market, and nothing that could change the feed URL's shape.
                if (market.matches("[A-Za-z]{2}(-[A-Za-z]{2})?")) result.add(market);
                if (result.size() == 12) break;
            }
        }
        if (result.isEmpty()) result.addAll(Arrays.asList(DEFAULT_MARKETS.split(",")));
        return result;
    }

    /**
     * True when a fetch is due: more than the configured interval since the last success, and no attempt in the
     * last ten minutes (a TV that was woken while the network was not up yet tries again, but not every minute).
     * A clock that went back (a TV without network time right after boot) makes the interval look unfulfilled.
     */
    static boolean due(long lastFetch, long lastAttempt, long now, long everyMillis) {
        if (everyMillis <= 0) return false;
        if (lastAttempt != 0 && now >= lastAttempt && now - lastAttempt < RETRY_MS) return false;
        return lastFetch == 0 || now < lastFetch || now - lastFetch >= everyMillis;
    }

    /**
     * Fetches when the interval has passed, then hands the new pictures to {@code onNewPictures} on the UI thread so
     * Home can put them into its rotation without a rebuild. Called on Home's start, on every return to the screen,
     * on the screen coming back on and from the minute tick: those are the moments a TV set is actually awake, and
     * between them it can be in standby for days without this check ever running.
     */
    static void refreshIfDue(Activity activity, Runnable onNewPictures) {
        if (!enabled(activity)) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long every = everyHours(activity) * 3_600_000L;
        long last = prefs.getLong(LAST_FETCH, 0);
        if (!due(last, prefs.getLong(LAST_ATTEMPT, 0), now, every)) return;
        if (!FETCHING.compareAndSet(false, true)) return;
        Log.i(TAG, last == 0 ? "fetching the first pictures"
                : "fetching, " + (now - last) / 60_000L + " min since the last success");
        prefs.edit().putLong(LAST_ATTEMPT, now).apply();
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
            if (!ok) return;
            prefs.edit().putLong(LAST_FETCH, System.currentTimeMillis()).apply();
            Log.i(TAG, "added " + added);
            if (added == 0 || onNewPictures == null) return;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                onNewPictures.run();
            });
        }, "online-wallpapers");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Downloads whatever is missing from every market's feed; returns how many pictures were added. A collection that
     * is still filling up also reads the archive page behind the newest one, so a new TV starts with weeks of pictures
     * instead of the last eight days. One market that does not answer must not lose the others, so each is caught on
     * its own; only when none answered is the fetch a failure (and the interval is not reset).
     */
    private static int refresh(Context context) throws Exception {
        File dir = dir(context);
        if (dir == null) return 0;
        if (!dir.isDirectory() && !dir.mkdirs()) return 0;
        int keep = keep(context);
        // At most as many downloads as the cache may hold: the first fetch on a new TV fills it in one go, later
        // ones only add the day's new pictures.
        int budget = keep;
        boolean fill = downloaded(dir).size() < keep;
        int added = 0, answered = 0;
        for (String market : markets(context)) {
            if (added >= budget) break;
            for (int page : fill ? new int[] {PAGE_NEWEST, PAGE_OLDER} : new int[] {PAGE_NEWEST}) {
                if (added >= budget) break;
                try {
                    JSONArray images = feed(market, page);
                    if (images == null) continue;
                    answered++;
                    added += fetchPage(dir, images, budget - added);
                } catch (Throwable e) {
                    Log.w(TAG, market + " idx " + page + " failed: " + e);
                }
            }
        }
        if (answered == 0) throw new IOException("no market answered");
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

    /** The pictures of one page that are not on the TV yet, at most {@code budget} of them. */
    private static int fetchPage(File dir, JSONArray images, int budget) {
        int added = 0;
        for (int i = 0; i < images.length() && added < budget; i++) {
            JSONObject item = images.optJSONObject(i);
            if (item == null) continue;
            String url = item.optString("url", "");
            if (url.isEmpty()) continue;
            File target = new File(dir, pictureName(url));
            if (target.isFile() && target.length() > 0) continue;
            if (!download("https://www.bing.com" + url, target)) continue;
            target.setLastModified(System.currentTimeMillis());
            added++;
        }
        return added;
    }

    /** One market's archive page: the pictures of the last days, the newest first. */
    private static JSONArray feed(String market, int page) throws Exception {
        return new JSONObject(readText(FEED + market + "&idx=" + page)).optJSONArray("images");
    }

    /** The downloaded pictures in the folder, newest first. */
    private static List<File> downloaded(File dir) {
        File[] entries = dir == null ? null : dir.listFiles((d, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".jpg") && !name.startsWith("."));
        List<File> result = entries == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(entries));
        result.sort(Comparator.comparingLong(File::lastModified).reversed());
        return result;
    }

    /**
     * The file name of a feed picture, from its subject: {@code bing-LaplandTree.jpg}. Bing publishes the same photo
     * in every market under the market's own id ({@code OHR.LaplandTree_ROW9085813836_1920x1080},
     * {@code OHR.LaplandTree_EN-US7910101091_1920x1080}), so a name made from the id alone would put one picture into
     * the rotation eight times, one crop per market. The subject is the id without the {@code OHR.} prefix, without
     * the trailing {@code _1920x1080} size and without the market tag in front of it.
     */
    static String pictureName(String url) {
        String id = url;
        int at = id.indexOf("id=");
        if (at >= 0) id = id.substring(at + 3);
        int amp = id.indexOf('&');
        if (amp >= 0) id = id.substring(0, amp);
        // A ".jpg" the feed sometimes carries on the id; "OHR." is a prefix, not an extension.
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpeg")) id = id.substring(0, id.length() - 5);
        else if (lower.endsWith(".jpg")) id = id.substring(0, id.length() - 4);
        if (id.regionMatches(true, 0, "OHR.", 0, 4)) id = id.substring(4);
        // "_1920x1080" first, then the "_ROW9085813836" / "_EN-US7910101091" tag in front of it.
        int cut = id.lastIndexOf('_');
        if (cut > 0 && isSizeTag(id.substring(cut + 1))) {
            id = id.substring(0, cut);
            cut = id.lastIndexOf('_');
        }
        if (cut > 0) id = id.substring(0, cut);
        StringBuilder out = new StringBuilder("bing-");
        for (int i = 0; i < id.length() && out.length() < 70; i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_';
            out.append(ok ? c : '-');
        }
        return out.length() == 5 ? "bing-" + Math.abs(url.hashCode()) + ".jpg" : out.append(".jpg").toString();
    }

    /** True for the resolution Bing puts in some picture ids: "1920x1080", "3840x2160". */
    private static boolean isSizeTag(String tag) {
        int x = tag.indexOf('x');
        if (x <= 0 || x == tag.length() - 1) return false;
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            if (i == x ? c != 'x' : (c < '0' || c > '9')) return false;
        }
        return true;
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
