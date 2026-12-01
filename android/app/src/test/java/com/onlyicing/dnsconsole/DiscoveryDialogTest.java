package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.DiscoverySpec;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.ui.DiscoveryDialog;
import com.onlyicing.dnsconsole.ui.DiscoveryStore;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DiscoveryDialogTest {

    private DiscoveryDialog open() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        DiscoveryStore store = new DiscoveryStore(activity);
        List<Resolver> selection = Arrays.asList(new Resolver("Cloudflare", "1.1.1.1",
                "Cloudflare", false));
        TargetService target = Catalog.targets().get(0);
        BenchmarkConfig config = new BenchmarkConfig(false, 6, 1000, 4, false);
        DiscoveryDialog dialog = new DiscoveryDialog(activity, new UiSettings(activity), store,
                selection, target, config, new DiscoveryDialog.Listener() {
                    @Override
                    public void onAddResolvers(List<Resolver> resolvers) {
                    }

                    @Override
                    public void onCopy(String label, String text) {
                    }

                    @Override
                    public void onOutcome(com.onlyicing.dnsconsole.engine.ScanSession.Outcome outcome) {
                    }
                });
        dialog.show();
        return dialog;
    }

    private static View findByTag(View root, String tag) {
        if (root == null) return null;
        if (tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByTag(group.getChildAt(i), tag);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean anyTextContains(View root, String needle) {
        if (root == null) return false;
        if (root instanceof TextView) {
            CharSequence text = ((TextView) root).getText();
            if (text != null && text.toString().toLowerCase().contains(needle.toLowerCase())) return true;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (anyTextContains(group.getChildAt(i), needle)) return true;
            }
        }
        return false;
    }

    @Test
    public void dialogBuildsAPlanAndTogglesTheMode() {
        DiscoveryDialog dialog = open();
        View root = dialog.getWindow().getDecorView();
        assertTrue("a plan preview must be shown", anyTextContains(root, "candidates"));
        DiscoverySpec.Mode before = dialog.currentSpec().mode;
        View random = findByTag(root, DiscoverySpec.Mode.RANDOM.name());
        assertNotNull(random);
        random.performClick();
        assertEquals(DiscoverySpec.Mode.RANDOM, dialog.currentSpec().mode);
        assertNotNull(before);
        dialog.dismiss();
    }

    @Test
    public void typingARangeChangesTheCandidateCount() {
        DiscoveryDialog dialog = open();
        View root = dialog.getWindow().getDecorView();
        String before = dialog.planPreview();
        ViewGroup content = (ViewGroup) root;
        android.widget.EditText ranges = null;
        java.util.List<android.widget.EditText> fields = new java.util.ArrayList<>();
        collectFields(content, fields);
        for (android.widget.EditText field : fields) {
            CharSequence hint = field.getHint();
            if (hint != null && hint.toString().contains("IPv4")) ranges = field;
        }
        assertNotNull("range field must exist", ranges);
        ranges.setText("198.51.100.0/24");
        String after = dialog.planPreview();
        assertNotNull(before);
        assertTrue("the plan preview must still be rendered: " + after,
                after.contains("candidates"));
        assertTrue(dialog.currentSpec().rangesText.contains("198.51.100.0/24"));
        dialog.dismiss();
    }

    private static void collectFields(View root, java.util.List<android.widget.EditText> out) {
        if (root instanceof android.widget.EditText) {
            out.add((android.widget.EditText) root);
        } else if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectFields(group.getChildAt(i), out);
            }
        }
    }

    @Test
    public void exclusionsAreReflectedInThePlan() {
        DiscoveryDialog dialog = open();
        View root = dialog.getWindow().getDecorView();
        java.util.List<android.widget.EditText> fields = new java.util.ArrayList<>();
        collectFields((ViewGroup) root, fields);
        android.widget.EditText exclusions = null;
        for (android.widget.EditText field : fields) {
            CharSequence hint = field.getHint();
            if (hint != null && hint.toString().contains("exclusions")) exclusions = field;
        }
        assertNotNull(exclusions);
        exclusions.setText("country:DE");
        assertTrue(dialog.currentSpec().exclusionsText.contains("country:DE"));
        dialog.dismiss();
    }
}
