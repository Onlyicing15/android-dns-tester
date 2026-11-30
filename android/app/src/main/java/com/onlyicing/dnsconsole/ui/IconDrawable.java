package com.onlyicing.dnsconsole.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Icons drawn in code from the chosen icon style, so a style change is visible everywhere
 * (status dot, navigation glyphs, dialog bullets) without shipping one asset per style.
 * Sizes follow the drawable bounds, so the same icon works at 7 dp and at 40 dp.
 */
public final class IconDrawable extends Drawable {

    public enum Style { DOT, SQUARE, RING, BAR, DIAMOND }

    private final Style style;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int alpha = 255;

    public IconDrawable(Style style, int color) {
        this.style = style == null ? Style.DOT : style;
        paint.setColor(color);
        paint.setStyle(style == Style.RING ? Paint.Style.STROKE : Paint.Style.FILL);
        if (style == Style.RING) paint.setStrokeWidth(1.6f);
    }

    public static Style styleOf(String id) {
        if (id == null) return Style.DOT;
        switch (id.toLowerCase(java.util.Locale.ROOT)) {
            case "squares": return Style.SQUARE;
            case "rings": return Style.RING;
            case "bars": return Style.BAR;
            case "diamonds": return Style.DIAMOND;
            default: return Style.DOT;
        }
    }

    public static IconDrawable of(String styleId, int color) {
        return new IconDrawable(styleOf(styleId), color);
    }

    public Style style() {
        return style;
    }

    public void setColor(int color) {
        paint.setColor(color);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float cx = bounds.exactCenterX();
        float cy = bounds.exactCenterY();
        float size = Math.min(bounds.width(), bounds.height());
        float radius = size / 2f;
        int baseAlpha = paint.getAlpha();
        paint.setAlpha(alpha);
        switch (style) {
            case SQUARE: {
                float corner = Math.max(1f, size * 0.18f);
                canvas.drawRoundRect(new RectF(bounds.left, bounds.top, bounds.right, bounds.bottom),
                        corner, corner, paint);
                break;
            }
            case RING: {
                paint.setStrokeWidth(Math.max(1.2f, size * 0.18f));
                canvas.drawCircle(cx, cy, radius * 0.78f, paint);
                break;
            }
            case BAR: {
                float height = Math.max(1.5f, size * 0.26f);
                canvas.drawRect(bounds.left, cy - height / 2f, bounds.right, cy + height / 2f, paint);
                break;
            }
            case DIAMOND: {
                Path path = new Path();
                path.moveTo(cx, bounds.top);
                path.lineTo(bounds.right, cy);
                path.lineTo(cx, bounds.bottom);
                path.lineTo(bounds.left, cy);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            default:
                canvas.drawCircle(cx, cy, radius, paint);
                break;
        }
        paint.setAlpha(baseAlpha);
    }

    @Override
    public void setAlpha(int newAlpha) {
        this.alpha = Math.max(0, Math.min(255, newAlpha));
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
