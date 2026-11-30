package com.onlyicing.dnsconsole.engine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses resolver lists from pasted text or an imported TXT, CSV or JSON file.
 *
 * <p>Only IP literals are accepted: the benchmark sends queries straight to the
 * address on port 53, so a hostname in a list would never be measured the way the
 * file implies. Invalid entries are returned to the caller verbatim so the UI can
 * report them, and duplicates are dropped by canonical address.</p>
 */
public final class DnsListParser {

    public enum Format { AUTO, TXT, CSV, JSON }

    public static final class Entry {
        public final String name;
        public final String address;
        public final String provider;

        public Entry(String name, String address, String provider) {
            this.name = name;
            this.address = address;
            this.provider = provider;
        }
    }

    public static final class Result {
        public final List<Entry> entries = new ArrayList<>();
        public final List<String> invalid = new ArrayList<>();
        public int duplicates;
        public int rowsSeen;

        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append(entries.size()).append(entries.size() == 1 ? " resolver" : " resolvers");
            if (duplicates > 0) sb.append(" · ").append(duplicates).append(" duplicate")
                    .append(duplicates == 1 ? "" : "s").append(" removed");
            if (!invalid.isEmpty()) sb.append(" · ").append(invalid.size()).append(" invalid");
            return sb.toString();
        }
    }

    private DnsListParser() {}

    public static Format formatForName(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".json")) return Format.JSON;
        if (name.endsWith(".csv")) return Format.CSV;
        if (name.endsWith(".txt")) return Format.TXT;
        return Format.AUTO;
    }

    public static Result parse(String raw, Format format) {
        Result result = new Result();
        if (raw == null) return result;
        String text = raw.replace("\uFEFF", "").trim();
        if (text.isEmpty()) return result;

        Format effective = format;
        if (effective == Format.AUTO) {
            char first = text.charAt(0);
            if (first == '[' || first == '{') effective = Format.JSON;
            else if (looksLikeCsv(text)) effective = Format.CSV;
            else effective = Format.TXT;
        }
        switch (effective) {
            case JSON:
                parseJson(text, result);
                break;
            case CSV:
                parseCsv(text, result);
                break;
            default:
                parseText(text, result);
                break;
        }
        return result;
    }

    private static boolean looksLikeCsv(String text) {
        String[] lines = text.split("\\r?\\n", 4);
        int commas = 0;
        int sampled = 0;
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            sampled++;
            if (line.indexOf(',') >= 0) commas++;
        }
        return sampled > 0 && commas >= Math.max(1, sampled - 1);
    }

    // ---------------------------------------------------------------- plain text

    private static void parseText(String text, Result result) {
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue;
            result.rowsSeen++;
            String[] tokens = line.split("[,;\\t ]+");
            List<String> ips = new ArrayList<>();
            List<String> words = new ArrayList<>();
            for (String token : tokens) {
                if (token.isEmpty()) continue;
                String canonical = canonicalIp(token);
                if (canonical != null) ips.add(canonical);
                else words.add(token);
            }
            if (ips.isEmpty()) {
                result.invalid.add(line);
                continue;
            }
            String name = join(words);
            for (String ip : ips) {
                add(result, name.isEmpty() ? ip : name, ip, words.isEmpty() ? "imported" : "imported");
            }
        }
    }

    // ---------------------------------------------------------------------- CSV

    private static void parseCsv(String text, Result result) {
        List<List<String>> rows = splitCsv(text);
        if (rows.isEmpty()) return;

        int addressCol = -1;
        int nameCol = -1;
        int providerCol = -1;
        int dataStart = 0;
        List<String> first = rows.get(0);
        if (isHeader(first)) {
            for (int i = 0; i < first.size(); i++) {
                String cell = first.get(i).trim().toLowerCase(Locale.ROOT);
                if (addressCol < 0 && (cell.equals("address") || cell.equals("ip") || cell.equals("server")
                        || cell.equals("resolver") || cell.equals("ipv4") || cell.equals("ipv6")
                        || cell.equals("host"))) {
                    addressCol = i;
                } else if (nameCol < 0 && (cell.equals("name") || cell.equals("label") || cell.equals("title"))) {
                    nameCol = i;
                } else if (providerCol < 0 && (cell.equals("provider") || cell.equals("group")
                        || cell.equals("operator") || cell.equals("owner"))) {
                    providerCol = i;
                }
            }
            dataStart = 1;
        }

        for (int r = dataStart; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (row.isEmpty()) continue;
            result.rowsSeen++;
            if (addressCol < 0) addressCol = guessAddressColumn(row);
            if (addressCol < 0) {
                result.invalid.add(join(row));
                continue;
            }
            String address = canonicalIp(row.get(addressCol));
            if (address == null) {
                result.invalid.add(join(row));
                continue;
            }
            String name = nameCol >= 0 && nameCol < row.size() ? row.get(nameCol).trim() : "";
            String provider = providerCol >= 0 && providerCol < row.size() ? row.get(providerCol).trim() : "";
            if (name.isEmpty()) {
                for (int i = 0; i < row.size(); i++) {
                    if (i == addressCol) continue;
                    String cell = row.get(i).trim();
                    if (!cell.isEmpty() && canonicalIp(cell) == null) {
                        name = cell;
                        break;
                    }
                }
            }
            add(result, name.isEmpty() ? address : name, address,
                    provider.isEmpty() ? "imported" : provider);
        }
    }

    private static boolean isHeader(List<String> cells) {
        for (String cell : cells) {
            String value = cell.trim().toLowerCase(Locale.ROOT);
            if (value.equals("address") || value.equals("ip") || value.equals("server")
                    || value.equals("resolver") || value.equals("ipv4") || value.equals("ipv6")
                    || value.equals("name") || value.equals("provider")) {
                return true;
            }
        }
        return false;
    }

    private static int guessAddressColumn(List<String> row) {
        for (int i = 0; i < row.size(); i++) {
            if (canonicalIp(row.get(i)) != null) return i;
        }
        return -1;
    }

    private static List<List<String>> splitCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        while (!rows.isEmpty() && join(rows.get(rows.size() - 1)).trim().isEmpty()) {
            rows.remove(rows.size() - 1);
        }
        return rows;
    }

    // --------------------------------------------------------------------- JSON

    private static void parseJson(String text, Result result) {
        try {
            JSONArray array = null;
            if (text.startsWith("[")) {
                array = new JSONArray(text);
            } else {
                JSONObject object = new JSONObject(text);
                for (String key : new String[]{"resolvers", "servers", "dns", "list", "items", "entries"}) {
                    JSONArray candidate = object.optJSONArray(key);
                    if (candidate != null) {
                        array = candidate;
                        break;
                    }
                }
            }
            if (array == null) {
                result.invalid.add("JSON has no resolvers array");
                return;
            }
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                if (item instanceof String) {
                    result.rowsSeen++;
                    String address = canonicalIp((String) item);
                    if (address == null) result.invalid.add((String) item);
                    else add(result, address, address, "imported");
                } else if (item instanceof JSONObject) {
                    result.rowsSeen++;
                    JSONObject object = (JSONObject) item;
                    String rawAddress = firstNonEmpty(object, "address", "ip", "server", "ipv4", "ipv6", "host");
                    String address = canonicalIp(rawAddress);
                    if (address == null) {
                        result.invalid.add(object.toString());
                        continue;
                    }
                    String name = firstNonEmpty(object, "name", "label", "title");
                    String provider = firstNonEmpty(object, "provider", "group", "operator", "owner");
                    add(result, name.isEmpty() ? address : name, address,
                            provider.isEmpty() ? "imported" : provider);
                } else if (item != null) {
                    result.rowsSeen++;
                    result.invalid.add(String.valueOf(item));
                }
            }
        } catch (Exception e) {
            result.invalid.add("JSON: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private static String firstNonEmpty(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = object.optString(key, "").trim();
            if (!value.isEmpty() && !"null".equalsIgnoreCase(value)) return value;
        }
        return "";
    }

    // ------------------------------------------------------------------ helpers

    private static void add(Result result, String name, String address, String provider) {
        String key = address.toLowerCase(Locale.ROOT);
        for (Entry existing : result.entries) {
            if (existing.address.toLowerCase(Locale.ROOT).equals(key)) {
                result.duplicates++;
                return;
            }
        }
        result.entries.add(new Entry(name.trim(), address, provider.trim()));
    }

    /**
     * Returns the canonical form of an IPv4/IPv6 literal, or null when the value
     * is not a literal. Hostnames never reach a DNS lookup here.
     */
    public static String canonicalIp(String value) {
        if (value == null) return null;
        String s = value.trim();
        if (s.length() >= 2 && s.charAt(0) == '[' && s.charAt(s.length() - 1) == ']') {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.isEmpty()) return null;
        if (s.indexOf(':') >= 0) {
            if (!s.matches("[0-9A-Fa-f:.]+")) return null;
            try {
                InetAddress address = InetAddress.getByName(s);
                if (address instanceof Inet6Address) return address.getHostAddress();
            } catch (Exception ignored) {
                return null;
            }
            return null;
        }
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return null;
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return null;
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) return null;
            }
            int value2 = Integer.parseInt(part);
            if (value2 > 255) return null;
            if (out.length() > 0) out.append('.');
            out.append(value2);
        }
        return out.toString();
    }

    public static boolean isIpLiteral(String value) {
        return canonicalIp(value) != null;
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(value.trim());
        }
        return sb.toString();
    }

    /** Deduplicates an arbitrary list of entries, preserving order. */
    public static List<Entry> dedupe(List<Entry> entries) {
        Map<String, Entry> map = new LinkedHashMap<>();
        for (Entry entry : entries) {
            String key = entry.address.toLowerCase(Locale.ROOT);
            if (!map.containsKey(key)) map.put(key, entry);
        }
        return new ArrayList<>(map.values());
    }
}
