package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Puts the tile order and the choices made on the TV back into a fresh install, from {@code launcher-backup.txt} in
 * the launcher's external folder (written by MainActivity.exportSettingsBackup on every return to Home).
 *
 * <p>Why it exists: Android updates an app in place only when the new APK is signed with the same key. When the
 * signing key changes - another machine built the APK - the old launcher has to be uninstalled first, and that takes
 * its private storage, order.txt and launcher_settings, with it. The backup file beside the theme is the one thing
 * that survives, so the first start after such a reinstall reads it back. It runs once: the marker it leaves keeps
 * later starts from undoing the choices made on the TV afterwards.
 *
 * <p>The file is text, {@code tvhome-settings 1} on the first line, then the order block exactly as order.txt has it,
 * then one pref per line. Current exports write {@code pref <key> <type> <value>}; the older {@code pref <key>=<value>}
 * lines carry no type, so the keys the launcher uses are typed from a table (SharedPreferences hands a value back as
 * the type it was written with, and the wrong one would crash the reader).
 */
final class SettingsRestore {
    private static final String TAG = "TvHome.SettingsRestore";
    static final String FILE_NAME = "launcher-backup.txt";
    private static final String MAGIC = "tvhome-settings 1";
    private static final String ORDER_MAGIC = "tvhome-order 1";
    private static final String PREF = "pref ";
    /** Says the file was applied; written into the same settings it restores. */
    static final String DONE_KEY = "restore_done";
    /**
     * Never restored: Config compares the stored stamp with the current config.json and clears the TV's choices when
     * it moved. A restored stamp would then wipe them on the very start that restored them.
     */
    private static final String THEME_SIGNATURE_KEY = "theme_signature";
    /** Types of the older {@code pref key=value} lines, by the keys the launcher itself writes. */
    private static final Map<String, String> OLD_TYPES = new HashMap<>();

    static {
        OLD_TYPES.put("scene_home", "bool");
        OLD_TYPES.put("ambient_glow", "bool");
        OLD_TYPES.put("animations", "bool");
        OLD_TYPES.put("advanced_effects", "bool");
        OLD_TYPES.put("update_checks", "bool");
        OLD_TYPES.put("gesture_hints_shown", "bool");
        OLD_TYPES.put("network_name_prompted", "bool");
        OLD_TYPES.put("columns", "int");
        OLD_TYPES.put("rows_below_dock", "int");
        OLD_TYPES.put("dock_opacity", "int");
        OLD_TYPES.put("settings_revision", "long");
        OLD_TYPES.put("clock_format", "str");
        OLD_TYPES.put("wallpaper_choice", "str");
        OLD_TYPES.put("open_on_start", "str");
    }

    private SettingsRestore() {
    }

    /** Applies the backup once; true when something was put back. Call before Config.load. */
    static boolean applyPending(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean(DONE_KEY, false)) return false;
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) return false;
        File file = new File(dir, FILE_NAME);
        if (!file.isFile()) return false;
        String text = read(file);
        if (text == null || !text.startsWith(MAGIC)) return false;
        try {
            SharedPreferences.Editor editor = prefs.edit();
            int restored = restorePrefs(text, editor);
            Order order = order(text);
            if (order != null && Order.save(Order.file(ctx), order)) restored++;
            editor.putBoolean(DONE_KEY, true).apply();
            Log.i(TAG, "restored " + restored + " entries from " + FILE_NAME);
            return restored > 0;
        } catch (Throwable e) {
            Log.w(TAG, "cannot restore " + FILE_NAME + ": " + e);
            return false;
        }
    }

    /** The order block of the file: {@code tvhome-order 1}, the dock line and the tile keys, up to the first pref. */
    static Order order(String text) {
        String[] lines = text.split("\n", -1);
        int start = -1;
        for (int i = 0; i < lines.length; i++) {
            if (ORDER_MAGIC.equals(lines[i].trim())) {
                start = i;
                break;
            }
        }
        if (start < 0) return null;
        StringBuilder block = new StringBuilder(ORDER_MAGIC).append('\n');
        for (int i = start + 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty() || line.startsWith(PREF)) break;
            block.append(line).append('\n');
        }
        return Order.decode(block.toString());
    }

    /** The pref lines into the editor; returns how many were written. */
    static int restorePrefs(String text, SharedPreferences.Editor editor) {
        int restored = 0;
        for (String line : text.split("\n", -1)) {
            if (!line.startsWith(PREF)) continue;
            String body = line.substring(PREF.length());
            String[] parts = body.split(" ", 3);
            String key, type, value;
            if (parts.length == 3 && knownType(parts[1])) {
                key = parts[0];
                type = parts[1];
                value = parts[2];
            } else {
                int eq = body.indexOf('=');
                if (eq <= 0) continue;
                key = body.substring(0, eq);
                value = body.substring(eq + 1);
                type = OLD_TYPES.get(key);
                if (type == null) {
                    Log.w(TAG, "no type known for " + key + "; skipped");
                    continue;
                }
            }
            if (key.isEmpty() || DONE_KEY.equals(key) || THEME_SIGNATURE_KEY.equals(key)) continue;
            try {
                switch (type) {
                    case "bool": editor.putBoolean(key, Boolean.parseBoolean(value)); break;
                    case "int": editor.putInt(key, Integer.parseInt(value)); break;
                    case "long": editor.putLong(key, Long.parseLong(value)); break;
                    case "float": editor.putFloat(key, Float.parseFloat(value)); break;
                    default: editor.putString(key, value); break;
                }
                restored++;
            } catch (NumberFormatException e) {
                Log.w(TAG, "bad " + type + " value for " + key + ": " + value);
            }
        }
        return restored;
    }

    private static boolean knownType(String token) {
        return "bool".equals(token) || "int".equals(token) || "long".equals(token)
                || "float".equals(token) || "str".equals(token);
    }

    private static String read(File file) {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return buffer.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return null;
        }
    }
}
