package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class OnlineWallpapersTest {
    private static final long HOUR = 3_600_000L;
    private static final long EVERY = 3 * HOUR;

    @Test
    public void aTvThatOnlyEverWakesFromStandbyFetchesOnWaking() {
        // First ever check.
        assertTrue(OnlineWallpapers.due(0, 0, 100 * HOUR, EVERY));
        // A night in standby counts as elapsed time, whatever the time of day was when the TV slept.
        long sleptAt = 22 * HOUR;
        assertTrue(OnlineWallpapers.due(sleptAt, sleptAt, sleptAt + 9 * HOUR, EVERY));
        // Three hours of an evening on the same screen: due when the interval is over.
        assertFalse(OnlineWallpapers.due(20 * HOUR, 20 * HOUR, 22 * HOUR, EVERY));
        assertTrue(OnlineWallpapers.due(20 * HOUR, 20 * HOUR, 23 * HOUR, EVERY));
        // A clock that went back (no network time at boot) makes the interval look unfulfilled.
        assertTrue(OnlineWallpapers.due(20 * HOUR, 20 * HOUR, 5 * HOUR, EVERY));
    }

    @Test
    public void aFailedAttemptWaitsTenMinutesBeforeTryingAgain() {
        long now = 100 * HOUR;
        assertTrue(OnlineWallpapers.due(0, 0, now, EVERY));
        // The attempt just failed: every resume and every minute tick would hammer the network without this.
        assertFalse(OnlineWallpapers.due(0, now, now + 60_000L, EVERY));
        assertFalse(OnlineWallpapers.due(0, now, now + 9 * 60_000L, EVERY));
        assertTrue(OnlineWallpapers.due(0, now, now + 10 * 60_000L, EVERY));
        // A successful fetch right after the attempt: the interval decides, not the retry window.
        assertFalse(OnlineWallpapers.due(now + 60_000L, now, now + 2 * HOUR, EVERY));
    }

    @Test
    public void rotationOffNeverFetches() {
        assertFalse(OnlineWallpapers.due(0, 0, 100 * HOUR, 0));
        assertFalse(OnlineWallpapers.due(0, 0, 100 * HOUR, -1));
    }

    @Test
    public void marketsFallBackToTheBuiltInList() {
        List<String> defaults = OnlineWallpapers.parseMarkets("");
        assertTrue(defaults.size() > 1);
        assertTrue(defaults.contains("ru-RU"));
        assertEquals(defaults, OnlineWallpapers.parseMarkets(null));
        // Garbage entries are dropped; the URL the feed is read from must keep its shape.
        assertEquals(Arrays.asList("en-GB", "ja-JP"), OnlineWallpapers.parseMarkets(" en-GB , ../etc , ja-JP , junk"));
        assertEquals(defaults, OnlineWallpapers.parseMarkets(",,  ,"));
        // A long configured list is capped.
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 40; i++) many.append("en-US,");
        assertTrue(OnlineWallpapers.parseMarkets(many.toString()).size() <= 12);
    }

    @Test
    public void onePhotoInEveryMarketIsOneWallpaper() {
        // The same subject with the market's own id, crop and size in it: the copies must land on one file, or the
        // rotation would show the same photo eight times.
        assertEquals("bing-LaplandTree.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.LaplandTree_ROW9085813836_1920x1080.jpg&rf=LaDigue_1920x1080.jpg&pid=hp"));
        assertEquals("bing-LaplandTree.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.LaplandTree_EN-US7910101091_1920x1080.jpg&rf=LaDigue_1920x1080.jpg&pid=hp"));
        assertEquals("bing-TempleApollo.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.TempleApollo_DE-DE5931597426_1920x1080.jpg&rf=LaDigue_1920x1080.jpg&pid=hp"));
        // The feed's urlbase: the same id without the size and the extension.
        assertEquals("bing-LaplandTree.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.LaplandTree_ROW9085813836"));
        assertEquals("bing-DaxueY26.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.DaxueY26_ZH-CN4760088491_1920x1080.jpg"));
        assertEquals("bing-SommaroyBridge.jpg", OnlineWallpapers.pictureName(
                "/th?id=OHR.SommaroyBridge_ROW8783121645_1920x1080.jpg&pid=hp"));
        // No market tag, and no "OHR." prefix: still a usable name.
        assertEquals("bing-Something.jpg", OnlineWallpapers.pictureName("/th?id=OHR.Something"));
        assertEquals("bing-Other.jpg", OnlineWallpapers.pictureName("id=Other.jpg"));
        // A URL without an id does not produce an empty name.
        assertTrue(OnlineWallpapers.pictureName("https://example.com/x").startsWith("bing-"));
        assertTrue(OnlineWallpapers.pictureName("https://example.com/x").endsWith(".jpg"));
    }
}
