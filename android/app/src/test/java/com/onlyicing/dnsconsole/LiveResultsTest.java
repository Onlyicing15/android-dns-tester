package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.BenchmarkEngine;
import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.GeoSource;
import com.onlyicing.dnsconsole.engine.ProbeOutcome;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.TcpHandshake;
import com.onlyicing.dnsconsole.engine.UnitResult;
import com.onlyicing.dnsconsole.ui.CountryService;
import com.onlyicing.dnsconsole.ui.RunController;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The results table must fill while the benchmark is running. These tests drive the real
 * activity through a controller whose prober is in-process, so a completed measurement has
 * to travel the whole production path (engine listener -> controller units -> posted main
 * thread repaint -> adapter) before the run ends.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class LiveResultsTest {

    private static final TargetService TARGET = new TargetService("psn",
            "PlayStation Network", "game",
            Arrays.asList("web.np.playstation.com", "store.playstation.com"), 443);

    private static final BenchmarkEngine.EdgeProber EDGE = new BenchmarkEngine.EdgeProber() {
        @Override
        public EdgeResult probe(TargetService target, BenchmarkConfig config) {
            return EdgeResult.failed(target, target.primaryHost(), "not measured");
        }
    };

    private static final TcpHandshake NO_TCP = new TcpHandshake() {
        @Override
        public double medianMillis(String address, int port, int timeoutMs) {
            return 0;
        }
    };

    private static BenchmarkEngine.Prober prober(final long delayMs) {
        return new BenchmarkEngine.Prober() {
            @Override
            public ProbeOutcome probe(Resolver resolver, String host, boolean cacheBust,
                                      BenchmarkConfig config) {
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (!cacheBust) return ProbeOutcome.ok(1.0, "203.0.113.9", 0);
                return ProbeOutcome.ok(12.0 + Math.floorMod(resolver.address.hashCode(), 5),
                        "203.0.113.9", 0);
            }
        };
    }

    /** Country detection must never reach a public provider from a unit test. */
    private static CountryService offlineCountries() {
        return new CountryService(new CountryDirectory(),
                new CountryDetector(new ArrayList<GeoSource>(), 3, 0, 2000,
                        new CountryDetector.Sleeper() {
                            @Override
                            public void sleep(long ms) {
                            }
                        }));
    }

    private static List<Resolver> resolvers(int count) {
        List<Resolver> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new Resolver("R" + i, "192.0.2." + (10 + i), "test", false));
        }
        return out;
    }

    private static RecyclerView list(MainActivity activity) {
        return activity.findViewById(R.id.result_list);
    }

    @Test
    public void rowsAppearWhileTheBenchmarkIsStillRunning() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.setCountryServiceForTest(offlineCountries());
        RunController controller = new RunController(activity.getApplicationContext(),
                prober(120), EDGE, NO_TCP);
        activity.setControllerForTest(controller);

        controller.start(new BenchmarkConfig(false, 4, 1000, 2, false, false, 0, "AUTO", null),
                resolvers(6), Collections.singletonList(TARGET));

        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline && list(activity).getAdapter().getItemCount() == 0) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(20);
        }
        RecyclerView table = list(activity);
        assertTrue("a finished measurement must reach the results table during the run",
                table.getAdapter().getItemCount() > 0);
        assertTrue("the row must not wait for the run to finish", controller.isRunning());
        TextView counter = activity.findViewById(R.id.result_count);
        assertTrue(counter.getText().toString(), counter.getText().toString().contains("rows"));
        assertEquals("the placeholder must make way for the live rows", View.GONE,
                activity.findViewById(R.id.result_empty).getVisibility());

        deadline = System.currentTimeMillis() + 40000;
        while (System.currentTimeMillis() < deadline && controller.isRunning()) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(20);
        }
        assertFalse("the run did not finish", controller.isRunning());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("every measured resolver keeps exactly one row at completion",
                6, table.getAdapter().getItemCount());
        assertTrue(counter.getText().toString(),
                counter.getText().toString().startsWith("6 rows"));
    }

    @Test
    public void anEmptyRunShowsNoRowsAndNoInventedNumbers() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.setCountryServiceForTest(offlineCountries());
        List<Resolver> resolvers = resolvers(2);
        RunSummary empty = new RunSummary(new ArrayList<UnitResult>(),
                new ArrayList<EdgeResult>(), false, System.currentTimeMillis(), 0,
                new BenchmarkConfig(false, 3, 500, 2, true), resolvers,
                Collections.singletonList(TARGET));
        activity.onFinished(empty);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("an empty run must not display a row", 0,
                list(activity).getAdapter().getItemCount());
        assertEquals("the empty state must stay visible", View.VISIBLE,
                activity.findViewById(R.id.result_empty).getVisibility());
        TextView counter = activity.findViewById(R.id.result_count);
        assertTrue(counter.getText().toString(),
                counter.getText().toString().startsWith("0 rows"));
    }
}
