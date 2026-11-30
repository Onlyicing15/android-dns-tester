package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.onlyicing.dnsconsole.ui.SettingsDialog;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

/** Drives the real customization dialog and checks every choice is persisted and applied. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class CustomizationInteractionTest {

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

    private static void click(View root, String text) {
        TextView view = find(root, text);
        assertNotNull("chip not found: " + text, view);
        assertTrue("chip not clickable: " + text, view.performClick());
    }

    @Test
    public void everyAppearanceChoiceIsPersistedAndReported() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        UiSettings settings = new UiSettings(activity);
        settings.reset();
        final AtomicInteger changes = new AtomicInteger();
        SettingsDialog dialog = new SettingsDialog(activity, settings, new SettingsDialog.Listener() {
            @Override
            public void onAppearanceChanged() {
                changes.incrementAndGet();
            }
        });
        dialog.show();
        View root = dialog.findViewById(R.id.settings_root);
        assertNotNull(root);

        click(root, "forest");
        assertEquals(UiSettings.THEME_FOREST, settings.theme());

        click(root, "rings");
        assertEquals("rings", settings.iconStyle());

        click(root, "off");
        assertEquals("off", settings.animation());
        assertEquals(0L, settings.animationDuration());

        click(root, "Serif");
        assertEquals("serif", settings.fontFamily());

        click(root, "rtl");
        assertEquals("rtl", settings.rtlMode());
        assertTrue(settings.isRtl());

        assertTrue("each change must notify the Activity", changes.get() >= 5);
        // The live preview renders Persian and Arabic samples in the chosen font.
        assertNotNull(find(root, "\u062c\u0633\u062a\u062c\u0648\u06cc \u0633\u0631\u06cc\u0639\u200c\u062a\u0631\u06cc\u0646 DNS"));
        dialog.dismiss();

        UiSettings reloaded = new UiSettings(activity);
        assertEquals(UiSettings.THEME_FOREST, reloaded.theme());
        assertEquals("rings", reloaded.iconStyle());
        assertEquals("off", reloaded.animation());
        assertEquals("serif", reloaded.fontFamily());
        assertEquals("rtl", reloaded.rtlMode());
    }
}
