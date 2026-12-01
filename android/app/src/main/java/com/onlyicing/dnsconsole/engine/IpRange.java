package com.onlyicing.dnsconsole.engine;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One inclusive IP range, built from CIDR notation ({@code 10.0.0.0/24},
 * {@code 2001:db8::/48}) or a start/end pair ({@code 10.0.0.10-10.0.0.20}).
 *
 * <p>Ranges are never enumerated. A /8 IPv4 block or any IPv6 prefix is far too large
 * for that, so candidates are drawn at deterministic, evenly spread offsets derived
 * from a run seed. The same seed always produces the same addresses, which makes a
 * scan reproducible, and a different seed explores a different slice.</p>
 */
public final class IpRange {

    public final int family;
    public final BigInteger start;
    public final BigInteger end;

    private IpRange(int family, BigInteger start, BigInteger end) {
        this.family = family;
        this.start = start;
        this.end = end;
    }

    /** Parses a single address, a CIDR block or a {@code start-end} pair. Null when invalid. */
    public static IpRange parse(String text) {
        if (text == null) return null;
        String value = text.trim();
        if (value.isEmpty()) return null;
        int slash = value.indexOf('/');
        if (slash > 0) {
            BigInteger base = addressToBig(value.substring(0, slash));
            if (base == null) return null;
            int bits = base.bitLength() > 32 || value.substring(0, slash).indexOf(':') >= 0 ? 128 : 32;
            int prefix;
            try {
                prefix = Integer.parseInt(value.substring(slash + 1).trim());
            } catch (Exception e) {
                return null;
            }
            if (prefix < 0 || prefix > bits) return null;
            int hostBits = bits - prefix;
            BigInteger mask = BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
                    .xor(BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE));
            BigInteger network = base.and(mask);
            BigInteger last = network.add(BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE));
            return new IpRange(bits == 32 ? 4 : 6, network, last);
        }
        int dash = value.indexOf('-');
        if (dash > 0) {
            BigInteger from = addressToBig(value.substring(0, dash));
            BigInteger to = addressToBig(value.substring(dash + 1));
            if (from == null || to == null) return null;
            if (from.bitLength() > 32 || to.bitLength() > 32) {
                if (from.compareTo(MAX_V6) > 0 || to.compareTo(MAX_V6) > 0) return null;
                if (from.compareTo(MAX_V4) <= 0 || to.compareTo(MAX_V4) <= 0) return null;
                return new IpRange(6, from.min(to), from.max(to));
            }
            return new IpRange(4, from.min(to), from.max(to));
        }
        BigInteger single = addressToBig(value);
        if (single == null) return null;
        return new IpRange(single.bitLength() > 32 ? 6 : 4, single, single);
    }

    private static final BigInteger MAX_V4 = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
    private static final BigInteger MAX_V6 = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE);

    public static IpRange of(int family, BigInteger start, BigInteger end) {
        return new IpRange(family, start, end);
    }

    public BigInteger size() {
        return end.subtract(start).add(BigInteger.ONE);
    }

    public boolean contains(String address) {
        BigInteger value = addressToBig(address);
        return value != null && value.bitLength() <= (family == 4 ? 32 : 128)
                && value.compareTo(start) >= 0 && value.compareTo(end) <= 0;
    }

    public boolean contains(BigInteger value) {
        return value != null && value.compareTo(start) >= 0 && value.compareTo(end) <= 0;
    }

    /**
     * Draws at most {@code count} distinct addresses. Spread is even across the range
     * with a seeded offset so repeated scans of a huge block cover different parts of it
     * while a resumed scan with the same seed repeats exactly.
     */
    public List<String> sample(int count, long seed) {
        List<String> out = new ArrayList<>();
        if (count <= 0) return out;
        BigInteger span = size();
        int take = (int) Math.min((long) count, span.min(BigInteger.valueOf(count)).longValue());
        if (span.compareTo(BigInteger.valueOf(count)) < 0) take = span.intValue();
        Set<BigInteger> picked = new LinkedHashSet<>();
        BigInteger slice = span.divide(BigInteger.valueOf(Math.max(1, take)));
        if (slice.signum() <= 0) slice = BigInteger.ONE;
        long salt = mix(seed);
        for (int i = 0; i < take; i++) {
            BigInteger slot = start.add(slice.multiply(BigInteger.valueOf(i)));
            BigInteger jitter = BigInteger.valueOf(Math.floorMod(mix(salt + i * 0x9E3779B97F4A7C15L), 1_000_003L))
                    .mod(slice);
            BigInteger candidate = slot.add(jitter);
            if (candidate.compareTo(end) > 0) candidate = start.add(candidate.subtract(start).mod(span));
            int guard = 0;
            while (picked.contains(candidate) && guard++ < 64) {
                candidate = candidate.add(BigInteger.ONE);
                if (candidate.compareTo(end) > 0) candidate = start;
            }
            picked.add(candidate);
            out.add(toIp(family, candidate));
        }
        return out;
    }

    public String describe() {
        if (start.equals(end)) return toIp(family, start);
        BigInteger span = size();
        if (family == 4) {
            int hostBits = 32 - span.subtract(BigInteger.ONE).bitLength();
            BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE)
                    .xor(BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE));
            if (start.and(mask).equals(start)) {
                return toIp(4, start) + "/" + (32 - hostBits);
            }
        }
        return toIp(family, start) + "-" + toIp(family, end);
    }

    @Override
    public String toString() {
        return describe();
    }

    // ------------------------------------------------------------------ addresses

    public static BigInteger addressToBig(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1).trim();
        }
        int zone = value.indexOf('%');
        if (zone > 0) value = value.substring(0, zone);
        if (value.isEmpty()) return null;
        return value.indexOf(':') >= 0 ? parseV6(value) : parseV4(value);
    }

    public static String normalizeAddress(String raw) {
        BigInteger value = addressToBig(raw);
        if (value == null) return null;
        return toIp(value.bitLength() > 32 ? 6 : 4, value);
    }

    private static BigInteger parseV4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) return null;
        BigInteger out = BigInteger.ZERO;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return null;
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) return null;
            }
            int octet;
            try {
                octet = Integer.parseInt(part);
            } catch (Exception e) {
                return null;
            }
            if (octet > 255) return null;
            out = out.shiftLeft(8).or(BigInteger.valueOf(octet));
        }
        return out;
    }

    private static BigInteger parseV6(String value) {
        if (value.isEmpty() || value.length() > 45) return null;
        String text = value.toLowerCase(Locale.ROOT);
        int doubleColon = text.indexOf("::");
        if (doubleColon != text.lastIndexOf("::")) return null;
        List<Integer> left = groups(text.substring(0, doubleColon < 0 ? text.length() : doubleColon));
        if (left == null) return null;
        List<Integer> right = doubleColon < 0 ? new ArrayList<Integer>()
                : groups(text.substring(doubleColon + 2));
        if (right == null) return null;
        int missing = 8 - left.size() - right.size();
        if (doubleColon < 0 ? missing != 0 : missing < 1) return null;
        List<Integer> all = new ArrayList<>(left);
        for (int i = 0; i < missing; i++) all.add(0);
        all.addAll(right);
        if (all.size() != 8) return null;
        BigInteger out = BigInteger.ZERO;
        for (int group : all) {
            out = out.shiftLeft(16).or(BigInteger.valueOf(group & 0xFFFF));
        }
        return out;
    }

    private static List<Integer> groups(String section) {
        List<Integer> out = new ArrayList<>();
        if (section.isEmpty()) return out;
        String[] parts = section.split(":", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty()) return null;
            if (part.indexOf('.') >= 0) {
                if (i != parts.length - 1) return null;
                BigInteger v4 = parseV4(part);
                if (v4 == null) return null;
                int high = v4.shiftRight(16).intValue();
                out.add(high);
                out.add(v4.and(BigInteger.valueOf(0xFFFF)).intValue());
                continue;
            }
            if (part.length() > 4) return null;
            int value = 0;
            for (int c = 0; c < part.length(); c++) {
                int digit = Character.digit(part.charAt(c), 16);
                if (digit < 0) return null;
                value = (value << 4) | digit;
            }
            out.add(value);
        }
        return out;
    }

    public static String toIp(int family, BigInteger value) {
        if (family == 4) {
            StringBuilder sb = new StringBuilder();
            for (int shift = 24; shift >= 0; shift -= 8) {
                if (sb.length() > 0) sb.append('.');
                sb.append(value.shiftRight(shift).and(BigInteger.valueOf(0xFF)).intValue());
            }
            return sb.toString();
        }
        int[] g = new int[8];
        for (int i = 7; i >= 0; i--) {
            g[i] = value.and(BigInteger.valueOf(0xFFFF)).intValue();
            value = value.shiftRight(16);
        }
        int bestAt = -1;
        int bestLen = 1;
        int runAt = -1;
        int runLen = 0;
        for (int i = 0; i < 8; i++) {
            if (g[i] == 0) {
                if (runAt < 0) runAt = i;
                runLen++;
                if (runLen > bestLen) {
                    bestLen = runLen;
                    bestAt = runAt;
                }
            } else {
                runAt = -1;
                runLen = 0;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (bestAt >= 0 && i == bestAt) {
                sb.append("::");
                i += bestLen - 1;
                continue;
            }
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ':') sb.append(':');
            sb.append(Integer.toHexString(g[i]));
        }
        return sb.toString();
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }
}
