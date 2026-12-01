package com.onlyicing.dnsconsole;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Draws the new brand assets to PNGs at launcher sizes so the icon can be reviewed without a
 * device: the adaptive icon composite, the legacy icon, the splash mark, and a 48 px
 * home-screen size to check it still reads when small.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BrandRenderTest {

    private static File output(String name) throws Exception {
        File dir = new File("build/reports/brand");
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("no dir " + dir);
        return new File(dir, name);
    }

    private static void save(Bitmap bitmap, String name) throws Exception {
        try (FileOutputStream out = new FileOutputStream(output(name))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static Bitmap icon(Context context, int size, boolean rounded, boolean drawBackground) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (drawBackground) {
            Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
            background.setColor(context.getColor(R.color.brand_bg));
            if (rounded) {
                Path path = new Path();
                float radius = size / 2f;
                path.addCircle(radius, radius, radius - 1, Path.Direction.CW);
                canvas.drawPath(path, background);
            } else {
                canvas.drawRect(0, 0, size, size, background);
            }
        }
        Drawable foreground = context.getDrawable(R.drawable.ic_launcher_foreground);
        foreground.setBounds(0, 0, size, size);
        foreground.draw(canvas);
        return bitmap;
    }

    @Test
    public void renderIconsAtLauncherSizes() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        save(icon(context, 432, false, true), "icon-adaptive-432.png");
        save(icon(context, 192, false, true), "icon-adaptive-192.png");
        save(icon(context, 96, true, true), "icon-round-96.png");
        save(icon(context, 48, false, true), "icon-home-48.png");
        save(icon(context, 48, false, false), "icon-foreground-48.png");

        Bitmap splash = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(splash);
        canvas.drawColor(context.getColor(R.color.brand_bg));
        Drawable mark = context.getDrawable(R.drawable.ic_splash_mark);
        mark.setBounds(20, 20, 220, 220);
        mark.draw(canvas);
        save(splash, "splash-240.png");

        Bitmap badge = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888);
        Canvas badgeCanvas = new Canvas(badge);
        badgeCanvas.drawColor(Color.TRANSPARENT);
        Drawable brandMark = context.getDrawable(R.drawable.ic_brand_mark);
        brandMark.setBounds(8, 8, 64, 64);
        brandMark.draw(badgeCanvas);
        save(badge, "brand-mark-72.png");
    }
}
