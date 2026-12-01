package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The live timeline of the loaded-latency test: one bar per probe, coloured by phase and by
 * whether the probe answered. Drawn from the samples the engine reports, so the graph is
 * the measurement itself rather than an illustration of it.
 */
public final class LoadTimelineView extends View {

    /** One probe. {@code phase} 0=idle, 1=download, 2=upload, 3=both. */
    public static final class Point {
        public final double rtt;
        public final boolean ok;
        public final int phase;

        public Point(double rtt, boolean ok, int phase) {
            this.rtt = rtt;
            this.ok = ok;
            this.phase = phase;
        }
    }

    private static final int MAX_POINTS = 240;

    private final List<Point> points = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int accent = 0xFF4C8DFF;
    private int warn = 0xFFFFC857;
    private int err = 0xFFFF6B6B;
    private int dim = 0xFF66788C;

    public LoadTimelineView(Context context) {
        super(context);
        paint.setStyle(Paint.Style.FILL);
        setMinimumHeight(Widgets.dp(context, 54));
    }

    public void setColors(int accent, int warn, int err, int dim) {
        this.accent = accent;
        this.warn = warn;
        this.err = err;
        this.dim = dim;
        invalidate();
    }

    public void addPoint(Point point) {
        if (point == null) return;
        points.add(point);
        while (points.size() > MAX_POINTS) points.remove(0);
        invalidate();
    }

    public void clear() {
        points.clear();
        invalidate();
    }

    public int pointCount() {
        return points.size();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        paint.setColor(dim);
        paint.setAlpha(60);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setAlpha(255);

        if (points.isEmpty()) return;
        double max = 20;
        for (Point point : points) {
            if (point.ok && point.rtt > max) max = point.rtt;
        }
        float bar = Math.max(1f, w / (float) Math.max(MAX_POINTS, points.size()));
        for (int i = 0; i < points.size(); i++) {
            Point point = points.get(i);
            float x = i * bar;
            if (point.ok) {
                paint.setColor(point.phase == 0 ? accent : warn);
                float bh = (float) Math.min(1.0, point.rtt / max) * (h - 2);
                canvas.drawRect(x, h - bh, x + Math.max(1f, bar - 0.6f), h, paint);
            } else {
                paint.setColor(err);
                canvas.drawRect(x, 0, x + Math.max(1f, bar - 0.6f), h, paint);
            }
        }
    }
}
