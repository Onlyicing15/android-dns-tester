package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.onlyicing.dnsconsole.engine.Resolver;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Local library of resolvers: imported/custom entries, favorites and saved collections. */
public final class ResolverStore {

    private static final String PREFS = "dns_console_lists";
    private static final int MAX_COLLECTIONS = 24;

    private final SharedPreferences prefs;

    public ResolverStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Resolver> custom() {
        return parseList(prefs.getString("custom", "[]"));
    }

    public void setCustom(List<Resolver> resolvers) {
        prefs.edit().putString("custom", toJson(resolvers)).apply();
    }

    public Set<String> hidden() {
        return new LinkedHashSet<>(prefs.getStringSet("hidden", Collections.<String>emptySet()));
    }

    public void setHidden(Set<String> addresses) {
        prefs.edit().putStringSet("hidden", new HashSet<>(addresses)).apply();
    }

    public Set<String> favorites() {
        return new LinkedHashSet<>(prefs.getStringSet("favorites", Collections.<String>emptySet()));
    }

    public boolean isFavorite(String address) {
        return favorites().contains(normalize(address));
    }

    public void setFavorites(Set<String> addresses) {
        Set<String> clean = new HashSet<>();
        for (String value : addresses) clean.add(normalize(value));
        prefs.edit().putStringSet("favorites", clean).apply();
    }

    public void toggleFavorite(String address) {
        Set<String> favorites = favorites();
        String key = normalize(address);
        if (!favorites.remove(key)) favorites.add(key);
        prefs.edit().putStringSet("favorites", new HashSet<>(favorites)).apply();
    }

    public Set<String> selection() {
        Set<String> stored = prefs.getStringSet("selection", null);
        if (stored == null) return null;
        Set<String> out = new LinkedHashSet<>();
        for (String value : stored) out.add(normalize(value));
        return out;
    }

    public void setSelection(Set<String> addresses) {
        Set<String> clean = new HashSet<>();
        for (String value : addresses) clean.add(normalize(value));
        prefs.edit().putStringSet("selection", clean).apply();
    }

    public Map<String, List<Resolver>> collections() {
        Map<String, List<Resolver>> out = new LinkedHashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString("collections", "{}"));
            JSONArray names = root.names();
            if (names == null) return out;
            for (int i = 0; i < names.length(); i++) {
                String name = names.getString(i);
                out.put(name, parseList(root.optJSONArray(name)));
            }
        } catch (Exception ignored) {
            // A corrupt store shows no collections rather than crashing.
        }
        return out;
    }

    public boolean saveCollection(String name, List<Resolver> resolvers) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return false;
        Map<String, List<Resolver>> existing = collections();
        if (!existing.containsKey(clean) && existing.size() >= MAX_COLLECTIONS) return false;
        existing.put(clean, new ArrayList<>(resolvers));
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, List<Resolver>> entry : existing.entrySet()) {
                JSONArray array = new JSONArray();
                for (Resolver resolver : entry.getValue()) array.put(encode(resolver));
                root.put(entry.getKey(), array);
            }
            prefs.edit().putString("collections", root.toString()).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void deleteCollection(String name) {
        Map<String, List<Resolver>> existing = collections();
        existing.remove(name);
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, List<Resolver>> entry : existing.entrySet()) {
                JSONArray array = new JSONArray();
                for (Resolver resolver : entry.getValue()) array.put(encode(resolver));
                root.put(entry.getKey(), array);
            }
            prefs.edit().putString("collections", root.toString()).apply();
        } catch (Exception ignored) {
            // ignored
        }
    }

    public static String exportJson(List<Resolver> resolvers) {
        JSONArray array = new JSONArray();
        try {
            for (Resolver resolver : resolvers) array.put(encode(resolver));
            return array.toString(2);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static JSONObject encode(Resolver resolver) {
        JSONObject object = new JSONObject();
        try {
            object.put("name", resolver.name);
            object.put("address", resolver.address);
            object.put("provider", resolver.provider);
        } catch (Exception ignored) {
            // json object put only fails on non-finite values; strings are safe
        }
        return object;
    }

    private static List<Resolver> parseList(String raw) {
        List<Resolver> out = new ArrayList<>();
        if (raw == null) return out;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String address = object.optString("address", "").trim();
                if (address.isEmpty()) continue;
                String name = object.optString("name", address).trim();
                String provider = object.optString("provider", "custom").trim();
                out.add(new Resolver(name.isEmpty() ? address : name, address,
                        provider.isEmpty() ? "custom" : provider, false));
            }
        } catch (Exception ignored) {
            // ignored: empty library
        }
        return out;
    }

    private static List<Resolver> parseList(JSONArray array) {
        if (array == null) return new ArrayList<>();
        return parseList(array.toString());
    }

    private static String toJson(List<Resolver> resolvers) {
        JSONArray array = new JSONArray();
        for (Resolver resolver : resolvers) array.put(encode(resolver));
        return array.toString();
    }

    public static String normalize(String address) {
        return address == null ? "" : address.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
