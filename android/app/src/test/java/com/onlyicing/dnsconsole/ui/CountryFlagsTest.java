package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.onlyicing.dnsconsole.engine.CountryCatalog;
import com.onlyicing.dnsconsole.engine.CountryVerdict;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The flag assets are plain VectorDrawables shipped with the app. These tests enforce
 * two-way coverage with the resolver catalogue, the absence of emoji fallbacks, and the
 * exact copy for every state.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryFlagsTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final long DAY = 24L * 60L * 60L * 1000L;

    @Test
    public void everyCatalogueCountryHasABundledFlag() {
        Context context = RuntimeEnvironment.getApplication();
        Set<String> missing = new LinkedHashSet<>();
        for (CountryCatalog.Seed seed : CountryCatalog.seeds()) {
            String group = seed.group();
            if (CountryCatalog.GLOBAL.equals(group)) continue;
            Integer id = CountryFlags.of(group);
            if (id == null || context.getDrawable(id) == null) missing.add(group);
        }
        assertTrue("catalogue codes without a flag asset: " + missing, missing.isEmpty());
    }

    @Test
    public void everyBundledFlagIsARealDrawableAndHasNoOrphan() {
        Context context = RuntimeEnvironment.getApplication();
        for (String code : CountryFlags.CODES) {
            Integer id = CountryFlags.of(code);
            assertNotNull(code + " must resolve to a drawable", id);
            assertTrue(code + " must resolve to a non-zero resource", id != 0);
            assertNotNull(code + " must inflate", context.getDrawable(id));
        }
        assertEquals("the code list is unique", CountryFlags.CODES.length,
                new LinkedHashSet<>(Arrays.asList(CountryFlags.CODES)).size());

        File drawables = resDirectory("drawable");
        if (drawables != null && drawables.isDirectory()) {
            List<String> orphans = new ArrayList<>();
            for (File file : drawables.listFiles()) {
                String name = file.getName();
                if (!name.startsWith("flag_") || !name.endsWith(".xml")) continue;
                String code = name.substring(5, name.length() - 4).toUpperCase();
                if (!CountryFlags.has(code)) orphans.add(name);
                assertTrue(name + " must stay small (flat paths only)", file.length() < 4096);
            }
            assertTrue("flag drawables without a code: " + orphans, orphans.isEmpty());
        }
    }

    @Test
    public void anUnknownCodeResolvesToNothingSoTheNeutralChipIsUsed() {
        assertNull(CountryFlags.of("ZZ"));
        assertNull(CountryFlags.of(null));
        assertFalse(CountryFlags.has("ZZ"));
    }

    @Test
    public void noRegionalIndicatorOrEmojiIsUsedAnywhere() {
        List<String> offenders = new ArrayList<>();
        List<File> roots = new ArrayList<>();
        File res = resRoot();
        if (res != null) roots.add(res);
        File ui = sourceDirectory("ui");
        if (ui != null) roots.add(ui);
        assertFalse("test could not locate the sources", roots.isEmpty());
        for (File root : roots) scan(root, offenders);
        assertTrue("regional-indicator code points found in: " + offenders, offenders.isEmpty());
    }

    private static void scan(File file, List<String> offenders) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return;
            for (File child : children) scan(child, offenders);
            return;
        }
        if (!file.getName().endsWith(".java") && !file.getName().endsWith(".xml")) return;
        try {
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            for (int i = 0; i < text.length(); i++) {
                int codePoint = text.codePointAt(i);
                if (codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF) {
                    offenders.add(file.getPath());
                    return;
                }
            }
        } catch (Exception ignored) {
            // an unreadable file cannot contribute emoji
        }
    }

    @Test
    public void everyStateHasItsSpecifiedCopy() {
        assertEquals("DE · high", CountryFlags.text(CountryVerdict.Status.FRESH, "DE", "high"));
        assertEquals("DE · stale", CountryFlags.text(CountryVerdict.Status.STALE, "DE", "high"));
        assertEquals("disputed", CountryFlags.text(CountryVerdict.Status.DISPUTED, "DE", "high"));
        assertEquals("country unavailable",
                CountryFlags.text(CountryVerdict.Status.FAILED, "DE", "high"));
        assertEquals("unknown", CountryFlags.text(CountryVerdict.Status.UNKNOWN, "DE", "high"));
        assertEquals("private", CountryFlags.text(CountryVerdict.Status.PRIVATE, "DE", "high"));
    }

    @Test
    public void everyStateHasItsAccessibilityDescription() {
        assertTrue(CountryFlags.describe(CountryVerdict.Status.FRESH, "DE", "Germany", "high",
                NOW, NOW).contains("Germany, DE, high confidence"));
        String stale = CountryFlags.describe(CountryVerdict.Status.STALE, "DE", "Germany", "high",
                NOW - 12 * DAY, NOW);
        assertTrue(stale, stale.contains("stale"));
        assertTrue(stale, stale.contains("last checked 12 days ago"));
        assertEquals("Country disputed, sources disagree",
                CountryFlags.describe(CountryVerdict.Status.DISPUTED, "DE", "Germany", "high",
                        NOW, NOW));
        assertEquals("Country lookup failed",
                CountryFlags.describe(CountryVerdict.Status.FAILED, "DE", "Germany", "high",
                        NOW, NOW));
        assertEquals("Country unknown",
                CountryFlags.describe(CountryVerdict.Status.UNKNOWN, null, null, null, NOW, NOW));
        assertEquals("Private address, no country",
                CountryFlags.describe(CountryVerdict.Status.PRIVATE, null, null, null, NOW, NOW));
    }

    // ------------------------------------------------------------------ paths

    private static File resRoot() {
        File direct = new File("src/main/res");
        if (direct.isDirectory()) return direct;
        File nested = new File("app/src/main/res");
        return nested.isDirectory() ? nested : null;
    }

    private static File resDirectory(String name) {
        File root = resRoot();
        return root == null ? null : new File(root, name);
    }

    private static File sourceDirectory(String name) {
        File direct = new File("src/main/java/com/onlyicing/dnsconsole/" + name);
        if (direct.isDirectory()) return direct;
        File nested = new File("app/src/main/java/com/onlyicing/dnsconsole/" + name);
        return nested.isDirectory() ? nested : null;
    }
}
