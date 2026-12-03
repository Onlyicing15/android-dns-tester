package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.MainActivity;
import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.Ranking;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.ResultRow;
import com.onlyicing.dnsconsole.engine.TargetService;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

/**
 * A dense metric line is only useful if it survives the settings people actually use.
 * On a 320 dp screen at the maximum text scale the strip must wrap, keep every token, and
 * leave the identity and country visible — not clip or ellipsise.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CompactRowLayoutTest {

    private static ResultRow data() {
        Resolver resolver = new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false);
        resolver.applyCountry("DE", "Germany", "high");
        ResultRow row = new ResultRow(resolver,
                new TargetService("t", "Test", "web", Arrays.asList("one.example"), 443),
                new ArrayList<>(Arrays.asList(10.0, 12.5, 14.0, 80.0)), 0, 1, 1,
                "203.0.113.9", Arrays.asList("one.example"));
        row.tcpMs = 8.4;
        Ranking.rank(Collections.singletonList(row));
        return row;
    }

    @Test
    public void theMetricStripWrapsInsteadOfClippingAtMaximumText() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontScale(UiSettings.FONT_SCALE_MAX);
        settings.setCategoryScale(UiSettings.SCALE_METRIC, 1.3f);

        ResultsAdapter adapter = new ResultsAdapter(new ResultsAdapter.OnRowClick() {
            @Override
            public void onClick(ResultsAdapter.Row row) {
            }
        });
        adapter.setSettings(settings);
        adapter.setRows(Collections.singletonList(new ResultsAdapter.Row(data(), 0)));

        RecyclerView parent = activity.findViewById(R.id.result_list);
        ResultsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
        adapter.onBindViewHolder(holder, 0);

        View item = holder.itemView;
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        item.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        item.layout(0, 0, width, item.getMeasuredHeight());

        TextView metrics = item.findViewById(R.id.result_metrics);
        Layout layout = metrics.getLayout();
        assertNotNull("the metric strip must be laid out", layout);
        assertTrue("the row must have height", item.getMeasuredHeight() > 0);
        assertTrue("the strip must not be clipped: " + metrics.getMeasuredHeight()
                        + " < " + metrics.getLineHeight(),
                metrics.getMeasuredHeight() >= metrics.getLineHeight());
        assertTrue("the strip must wrap on a narrow screen, lines=" + layout.getLineCount(),
                layout.getLineCount() > 1);
        assertEquals("the strip may grow to four lines", 4, metrics.getMaxLines());
        for (int i = 0; i < layout.getLineCount(); i++) {
            assertEquals("no ellipsis on line " + i, 0, layout.getEllipsisCount(i));
        }

        TextView country = item.findViewById(R.id.result_country_label);
        assertEquals("DE · high", country.getText().toString());
        assertTrue("the country must stay on screen", country.getMeasuredWidth() > 0);
        assertTrue("the score must stay on screen",
                item.findViewById(R.id.result_score).getMeasuredWidth() > 0);
        assertTrue("the resolver name must stay on screen",
                item.findViewById(R.id.result_name).getMeasuredWidth() > 0);

        ViewGroup.LayoutParams params = item.getLayoutParams();
        assertTrue("the row fits the screen width", params == null || params.width <= width);
    }

    @Test
    @Config(sdk = 33, qualifiers = "ar-rSA-w320dp-h640dp-xhdpi")
    public void rtlMirrorsTheFlagButKeepsTheAddressLtr() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals("this test must run in an RTL locale",
                View.LAYOUT_DIRECTION_RTL,
                activity.getResources().getConfiguration().getLayoutDirection());

        UiSettings settings = new UiSettings(activity);
        settings.reset();
        ResultsAdapter adapter = new ResultsAdapter(new ResultsAdapter.OnRowClick() {
            @Override
            public void onClick(ResultsAdapter.Row row) {
            }
        });
        adapter.setSettings(settings);
        adapter.setRows(Collections.singletonList(new ResultsAdapter.Row(data(), 0)));

        RecyclerView parent = activity.findViewById(R.id.result_list);
        ResultsAdapter.Holder holder = adapter.onCreateViewHolder(parent, 0);
        adapter.onBindViewHolder(holder, 0);

        View item = holder.itemView;
        // Resolves the children's text direction exactly as an RTL parent would.
        item.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        item.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        item.layout(0, 0, width, item.getMeasuredHeight());

        TextView ip = item.findViewById(R.id.result_ip);
        assertNotNull("the address must be laid out", ip.getLayout());
        assertTrue("the address view must declare LTR text direction",
                declaresLtrTextDirection());

        View flag = item.findViewById(R.id.result_country_flag);
        TextView country = item.findViewById(R.id.result_country_label);
        assertEquals("the fresh German row shows its flag", View.VISIBLE, flag.getVisibility());
        assertEquals("DE · high", country.getText().toString());
        assertTrue("in RTL the flag sits at the reading-order start of the code: flag="
                        + flag.getLeft() + " country=" + country.getLeft(),
                flag.getLeft() > country.getLeft());
    }

    /**
     * Robolectric resolves TextView text direction lazily and reports the default here, so
     * the declaration is checked in the layout the adapter inflates.
     */
    private static boolean declaresLtrTextDirection() {
        java.io.File layout = new java.io.File("src/main/res/layout/item_result.xml");
        if (!layout.isFile()) layout = new java.io.File("app/src/main/res/layout/item_result.xml");
        try {
            String xml = new String(java.nio.file.Files.readAllBytes(layout.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            int ip = xml.indexOf("@+id/result_ip");
            if (ip < 0) return false;
            int end = xml.indexOf('>', ip);
            return end > ip && xml.substring(ip, end).contains("android:textDirection=\"ltr\"");
        } catch (Exception e) {
            return false;
        }
    }
}
