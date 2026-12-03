package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.GeoSource;
import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.UnitResult;
import com.onlyicing.dnsconsole.ui.CountryService;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * End-to-end wiring of the compact results table: after a finished run the list shows the
 * priority metrics and an explicit country, and a detected country reaches the row and the
 * country filter without opening any detail dialog.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class ResultsUiTest {

    @Before
    public void clearLog() {
        LogBus.clear();
    }

    private static RunSummary summary(List<Resolver> resolvers) {
        TargetService target = Catalog.targets().get(0);
        List<UnitResult> units = new ArrayList<>();
        double[][] series = {
                {11.2, 12.4, 11.9, 13.1, 12.0, 11.6, 12.8, 11.4},
                {19.5, 21.0, 20.1, 22.8, 19.9, 20.4, 21.7, 20.2}};
        for (int i = 0; i < resolvers.size(); i++) {
            List<Double> samples = new ArrayList<>();
            for (double value : series[i]) samples.add(value);
            units.add(new UnitResult(resolvers.get(i), target, target.primaryHost(), samples, 0,
                    Collections.<String>emptyList(), true, "104.16.132.229", null));
        }
        return new RunSummary(units, new ArrayList<EdgeResult>(), false,
                System.currentTimeMillis(), 4200,
                new BenchmarkConfig(false, 8, 2000, 4, true), resolvers,
                Collections.singletonList(target));
    }

    /**
     * Replaces the network-backed country service with a deterministic one: the automatic
     * detection a finished run triggers must not reach public providers from a unit test.
     */
    private static void installCountryService(MainActivity activity,
                                              final Map<String, String> answers) {
        List<GeoSource> sources = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final String id = "fake-" + (i + 1);
            sources.add(new GeoSource() {
                @Override
                public String id() {
                    return id;
                }

                @Override
                public GeoAnswer lookup(String address) {
                    String code = answers.get(address);
                    // "Not attempted" keeps this test's row state UNKNOWN deterministically;
                    // the FAILED state has its own test below.
                    return code == null
                            ? GeoAnswer.unavailable(id, GeoSource.Kind.SKIPPED, "no data")
                            : GeoAnswer.found(id, code);
                }
            });
        }
        // Three agreeing answers from three sources: the same HIGH confidence a real
        // detection would record, so the row text is deterministic.
        CountryDetector detector = new CountryDetector(sources, 3, 0, 2000,
                new CountryDetector.Sleeper() {
                    @Override
                    public void sleep(long ms) {
                    }
                });
        activity.setCountryServiceForTest(new CountryService(new CountryDirectory(), detector));
    }

    private static void layout(MainActivity activity) {
        View content = activity.findViewById(android.R.id.content);
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        content.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        RecyclerView list = activity.findViewById(R.id.result_list);
        if (list.getChildCount() == 0) {
            list.measure(View.MeasureSpec.makeMeasureSpec(list.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(list.getHeight(), View.MeasureSpec.EXACTLY));
            list.layout(0, 0, list.getWidth(), list.getHeight());
        }
    }

    private static View rowNamed(RecyclerView list, String name) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            TextView label = row.findViewById(R.id.result_name);
            if (label != null && name.contentEquals(label.getText())) return row;
        }
        return null;
    }

    @Test
    public void finishedRunShowsPriorityMetricsAndAnExplicitUnknownCountry() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        List<Resolver> resolvers = Arrays.asList(
                new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false),
                new Resolver("Google", "8.8.8.8", "Google", false));
        installCountryService(activity, new HashMap<String, String>());
        activity.onFinished(summary(resolvers));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);

        RecyclerView list = activity.findViewById(R.id.result_list);
        assertTrue("the table must render rows", list.getChildCount() > 0);
        View row = list.getChildAt(0);
        TextView metrics = row.findViewById(R.id.result_metrics);
        assertNotNull(metrics);
        String text = metrics.getText().toString();
        assertTrue(text, text.contains("DNS "));
        assertTrue(text, text.contains("P95 "));
        assertTrue(text, text.contains("JIT "));
        assertTrue(text, text.contains("LOSS "));
        assertTrue(text, text.contains("TCP "));
        assertTrue(text, text.contains("n 8"));

        TextView country = row.findViewById(R.id.result_country_label);
        assertEquals("unknown", country.getText().toString());
        TextView score = row.findViewById(R.id.result_score);
        assertTrue(score.getText().toString().startsWith("S "));

        TextView chip = activity.findViewById(R.id.result_country);
        String chipText = chip.getText().toString();
        assertTrue(chipText, chipText.startsWith("COUNTRY: ALL"));
        assertTrue("the chip must show how much country data exists: " + chipText,
                chipText.contains("0/2 known"));
    }

    @Test
    public void aDetectedCountryAppearsOnTheRowAndInTheFilter() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        Resolver cloudflare = new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false);
        cloudflare.applyCountry("DE", "Germany", "high");
        Resolver google = new Resolver("Google", "8.8.8.8", "Google", false);
        Map<String, String> answers = new HashMap<>();
        answers.put("1.1.1.1", "DE");
        installCountryService(activity, answers);
        activity.onFinished(summary(Arrays.asList(cloudflare, google)));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);

        RecyclerView list = activity.findViewById(R.id.result_list);
        View detected = rowNamed(list, "Cloudflare");
        assertNotNull("Cloudflare row must be visible", detected);
        assertEquals("DE · high",
                ((TextView) detected.findViewById(R.id.result_country_label)).getText().toString());
        assertEquals("unknown",
                ((TextView) rowNamed(list, "Google").findViewById(R.id.result_country_label))
                        .getText().toString());
        assertTrue(((TextView) activity.findViewById(R.id.result_country)).getText().toString()
                .contains("1/2 known"));

        activity.findViewById(R.id.result_country).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        android.app.Dialog latest = ShadowDialog.getLatestDialog();
        assertTrue("the country filter must open", latest instanceof AlertDialog);
        AlertDialog dialog = (AlertDialog) latest;
        assertTrue("the detected country must be selectable",
                dialog.getListView().getAdapter().getCount() >= 2);
    }

    @Test
    public void finishingARunRequestsCountryDetection() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        installCountryService(activity, new HashMap<String, String>());
        activity.onFinished(summary(Collections.singletonList(
                new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false))));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        String log = LogBus.dump();
        assertTrue("a finished benchmark must ask for countries: " + log,
                log.contains("country detection requested · benchmark finished"));
    }

    @Test
    public void disputedAndFailedRecordsGroupUnderUnknownNotUnderACountry() {
        Resolver disputed = new Resolver("Disputed", "1.1.1.1", "t", false);
        disputed.applyCountryState("DE", "Germany", "low", Resolver.STATUS_DISPUTED, null);
        Resolver failed = new Resolver("Failed", "8.8.8.8", "t", false);
        failed.applyCountryState(null, null, "", Resolver.STATUS_FAILED, null);
        Resolver stale = new Resolver("Stale", "9.9.9.9", "t", false);
        stale.applyCountryState("FR", "France", "high", Resolver.STATUS_STALE, null);

        assertEquals("unknown", CountryDirectory.groupOf(disputed));
        assertEquals("unknown", CountryDirectory.groupOf(failed));
        assertEquals("FR", CountryDirectory.groupOf(stale));
        assertEquals(2, CountryDirectory.counts(Arrays.asList(disputed, failed)).get("unknown")
                .intValue());
        assertEquals(java.util.Collections.singletonList("unknown"),
                CountryDirectory.groupsIn(Arrays.asList(disputed, failed)));
        assertEquals("disputed", com.onlyicing.dnsconsole.ui.ResultLine.country(disputed));
        assertEquals("country unavailable",
                com.onlyicing.dnsconsole.ui.ResultLine.country(failed));
        assertEquals("FR · stale", com.onlyicing.dnsconsole.ui.ResultLine.country(stale));
    }

    @Test
    public void theDetectActionIsWiredAndRefusesAnEmptySelection() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        activity.findViewById(R.id.resolver_none).performClick();
        activity.findViewById(R.id.result_detect).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(activity.findViewById(R.id.btn_run).isEnabled());
        assertTrue("no detection should start without resolvers",
                !LogBus.dump().contains("country detection started"));
    }
}
