package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.Resolver;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The six flag states, including the rule that only fresh and stale may draw an image. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CountryFlagViewTest {

    private static final long NOW = 1_700_000_000_000L;

    private CountryFlagView view() {
        return new CountryFlagView(RuntimeEnvironment.getApplication());
    }

    @Test
    public void aFreshCountryDrawsItsBundledFlagAtFullOpacity() {
        CountryFlagView flag = view();
        flag.bind(CountryVerdict.Status.FRESH, "DE", "Germany", "high", NOW);

        assertTrue(flag.showsFlag());
        assertEquals(1f, flag.getAlpha(), 0.001f);
        assertNotNull(flag.getDrawable());
        String description = String.valueOf(flag.getContentDescription());
        assertTrue(description, description.contains("Germany"));
        assertTrue(description, description.contains("DE"));
        assertTrue(description, description.contains("high confidence"));
    }

    @Test
    public void aStaleCountryKeepsItsFlagDimmedAndSaysStale() {
        CountryFlagView flag = view();
        flag.bind(CountryVerdict.Status.STALE, "DE", "Germany", "high", NOW);

        assertTrue(flag.showsFlag());
        assertEquals(CountryFlagView.STALE_ALPHA, flag.getAlpha(), 0.001f);
        assertTrue(String.valueOf(flag.getContentDescription())
                .contains("stale"));
    }

    @Test
    public void everyUndisplayableStateDrawsNoFlagAtAll() {
        CountryVerdict.Status[] states = {
                CountryVerdict.Status.DISPUTED,
                CountryVerdict.Status.FAILED,
                CountryVerdict.Status.UNKNOWN,
                CountryVerdict.Status.PRIVATE
        };
        for (CountryVerdict.Status state : states) {
            CountryFlagView flag = view();
            flag.bind(state, "DE", "Germany", "high", NOW);
            assertFalse(state + " must not draw a flag", flag.showsFlag());
            assertNull(state + " must not keep an image", flag.getDrawable());
        }
    }

    @Test
    public void aFreshCodeWithoutAnAssetFallsBackToTheNeutralChip() {
        CountryFlagView flag = view();
        flag.bind(CountryVerdict.Status.FRESH, "ZZ", "Unknown", "high", NOW);
        assertFalse(flag.showsFlag());
        assertNull(flag.getDrawable());
    }

    @Test
    public void bindingAResolverReadsItsAppliedState() {
        Resolver resolver = new Resolver("One", "1.1.1.1", "test", false);
        resolver.applyCountryState("FR", "France", "medium", Resolver.STATUS_FRESH, null);
        resolver.countryCheckedAt = NOW;
        CountryFlagView flag = view();
        flag.bind(resolver);
        assertTrue(flag.showsFlag());

        Resolver stale = new Resolver("Two", "8.8.8.8", "test", false);
        stale.applyCountryState("FR", "France", "medium", Resolver.STATUS_STALE, null);
        CountryFlagView staleFlag = view();
        staleFlag.bind(stale);
        assertTrue("a stale record keeps its last known flag", staleFlag.showsFlag());
        assertEquals(CountryFlagView.STALE_ALPHA, staleFlag.getAlpha(), 0.001f);

        Resolver disputed = new Resolver("Three", "9.9.9.9", "test", false);
        disputed.applyCountryState("FR", "France", "low", Resolver.STATUS_DISPUTED, null);
        CountryFlagView disputedFlag = view();
        disputedFlag.bind(disputed);
        assertFalse("a dispute never borrows the previous flag", disputedFlag.showsFlag());
    }
}
