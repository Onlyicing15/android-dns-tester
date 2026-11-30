package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The sw600dp/land workspace wrapper must expose the same ids and inflate cleanly. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w900dp-h600dp-land")
public class WideLayoutSmokeTest {

    @Test
    public void wideLayoutInflatesWithTheSameIds() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNotNull(activity.findViewById(R.id.workspace_test));
        assertNotNull(activity.findViewById(R.id.result_list));
        assertNotNull(activity.findViewById(R.id.metric_edge_value));
        assertEquals(View.VISIBLE, activity.findViewById(R.id.workspace_test).getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.workspace_ai).getVisibility());
    }
}
