package com.onlyicing.dnsconsole;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

/** Renders the sw600dp/land workspace so the wide column layout can be inspected. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w900dp-h600dp-land-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UiRenderWideTest {

    @Test
    public void renderWideWorkspace() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        View content = activity.findViewById(android.R.id.content);
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, width, height);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        content.draw(new Canvas(bitmap));
        File out = new File("build/ui-wide.png");
        //noinspection ResultOfMethodCallIgnored
        out.getParentFile().mkdirs();
        try (FileOutputStream stream = new FileOutputStream(out)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
        System.out.println("rendered " + width + "x" + height + " -> " + out.getAbsolutePath());
    }
}
