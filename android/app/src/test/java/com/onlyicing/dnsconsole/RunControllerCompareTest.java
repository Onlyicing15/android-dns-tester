package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.UnitResult;
import com.onlyicing.dnsconsole.ui.RunController;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * COMPARE must always terminate with one attempt per path, whether or not the device has a
 * VPN or a direct route. A path that cannot be bound is reported as unavailable with its
 * reason instead of being measured through the wrong route.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class RunControllerCompareTest {

    @Test
    public void compareProducesOneAttemptPerPathAndFinishes() throws Exception {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        RunController controller = new RunController(activity.getApplicationContext());
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<RunSummary> summary = new AtomicReference<>();
        final AtomicReference<String> paths = new AtomicReference<>("");
        controller.attach(new RunController.Ui() {
            @Override
            public void onProgress(int completed, int total) {
            }

            @Override
            public void onUnit(UnitResult unit) {
            }

            @Override
            public void onFinished(RunSummary result) {
                summary.set(result);
                finished.countDown();
            }

            @Override
            public void onLog(String level, String message) {
            }

            @Override
            public void onAttempt(RunController.Attempt attempt) {
                paths.set(paths.get() + attempt.path.id + "=" + attempt.state + ";");
            }
        });

        List<Resolver> resolvers = Arrays.asList(
                new Resolver("Loopback", "127.0.0.1", "test", false));
        List<TargetService> targets = Arrays.asList(Catalog.customTarget("example.com"));
        controller.start(new BenchmarkConfig(false, 3, 300, 2, false), "COMPARE", resolvers, targets);

        assertTrue("compare did not finish", finished.await(20, TimeUnit.SECONDS));
        assertFalse(controller.isRunning());
        assertNotNull(controller.summary());
        assertEquals(2, controller.attempts().size());
        assertEquals("VPN", controller.attempts().get(0).path.id);
        assertEquals("DIRECT", controller.attempts().get(1).path.id);
        assertNotNull(controller.comparison());
        String recorded = paths.get();
        assertTrue(recorded, recorded.contains("VPN="));
        assertTrue(recorded, recorded.contains("DIRECT="));
        for (RunController.Attempt attempt : controller.attempts()) {
            assertNotNull(attempt.label);
            assertFalse(attempt.label.isEmpty());
            // Either it was measured, or there is a documented reason it was not.
            assertTrue(attempt.measured() || !attempt.detail.isEmpty());
        }
        // Every unit keeps its configured sample count when the path was usable.
        for (RunSummary run : controller.runs()) {
            for (UnitResult unit : run.units) {
                assertTrue("unit kept its samples or failed honestly",
                        unit.samples.size() + unit.failures == 3
                                || unit.samples.isEmpty());
            }
        }
    }
}
