package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.TextView;

import com.onlyicing.dnsconsole.engine.LogBus;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** Inflates the real layouts and drives the real activity on the JVM. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MainActivitySmokeTest {

    @Before
    public void clearLog() {
        LogBus.clear();
    }

    @Test
    public void activityInflatesEveryWorkspaceAndNavSwitches() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();

            assertNotNull(activity.findViewById(R.id.btn_run));
            assertNotNull(activity.findViewById(R.id.resolver_list));
            assertNotNull(activity.findViewById(R.id.target_list));
            assertNotNull(activity.findViewById(R.id.result_list));
            assertNotNull(activity.findViewById(R.id.log_text));
            assertNotNull(activity.findViewById(R.id.metric_best_value));

            View test = activity.findViewById(R.id.workspace_test);
            View ai = activity.findViewById(R.id.workspace_ai);
            View info = activity.findViewById(R.id.workspace_info);
            assertEquals(View.VISIBLE, test.getVisibility());
            assertEquals(View.GONE, ai.getVisibility());
            assertEquals(View.GONE, info.getVisibility());

            activity.findViewById(R.id.nav_ai).performClick();
            assertEquals(View.VISIBLE, ai.getVisibility());
            assertEquals(View.GONE, test.getVisibility());

            activity.findViewById(R.id.nav_info).performClick();
            assertEquals(View.VISIBLE, info.getVisibility());

            activity.findViewById(R.id.nav_test).performClick();
            assertEquals(View.VISIBLE, test.getVisibility());
        }
    }

    @Test
    public void selectionCountsAndConfigControlsAreLive() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();

            TextView count = activity.findViewById(R.id.resolver_count);
            assertEquals("3/11", count.getText().toString());

            activity.findViewById(R.id.resolver_all).performClick();
            assertTrue(count.getText().toString().startsWith("11/"));

            activity.findViewById(R.id.resolver_none).performClick();
            assertEquals("0/11", count.getText().toString());

            TextView samples = activity.findViewById(R.id.samples_value);
            assertEquals("8", samples.getText().toString());
            activity.findViewById(R.id.samples_plus).performClick();
            assertEquals("9", samples.getText().toString());
            activity.findViewById(R.id.samples_minus).performClick();
            activity.findViewById(R.id.samples_minus).performClick();
            assertEquals("7", samples.getText().toString());

            activity.findViewById(R.id.proto_tcp).performClick();
            TextView hint = activity.findViewById(R.id.config_hint);
            assertTrue(hint.getText().toString().contains("TCP"));
        }
    }

    @Test
    public void runWithNoResolversSelectedIsRefusedWithoutCrashing() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            activity.findViewById(R.id.resolver_none).performClick();
            activity.findViewById(R.id.btn_run).performClick();
            TextView status = activity.findViewById(R.id.status_text);
            assertEquals("ready", status.getText().toString());
            assertTrue(activity.findViewById(R.id.btn_run).isEnabled());
        }
    }

    @Test
    public void sortControlOpensTheRankingProfilesAndAppliesOne() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            TextView sort = activity.findViewById(R.id.result_sort);
            assertEquals("SORT: FASTEST", sort.getText().toString());
            activity.findViewById(R.id.result_sort).performClick();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            android.app.Dialog latest = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue("the sort control must open a dialog",
                    latest instanceof androidx.appcompat.app.AlertDialog);
            androidx.appcompat.app.AlertDialog dialog =
                    (androidx.appcompat.app.AlertDialog) latest;
            int index = 0;
            com.onlyicing.dnsconsole.engine.RankProfile[] values =
                    com.onlyicing.dnsconsole.engine.RankProfile.values();
            for (int i = 0; i < values.length; i++) {
                if (values[i] == com.onlyicing.dnsconsole.engine.RankProfile.MOST_STABLE) {
                    index = i;
                }
            }
            dialog.getListView().performItemClick(null, index, index);
            assertEquals("SORT: " + com.onlyicing.dnsconsole.engine.RankProfile.MOST_STABLE.label
                    .toUpperCase(java.util.Locale.US), sort.getText().toString());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.result_empty).getVisibility());
        }
    }
}
