package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryStore;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.DiscoverySpec;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists what discovery learns: the last plan, named profiles, and the country verdicts
 * (with their sources and confidence) so a resolver does not have to be geo-located again
 * on every scan.
 */
public final class DiscoveryStore {

    private static final String PREFS = "dns_console_discovery";
    private static final int MAX_PROFILES = 20;

    private final SharedPreferences prefs;
    private final CountryStore countryStore;

    public DiscoveryStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.countryStore = new CountryStore(new CountryStore.Sink() {
            @Override
            public String read(String key) {
                return prefs.getString(key, null);
            }

            @Override
            public void write(String key, String value) {
                prefs.edit().putString(key, value).apply();
            }
        });
        countryStore.load();
    }

    /** The in-memory index of every stored verdict; reads are immediate and local. */
    public CountryDirectory countries() {
        return countryStore.directory();
    }

    /** The durable, bounded store — the only writer of persisted country data. */
    public CountryStore countryStore() {
        return countryStore;
    }

    public void record(CountryVerdict verdict) {
        countryStore.record(verdict);
    }

    /** Adds a monitor verdict in memory; the store flushes in batches and on finish. */
    public void stage(CountryVerdict verdict) {
        countryStore.stage(verdict);
    }

    public void saveCountries() {
        countryStore.flush();
    }

    public DiscoverySpec last() {
        String raw = prefs.getString("last", null);
        if (raw == null) return null;
        try {
            return DiscoverySpec.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            return null;
        }
    }

    public void saveLast(DiscoverySpec spec) {
        if (spec == null) return;
        prefs.edit().putString("last", spec.toJson().toString()).apply();
    }

    public Map<String, DiscoverySpec> profiles() {
        Map<String, DiscoverySpec> out = new LinkedHashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString("profiles", "{}"));
            JSONArray names = root.names();
            if (names == null) return out;
            for (int i = 0; i < names.length(); i++) {
                String name = names.getString(i);
                JSONObject object = root.optJSONObject(name);
                if (object != null) out.put(name, DiscoverySpec.fromJson(object));
            }
        } catch (Exception ignored) {
            // A corrupt profile store reads as empty.
        }
        return out;
    }

    public boolean saveProfile(String name, DiscoverySpec spec) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return false;
        Map<String, DiscoverySpec> existing = profiles();
        if (!existing.containsKey(clean) && existing.size() >= MAX_PROFILES) return false;
        existing.put(clean, spec);
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, DiscoverySpec> entry : existing.entrySet()) {
                root.put(entry.getKey(), entry.getValue().toJson());
            }
            prefs.edit().putString("profiles", root.toString()).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void deleteProfile(String name) {
        Map<String, DiscoverySpec> existing = profiles();
        existing.remove(name);
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, DiscoverySpec> entry : existing.entrySet()) {
                root.put(entry.getKey(), entry.getValue().toJson());
            }
            prefs.edit().putString("profiles", root.toString()).apply();
        } catch (Exception ignored) {
            // ignore
        }
    }

    public List<String> profileNames() {
        return new ArrayList<>(profiles().keySet());
    }

    /** Collects anything still staged; called when a batch finishes or the app pauses. */
    public void flushCountries() {
        countryStore.flush();
    }
}
