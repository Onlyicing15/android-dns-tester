package com.onlyicing.dnsconsole;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.UnitResult;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Draws the real inflated workspaces to PNGs so the layout can be inspected without a device. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UiRenderTest {

    @Test
    public void renderEmptyPhoneWorkspace() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        draw(activity, "build/ui-phone-empty.png");
    }

    @Test
    public void renderPhoneWorkspaceWithResults() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.onFinished(sampleSummary());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        draw(activity, "build/ui-phone-results.png");
    }

    @Test
    public void renderAiWorkspace() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.findViewById(R.id.nav_ai).performClick();
        draw(activity, "build/ui-phone-ai.png");
    }

    private static RunSummary sampleSummary() {
        List<Resolver> resolvers = Arrays.asList(
                new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false),
                new Resolver("Google", "8.8.8.8", "Google", false),
                new Resolver("Quad9", "9.9.9.9", "Quad9", false),
                new Resolver("OpenDNS", "208.67.222.222", "Cisco", false));
        List<TargetService> targets = Catalog.targets().subList(0, 3);
        List<UnitResult> units = new ArrayList<>();
        double[][] series = {
                {11.2, 12.4, 11.9, 13.1, 12.0, 11.6, 12.8, 11.4},
                {19.5, 21.0, 20.1, 22.8, 19.9, 20.4, 21.7, 20.2},
                {27.0, 29.4, 26.1, 41.2, 28.0, 27.6, 30.1, 28.3},
                {33.0, 35.1, 34.2, 60.4, 36.0, 34.8, 35.5, 34.1}};
        int[] failures = {0, 0, 1, 2};
        String[] addresses = {"104.16.132.229", "142.250.74.36", null, "104.16.132.230"};
        for (int r = 0; r < resolvers.size(); r++) {
            Resolver resolver = resolvers.get(r);
            for (TargetService target : targets) {
                if (!target.key.equals("cloudflare") && r > 1) continue;
                List<Double> samples = new ArrayList<>();
                for (double v : series[r]) samples.add(v);
                boolean verified = addresses[r] != null;
                units.add(new UnitResult(resolver, target, target.primaryHost(), samples, failures[r],
                        Collections.<String>emptyList(), verified, addresses[r],
                        verified ? null : "NXDOMAIN"));
            }
        }
        List<EdgeResult> edges = new ArrayList<>();
        for (TargetService target : targets) {
            edges.add(new EdgeResult(target.key, target.name, target.primaryHost(),
                    "104.16.132.229", 443,
                    Arrays.asList(17.4, 18.2, 19.1, 18.0, 17.9), 0, null));
        }
        return new RunSummary(units, edges, false, System.currentTimeMillis(), 6120,
                new BenchmarkConfig(false, 8, 2000, 4, true), resolvers, targets);
    }

    private static void draw(MainActivity activity, String path) throws Exception {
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

        File out = new File(path);
        //noinspection ResultOfMethodCallIgnored
        out.getParentFile().mkdirs();
        try (FileOutputStream stream = new FileOutputStream(out)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
        System.out.println("rendered " + width + "x" + height + " -> " + out.getAbsolutePath());
    }
}
