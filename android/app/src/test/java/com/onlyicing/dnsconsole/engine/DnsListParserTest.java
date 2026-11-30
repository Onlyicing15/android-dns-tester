package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/**
 * Covers the import paths a pasted or file-based DNS list goes through.
 * Runs under Robolectric so the JSON branch uses a real parser.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DnsListParserTest {

    private static DnsListParser.Result parse(String raw, DnsListParser.Format format) {
        return DnsListParser.parse(raw, format);
    }

    @Test
    public void autoDetectsJsonArray() {
        String raw = "[{\"name\":\"Cloudflare\",\"address\":\"1.1.1.1\"},"
                + "{\"name\":\"Quad9\",\"address\":\"9.9.9.9\"}]";
        DnsListParser.Result result = parse(raw, DnsListParser.Format.AUTO);
        assertEquals(2, result.entries.size());
        assertEquals("1.1.1.1", result.entries.get(0).address);
        assertTrue(result.invalid.isEmpty());
    }

    @Test
    public void csvHeaderMapsNameAddressAndProvider() {
        String raw = "name,address,provider\n"
                + "Cloudflare,1.1.1.1,Cloudflare\n"
                + "Google,8.8.8.8,Google\n";
        DnsListParser.Result result = parse(raw, DnsListParser.Format.CSV);
        assertEquals(2, result.entries.size());
        assertEquals("Cloudflare", result.entries.get(0).name);
        assertEquals("1.1.1.1", result.entries.get(0).address);
        assertEquals("Google", result.entries.get(1).provider);
    }

    @Test
    public void csvWithoutHeaderGuessesTheAddressColumn() {
        String raw = "Quad9,9.9.9.9\nCloudflare,1.0.0.1\n";
        DnsListParser.Result result = parse(raw, DnsListParser.Format.CSV);
        assertEquals(2, result.entries.size());
        assertEquals("9.9.9.9", result.entries.get(0).address);
        assertEquals("Quad9", result.entries.get(0).name);
    }

    @Test
    public void txtSkipsCommentsAndReportsDuplicates() {
        String raw = "# my list\n1.1.1.1\n1.1.1.1\n\n// also ignored\n8.8.8.8\n";
        DnsListParser.Result result = parse(raw, DnsListParser.Format.TXT);
        assertEquals(2, result.entries.size());
        assertEquals(1, result.duplicates);
        assertEquals(3, result.rowsSeen);
    }

    @Test
    public void invalidValuesAreReportedNotDroppedSilently() {
        String raw = "not-an-ip\n1.1.1.1\n999.1.1.1\n";
        DnsListParser.Result result = parse(raw, DnsListParser.Format.TXT);
        assertEquals(1, result.entries.size());
        assertEquals(2, result.invalid.size());
        assertTrue(result.invalid.contains("not-an-ip"));
        assertTrue(result.summary().contains("2 invalid"));
    }

    @Test
    public void largePasteIsParsedCompletely() {
        StringBuilder raw = new StringBuilder();
        for (int i = 1; i <= 2000; i++) {
            raw.append("10.").append(i / 250).append('.').append(i % 250).append(".1\n");
        }
        DnsListParser.Result result = parse(raw.toString(), DnsListParser.Format.TXT);
        assertEquals(2000, result.entries.size());
        assertTrue(result.invalid.isEmpty());
    }

    @Test
    public void ipv6LiteralsAreAcceptedAndCanonicalised() {
        assertTrue(DnsListParser.isIpLiteral("2606:4700:4700::1111"));
        assertNotNull(DnsListParser.canonicalIp("[2606:4700:4700::1111]"));
        assertEquals("1.1.1.1", DnsListParser.canonicalIp(" 1.1.1.1 "));
        assertEquals(null, DnsListParser.canonicalIp("1.1.1"));
        assertEquals(null, DnsListParser.canonicalIp("256.1.1.1"));
    }

    @Test
    public void dedupeKeepsFirstOccurrenceOrder() {
        List<DnsListParser.Entry> entries = Arrays.asList(
                new DnsListParser.Entry("A", "1.1.1.1", "x"),
                new DnsListParser.Entry("B", "8.8.8.8", "y"),
                new DnsListParser.Entry("C", "1.1.1.1", "z"));
        List<DnsListParser.Entry> unique = DnsListParser.dedupe(entries);
        assertEquals(2, unique.size());
        assertEquals("A", unique.get(0).name);
        assertEquals("B", unique.get(1).name);
    }
}
