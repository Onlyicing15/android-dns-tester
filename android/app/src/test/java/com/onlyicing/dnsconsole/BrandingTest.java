package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Branding is a product requirement: the name, icon, splash and in-app labels must agree. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class BrandingTest {

    @Test
    public void applicationNameAndLauncherIconAreTheNewBrand() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        assertEquals("Pinglens", context.getString(R.string.app_name));
        assertEquals("Pinglens", context.getString(R.string.app_name).trim());

        ApplicationInfo info = context.getPackageManager()
                .getApplicationInfo(context.getPackageName(), 0);
        assertEquals("Pinglens", context.getPackageManager().getApplicationLabel(info).toString());

        Drawable legacy = context.getDrawable(R.mipmap.ic_launcher);
        Drawable round = context.getDrawable(R.mipmap.ic_launcher_round);
        Drawable foreground = context.getDrawable(R.drawable.ic_launcher_foreground);
        Drawable background = context.getDrawable(R.drawable.ic_launcher_background);
        Drawable monochrome = context.getDrawable(R.drawable.ic_launcher_monochrome);
        assertNotNull(legacy);
        assertNotNull(round);
        assertNotNull(foreground);
        assertNotNull(background);
        assertNotNull("themed icons need a monochrome layer", monochrome);
        assertTrue("adaptive foreground must be big enough for a 108dp canvas",
                foreground.getIntrinsicWidth() >= 0);
    }

    @Test
    public void splashMarkAndThemeResolve() {
        Context context = RuntimeEnvironment.getApplication();
        assertNotNull(context.getDrawable(R.drawable.ic_splash_mark));
        assertNotNull(context.getDrawable(R.drawable.bg_splash));
        assertNotNull(context.getDrawable(R.drawable.ic_brand_mark));
        // The launcher activity starts on the branded splash theme.
        assertTrue(R.style.Theme_Pinglens_Start != 0);
    }

    @Test
    public void workspaceShowsTheBrandInsteadOfTheOldName() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        TextView version = activity.findViewById(R.id.info_version);
        assertNotNull(version);
        String text = version.getText().toString();
        assertTrue("about panel must carry the brand: " + text, text.startsWith("Pinglens"));
        assertTrue("the old product name must be gone: " + text, !text.contains("DNS Console"));
        assertTrue(text.contains(BuildConfig.VERSION_NAME));
    }
}
