package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

public class SettingsRestoreTest {

    /** Just enough of a SharedPreferences.Editor to see what the restore writes and with which type. */
    private static final class FakeEditor implements SharedPreferences.Editor {
        final Map<String, Object> values = new HashMap<>();

        @Override public SharedPreferences.Editor putString(String key, String value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor putStringSet(String key, Set<String> value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor putInt(String key, int value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor putLong(String key, long value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor putFloat(String key, float value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor putBoolean(String key, boolean value) {
            values.put(key, value);
            return this;
        }

        @Override public SharedPreferences.Editor remove(String key) {
            values.remove(key);
            return this;
        }

        @Override public SharedPreferences.Editor clear() {
            values.clear();
            return this;
        }

        @Override public boolean commit() {
            return true;
        }

        @Override public void apply() {
        }
    }

    private static final String OLD_BACKUP = "tvhome-settings 1\n"
            + "tvhome-order 1\n"
            + "dock com.google.android.youtube.tv,org.smarttube.stable,ru.twicker.lampa\n"
            + "ru.mts.mtstv/.ui.RouterLauncherActivity\n"
            + "org.smarttube.stable/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity\n"
            + "pref settings_revision=16\n"
            + "pref gesture_hints_shown=true\n"
            + "pref theme_signature=443@1796182785827:absent\n"
            + "pref columns=5\n"
            + "pref wallpaper_choice=02-glass-waves.jpg\n";

    @Test
    public void readsTheOrderBlockOutOfTheBackup() {
        Order order = SettingsRestore.order(OLD_BACKUP);
        assertNotNull(order);
        assertEquals("com.google.android.youtube.tv,org.smarttube.stable,ru.twicker.lampa", order.dock);
        assertEquals(2, order.keys.size());
        assertEquals("ru.mts.mtstv/.ui.RouterLauncherActivity", order.keys.get(0));
        assertNull(SettingsRestore.order("tvhome-settings 1\nno order here\n"));
    }

    @Test
    public void olderBackupsGetTheirTypesFromTheKeyTable() {
        FakeEditor editor = new FakeEditor();
        int restored = SettingsRestore.restorePrefs(OLD_BACKUP, editor);
        assertEquals(4, restored);   // theme_signature is skipped on purpose
        assertEquals(16L, editor.values.get("settings_revision"));   // long: read back with getLong
        assertEquals(Boolean.TRUE, editor.values.get("gesture_hints_shown"));
        assertEquals(5, editor.values.get("columns"));
        assertEquals("02-glass-waves.jpg", editor.values.get("wallpaper_choice"));
        assertTrue(!editor.values.containsKey("theme_signature"));
    }

    @Test
    public void currentBackupsCarryTheirTypes() {
        String backup = "tvhome-settings 1\n"
                + "pref columns int 4\n"
                + "pref settings_revision long 7\n"
                + "pref animations bool false\n"
                + "pref dock_opacity float 0.5\n"
                + "pref greeting str Hello World\n"
                + "pref odd_unknown int 3\n";
        FakeEditor editor = new FakeEditor();
        assertEquals(6, SettingsRestore.restorePrefs(backup, editor));
        assertEquals(4, editor.values.get("columns"));
        assertEquals(7L, editor.values.get("settings_revision"));
        assertEquals(Boolean.FALSE, editor.values.get("animations"));
        assertEquals(0.5f, editor.values.get("dock_opacity"));
        assertEquals("Hello World", editor.values.get("greeting"));
        assertEquals(3, editor.values.get("odd_unknown"));
    }
}
