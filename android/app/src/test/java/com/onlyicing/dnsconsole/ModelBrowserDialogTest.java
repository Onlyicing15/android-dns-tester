package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.engine.ModelCatalog;
import com.onlyicing.dnsconsole.engine.ModelCatalog.Model;
import com.onlyicing.dnsconsole.ui.ModelBrowserDialog;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The model browser used to crash as soon as its list bound a row: the item root was a plain
 * {@code View} that the holder cast to {@code ViewGroup} to attach the cells. Tapping FREE or
 * PAID re-laid the list, so that is where it surfaced. These tests lay the dialog out for real
 * (which binds rows) and exercise filtering, selection, refresh and malformed catalogs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class ModelBrowserDialogTest {

    private static Model model(String id, String name, double prompt, double completion) {
        String provider = id.indexOf('/') > 0 ? id.substring(0, id.indexOf('/')) : "";
        return new Model(id, name, provider, 8192, prompt, completion);
    }

    private static List<Model> catalog() {
        return new ArrayList<>(Arrays.asList(
                model("meta/llama-3-8b", "Llama 3 8B", 0, 0),
                model("mistral/mistral-7b", "Mistral 7B", 0, 0),
                model("openai/gpt-4o", "GPT-4o", 5, 15),
                model("anthropic/claude-3", "Claude 3", 3, 15)));
    }

    private static ModelBrowserDialog open(UiSettings settings,
                                           ModelBrowserDialog.Listener listener) {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        settings = settings == null ? new UiSettings(activity) : settings;
        ModelBrowserDialog dialog = new ModelBrowserDialog(activity, settings, "", "test-key",
                listener);
        dialog.show();
        layout(dialog);
        return dialog;
    }

    private static void layout(Dialog dialog) {
        View decor = dialog.getWindow().getDecorView();
        DisplayMetrics metrics = decor.getResources().getDisplayMetrics();
        decor.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels,
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static TextView find(View view, String text) {
        if (view instanceof TextView) {
            TextView candidate = (TextView) view;
            if (text.contentEquals(candidate.getText())) return candidate;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static RecyclerView recycler(View view) {
        if (view instanceof RecyclerView) return (RecyclerView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                RecyclerView found = recycler(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void click(Dialog dialog, String label) {
        TextView chip = find(dialog.getWindow().getDecorView(), label);
        assertNotNull("chip not found: " + label, chip);
        assertTrue("chip not clickable: " + label, chip.performClick());
        layout(dialog);
    }

    @Test
    public void freeAndPaidFiltersRenderRowsWithoutCrashing() {
        ModelBrowserDialog dialog = open(null, new ModelBrowserDialog.Listener() {
            @Override public void onSelect(String provider, String id, String name) { }
        });
        dialog.showCatalog(catalog(), null);
        layout(dialog);

        click(dialog, "FREE");
        List<Model> visible = dialog.visibleModels();
        assertEquals(2, visible.size());
        for (Model item : visible) assertTrue(item.id + " should be free", item.free);
        RecyclerView list = recycler(dialog.getWindow().getDecorView());
        assertNotNull(list);
        assertEquals("the free rows must actually be inflated", 2, list.getChildCount());

        click(dialog, "PAID");
        visible = dialog.visibleModels();
        assertEquals(2, visible.size());
        for (Model item : visible) assertFalse(item.id + " should be paid", item.free);
        assertEquals(2, recycler(dialog.getWindow().getDecorView()).getChildCount());

        click(dialog, "ALL");
        assertEquals(4, dialog.visibleModels().size());
        dialog.dismiss();
    }

    @Test
    public void tappingARowThenUseReturnsTheModel() {
        final AtomicReference<String> chosen = new AtomicReference<>();
        ModelBrowserDialog dialog = open(null, new ModelBrowserDialog.Listener() {
            @Override
            public void onSelect(String provider, String id, String name) {
                chosen.set(provider + "|" + id + "|" + name);
            }
        });
        dialog.showCatalog(catalog(), null);
        layout(dialog);

        click(dialog, "PAID");
        RecyclerView list = recycler(dialog.getWindow().getDecorView());
        assertNotNull(list);
        assertTrue("expected a bound row to tap", list.getChildCount() > 0);
        assertTrue("row click must be handled", list.getChildAt(0).performClick());
        layout(dialog);
        assertNotNull(dialog.selectedModel());
        assertFalse(dialog.selectedModel().free);

        click(dialog, "USE");
        assertEquals("anthropic|anthropic/claude-3|Claude 3", chosen.get());
    }

    @Test
    public void refreshKeepsTheActiveFilter() {
        ModelBrowserDialog dialog = open(null, new ModelBrowserDialog.Listener() {
            @Override public void onSelect(String provider, String id, String name) { }
        });
        dialog.showCatalog(catalog(), null);
        click(dialog, "FREE");
        assertEquals(2, dialog.visibleModels().size());

        // A refreshed catalog (as the fetch callback delivers it) must not reset the filter.
        dialog.showCatalog(catalog(), null);
        layout(dialog);
        assertEquals(2, dialog.visibleModels().size());
        for (Model item : dialog.visibleModels()) assertTrue(item.free);
        dialog.dismiss();
    }

    @Test
    public void failureAndEmptyCatalogAreShownWithoutRows() {
        ModelBrowserDialog dialog = open(null, new ModelBrowserDialog.Listener() {
            @Override public void onSelect(String provider, String id, String name) { }
        });
        dialog.showCatalog(new ArrayList<Model>(), "HTTP 502: upstream unavailable");
        layout(dialog);
        assertTrue(dialog.visibleModels().isEmpty());
        assertNull(dialog.selectedModel());
        TextView error = find(dialog.getWindow().getDecorView(), "HTTP 502: upstream unavailable");
        assertNotNull("the real fetch error must be visible", error);
        assertEquals(View.VISIBLE, error.getVisibility());
        dialog.dismiss();
    }

    @Test
    public void largeTextKeepsModelRowsReadable() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        settings.setFontScale(3f);
        ModelBrowserDialog dialog = open(settings, new ModelBrowserDialog.Listener() {
            @Override public void onSelect(String provider, String id, String name) { }
        });
        dialog.showCatalog(catalog(), null);
        layout(dialog);
        RecyclerView list = recycler(dialog.getWindow().getDecorView());
        assertNotNull(list);
        assertTrue(list.getChildCount() > 0);
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            assertTrue("rows must keep a usable height at 3x text", row.getMeasuredHeight() > 0);
            TextView name = find(row, dialog.visibleModels().get(i).name);
            assertNotNull("model name must stay visible at 3x text", name);
        }
        dialog.dismiss();
    }

    @Test
    public void malformedAndNullPricingNeverProduceBrokenLabels() {
        List<Model> parsed = ModelCatalog.parseModels("{\"data\":["
                + "{\"id\":\"a/one\",\"name\":null,\"pricing\":{}},"
                + "{\"id\":\"b/two\",\"pricing\":{\"prompt\":\"NaN\",\"completion\":\"\"}},"
                + "{\"id\":\"c/three\",\"context_length\":null,\"pricing\":null}]}");
        assertEquals(3, parsed.size());
        for (Model item : parsed) {
            assertNotNull(item.name);
            assertFalse("a name must never be the JSON null literal",
                    "null".equalsIgnoreCase(item.name));
            assertFalse(item.priceLabel().contains("NaN"));
            assertTrue(item.priceLabel().contains("free"));
        }
        assertTrue(ModelCatalog.parseModels("{\"data\":\"nope\"}").isEmpty());
        assertTrue(ModelCatalog.parseModels("not json at all").isEmpty());
        assertTrue(ModelCatalog.parseModels(null).isEmpty());
    }
}
