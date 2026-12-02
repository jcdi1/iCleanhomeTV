package com.gathin.tvhome;

/**
 * The numbers behind the "Scene" home screen (config.xml, scene_home), kept apart from the views so they can be
 * checked without a device: where the row of cards scrolls to, and how dark an unfocused card is.
 */
final class SceneHome {
    /** An unfocused card is drawn at this share of its brightness; the focused one at full. */
    static final float REST_BRIGHTNESS = 0.6f;

    private SceneHome() {
    }

    /**
     * How far a sideways row has to scroll so the focus behaves like the stock Android TV launcher: the focus
     * moves through the cells that are on screen while the row stands still, and once it passes the middle of
     * them the row follows it, keeping the focused cell on that middle pivot. {@code cellLeft} is in view
     * coordinates (the row's scroll applied), so the result is relative to where the row is now: positive
     * scrolls forward, negative back, and 0 means the cell is already where it belongs.
     */
    static int followDx(int cellLeft, int cellWidth, int viewportLeft, int viewportRight) {
        int width = viewportRight - viewportLeft;
        if (cellWidth <= 0 || width <= 0) return 0;
        int visible = Math.max(1, width / cellWidth);
        int pivotX = viewportLeft + ((visible - 1) / 2) * cellWidth;
        return cellLeft - pivotX;
    }

    /**
     * Room to leave after the last cell so it can scroll as far as the anchor too: what is left of the viewport once
     * the anchor and one cell are taken off. Never negative (a row narrower than its viewport needs none).
     */
    static int endSpacePx(int viewWidthPx, int cellWidthPx, int anchorPx) {
        return Math.max(0, viewWidthPx - cellWidthPx - anchorPx);
    }

    /**
     * The colour the scene's flood is tinted with: the app's colour with its brightness capped, and capped lower the
     * greyer it is. A vivid colour keeps most of its glow (up to 75% brightness); a white or grey banner (YouTube's
     * white, a monochrome logo) would flood the screen with white, so it is held to 45%. Hue and saturation stay.
     */
    static int floodTint(int color) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        if (max == 0) return color | 0xFF000000;
        float saturation = (max - min) / (float) max;
        float cap = 0.45f + 0.30f * saturation;
        float value = max / 255f;
        float scale = Math.min(1f, cap / value);
        return 0xFF000000 | Math.round(r * scale) << 16 | Math.round(g * scale) << 8 | Math.round(b * scale);
    }

    /**
     * The alpha of a black layer over the card that draws it at the given brightness: 1 is untouched (no layer), 0 is
     * black. Black over a picture at alpha a is the picture times (1 - a), which is exactly what multiplying by a grey
     * did. Unlike a colour filter, changing a layer's alpha redraws nothing: the card's own drawing is left alone.
     */
    static float dimAlpha(float brightness) {
        return 1f - Math.max(0f, Math.min(1f, brightness));
    }
}
