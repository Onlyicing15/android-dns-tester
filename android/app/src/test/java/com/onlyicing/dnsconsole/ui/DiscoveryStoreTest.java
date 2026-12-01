package com.onlyicing.dnsconsole.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.DiscoverySpec;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.LinkedHashSet;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DiscoveryStoreTest {

    private DiscoveryStore store() {
        return new DiscoveryStore(org.robolectric.RuntimeEnvironment.getApplication());
    }

    @Test
    public void profilesRoundTripAndSurviveANewStore() {
        DiscoveryStore store = store();
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.RANDOM)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "GLOBAL")))
                .ranges("203.0.113.0/28")
                .exclusions("country:FR")
                .maxResolvers(55).perCountry(6).deepSamples(9)
                .seed(7L).build();
        assertTrue(store.saveProfile("Europe quick", spec));
        assertEquals(1, store.profiles().size());

        DiscoverySpec loaded = store().profiles().get("Europe quick");
        assertNotNull(loaded);
        assertEquals(spec.mode, loaded.mode);
        assertEquals(spec.rangesText, loaded.rangesText);
        assertEquals(spec.exclusionsText, loaded.exclusionsText);
        assertEquals(55, loaded.maxResolvers);
        assertEquals(6, loaded.perCountry);
        assertEquals(9, loaded.deepSamples);
        assertEquals(7L, loaded.seed);

        store.deleteProfile("Europe quick");
        assertTrue(store.profiles().isEmpty());
    }

    @Test
    public void lastPlanAndCountriesPersist() {
        DiscoveryStore store = store();
        DiscoverySpec spec = DiscoverySpec.builder().maxResolvers(12).build();
        store.saveLast(spec);
        assertEquals(12, store().last().maxResolvers);

        CountryVerdict verdict = CountryVerdict.unknown("192.0.2.1", "no source answered");
        store.record(verdict);
        DiscoveryStore reopened = store();
        assertNotNull(reopened.countries().get("192.0.2.1"));
        assertFalse(reopened.countries().get("192.0.2.1").known());
    }
}
