package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DiscoveryPlannerTest {

    private static DiscoverySpec.Builder base() {
        return DiscoverySpec.builder()
                .countries(new LinkedHashSet<>(Arrays.asList("DE")))
                .maxResolvers(10)
                .perCountry(6)
                .rangeCandidates(5)
                .seed(42L);
    }

    @Test
    public void selectedOnlyKeepsTheChosenCountry() {
        DiscoverySpec spec = base().mode(DiscoverySpec.Mode.SELECTED_ONLY).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        assertFalse(plan.candidates.isEmpty());
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if (candidate.range == null) {
                assertEquals("DE", candidate.countryHint);
            }
        }
        boolean hasGerman = false;
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if ("Digitalcourage".equals(candidate.resolver.name)) hasGerman = true;
        }
        assertTrue("German seeds must be present", hasGerman);
    }

    @Test
    public void rangesAreSampledBoundedAndParsed() {
        DiscoverySpec spec = base().mode(DiscoverySpec.Mode.BALANCED)
                .countries(new LinkedHashSet<>(Arrays.asList("GLOBAL")))
                .maxResolvers(40).perCountry(40)
                .ranges("198.51.100.0/24\nnot-a-range\n2001:db8::/48")
                .build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        int fromRange = 0;
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if ("range".equals(candidate.origin)) fromRange++;
            assertTrue("plan must respect the cap", plan.candidates.size() <= 40);
        }
        assertTrue("ranges should contribute candidates", fromRange > 0);
        assertTrue(fromRange <= 2 * spec.rangeCandidates);
        assertEquals(1, plan.invalidRanges.size());
        assertEquals("not-a-range", plan.invalidRanges.get(0));
    }

    @Test
    public void ipv6RangesAreSkippedWhenDisabled() {
        DiscoverySpec spec = base().countries(new LinkedHashSet<>(Arrays.asList("GLOBAL")))
                .ranges("2001:db8::/48").includeIpv6(false).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            assertFalse("IPv6 off must not add v6 candidates",
                    candidate.resolver.address.contains(":"));
        }
        assertTrue(plan.notes.toString().contains("IPv6 range skipped"));
    }

    @Test
    public void exclusionsRemoveAddressesRangesAndCountries() {
        DiscoverySpec spec = base().mode(DiscoverySpec.Mode.BALANCED)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "FR")))
                .ranges("203.0.113.0/29")
                .rangeCandidates(8)
                .exclusions("185.95.218.42\n203.0.113.0/29\ncountry:FR")
                .maxResolvers(50).perCountry(50)
                .build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            assertFalse(candidate.resolver.address.equals("185.95.218.42"));
            assertFalse(candidate.resolver.address.startsWith("203.0.113."));
            assertFalse("FR excluded", "FR".equals(candidate.countryHint));
        }
        assertTrue(plan.excluded > 0);
    }

    @Test
    public void balancedModeSpreadsAcrossCountries() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.BALANCED)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "FR", "CH", "BR")))
                .perCountry(2).maxResolvers(10).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        Map<String, Integer> perGroup = new LinkedHashMap<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            perGroup.put(candidate.countryHint, perGroup.getOrDefault(candidate.countryHint, 0) + 1);
        }
        assertTrue(perGroup.size() >= 3);
        for (Integer count : perGroup.values()) assertTrue("per-country cap", count <= 2);
    }

    @Test
    public void randomModeIsDeterministicForOneSeedAndDiffersForAnother() {
        DiscoverySpec one = base().mode(DiscoverySpec.Mode.RANDOM).seed(11L).build();
        DiscoverySpec same = base().mode(DiscoverySpec.Mode.RANDOM).seed(11L).build();
        DiscoverySpec other = base().mode(DiscoverySpec.Mode.RANDOM).seed(12L).build();
        List<String> a = addresses(DiscoveryPlanner.plan(one, new CountryDirectory()));
        List<String> b = addresses(DiscoveryPlanner.plan(same, new CountryDirectory()));
        List<String> c = addresses(DiscoveryPlanner.plan(other, new CountryDirectory()));
        assertEquals(a, b);
        assertFalse(a.equals(c));
    }

    @Test
    public void adaptiveStartsWithASmallScreenPerCountryAndKeepsAPool() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.ADAPTIVE)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "FR", "CH", "BR", "US")))
                .perCountry(5).maxResolvers(30).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        assertFalse(plan.candidates.isEmpty());
        Set<String> groups = new HashSet<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) groups.add(candidate.countryHint);
        assertTrue("adaptive must cover several countries first: " + groups, groups.size() >= 4);
        assertTrue(plan.notes.toString().contains("adaptive"));
    }

    @Test
    public void refinePrioritisesPromisingCountriesWithoutStarvingTheRest() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.ADAPTIVE)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "FR", "BR", "US")))
                .perCountry(20).maxResolvers(80).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        Set<String> explored = new HashSet<>();
        Map<String, DiscoveryPlanner.CountryStat> stats = new LinkedHashMap<>();
        // Pretend one candidate per country was probed: DE fast, BR slow, FR failed.
        Set<String> sampledGroups = new HashSet<>(Arrays.asList("DE", "BR", "FR"));
        Set<String> firstSeen = new HashSet<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if (!sampledGroups.contains(candidate.countryHint)) continue;
            if (!firstSeen.add(candidate.countryHint)) continue;
            explored.add(candidate.key());
            if ("DE".equals(candidate.countryHint)) stat(stats, "DE").record(true, 8);
            if ("BR".equals(candidate.countryHint)) stat(stats, "BR").record(true, 180);
            if ("FR".equals(candidate.countryHint)) stat(stats, "FR").record(false, 0);
        }
        List<DiscoveryPlanner.Candidate> batch = DiscoveryPlanner.refine(spec, plan.candidates,
                explored, stats, 6);
        assertFalse(batch.isEmpty());
        int german = 0;
        int brazilian = 0;
        for (DiscoveryPlanner.Candidate candidate : batch) {
            if ("DE".equals(candidate.countryHint)) german++;
            if ("BR".equals(candidate.countryHint)) brazilian++;
        }
        assertTrue("fast country should drive the batch", german >= 1);
        assertTrue("slow country must still be explored", brazilian >= 1);
        Set<String> keys = new HashSet<>();
        for (DiscoveryPlanner.Candidate candidate : batch) assertTrue(keys.add(candidate.key()));
    }

    @Test
    public void refineAlwaysGivesAnUntestedCountrySlots() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.ADAPTIVE)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "FR", "BR")))
                .perCountry(20).maxResolvers(60).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        Set<String> explored = new HashSet<>();
        Map<String, DiscoveryPlanner.CountryStat> stats = new LinkedHashMap<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if ("DE".equals(candidate.countryHint)) {
                explored.add(candidate.key());
                stat(stats, "DE").record(true, 5);
            }
        }
        List<DiscoveryPlanner.Candidate> batch = DiscoveryPlanner.refine(spec, plan.candidates,
                explored, stats, 8);
        boolean hasOther = false;
        for (DiscoveryPlanner.Candidate candidate : batch) {
            if ("FR".equals(candidate.countryHint) || "BR".equals(candidate.countryHint)) hasOther = true;
        }
        assertTrue("untested countries must be explored", hasOther);
    }

    @Test
    public void manualEntriesAreAlwaysEligibleAndDeduplicated() {
        Resolver manual = new Resolver("My DNS", "192.0.2.53", "manual", false);
        DiscoverySpec spec = DiscoverySpec.builder()
                .countries(new LinkedHashSet<>(Arrays.asList("DE")))
                .manual(Arrays.asList(manual, manual))
                .maxResolvers(20).perCountry(10).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        int count = 0;
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if (candidate.resolver.address.equals("192.0.2.53")) count++;
        }
        assertEquals(1, count);
        assertEquals("manual", plan.candidates.get(0).origin);
    }

    @Test
    public void specJsonRoundTripKeepsEverythingThatMatters() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .mode(DiscoverySpec.Mode.COUNTRY_FIRST)
                .countries(new LinkedHashSet<>(Arrays.asList("DE", "GLOBAL")))
                .ranges("203.0.113.0/28")
                .exclusions("country:FR")
                .maxResolvers(42).perCountry(7).rangeCandidates(9)
                .screenSamples(2).deepSamples(7).includeIpv6(false)
                .detectCountries(false).seed(99L).build();
        DiscoverySpec restored = DiscoverySpec.fromJson(spec.toJson());
        assertEquals(spec.mode, restored.mode);
        assertEquals(spec.countries, restored.countries);
        assertEquals(spec.rangesText, restored.rangesText);
        assertEquals(spec.exclusionsText, restored.exclusionsText);
        assertEquals(42, restored.maxResolvers);
        assertEquals(7, restored.perCountry);
        assertEquals(9, restored.rangeCandidates);
        assertEquals(7, restored.deepSamples);
        assertFalse(restored.includeIpv6);
        assertFalse(restored.detectCountries);
        assertEquals(99L, restored.seed);
        assertEquals(spec.signature("t"), restored.signature("t"));
    }

    @Test
    public void emptyPlanExplainsWhy() {
        DiscoverySpec spec = DiscoverySpec.builder()
                .countries(new LinkedHashSet<>(Arrays.asList("ZZ")))
                .maxResolvers(5).build();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, new CountryDirectory());
        assertTrue(plan.candidates.isEmpty());
        assertTrue(plan.notes.toString().contains("empty"));
        assertNotNull(plan.notes);
    }

    private static DiscoveryPlanner.CountryStat stat(
            Map<String, DiscoveryPlanner.CountryStat> stats, String country) {
        DiscoveryPlanner.CountryStat stat = stats.get(country);
        if (stat == null) {
            stat = new DiscoveryPlanner.CountryStat(country);
            stats.put(country, stat);
        }
        return stat;
    }

    private static List<String> addresses(DiscoveryPlanner.Plan plan) {
        List<String> out = new ArrayList<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) out.add(candidate.resolver.address);
        return out;
    }
}
