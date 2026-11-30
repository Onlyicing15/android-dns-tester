package com.onlyicing.dnsconsole.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Built-in reference data. Hostnames were checked to resolve publicly (A records). */
public final class Catalog {

    private Catalog() {}

    public static List<Resolver> resolvers() {
        List<Resolver> out = new ArrayList<>();
        out.add(new Resolver("Cloudflare", "1.1.1.1", "Cloudflare", false));
        out.add(new Resolver("Cloudflare Alt", "1.0.0.1", "Cloudflare", false));
        out.add(new Resolver("Google", "8.8.8.8", "Google", false));
        out.add(new Resolver("Google Alt", "8.8.4.4", "Google", false));
        out.add(new Resolver("Quad9", "9.9.9.9", "Quad9", false));
        out.add(new Resolver("OpenDNS", "208.67.222.222", "Cisco", false));
        out.add(new Resolver("AdGuard", "94.140.14.14", "AdGuard", false));
        out.add(new Resolver("NextDNS", "45.90.28.0", "NextDNS", false));
        out.add(new Resolver("Control D", "76.76.2.0", "Control D", false));
        out.add(new Resolver("DNS0.eu", "193.110.81.0", "DNS0", false));
        out.add(new Resolver("Mullvad", "194.242.2.2", "Mullvad", false));
        return out;
    }

    public static List<TargetService> targets() {
        List<TargetService> out = new ArrayList<>();
        out.add(service("cloudflare", "Cloudflare", "web",
                "www.cloudflare.com", "cloudflare-dns.com"));
        out.add(service("google", "Google", "web",
                "www.google.com", "www.gstatic.com"));
        out.add(service("psn", "PlayStation Network", "game",
                "web.np.playstation.com", "store.playstation.com"));
        out.add(service("xbox", "Xbox Live", "game",
                "xboxlive.com", "assets1.xboxlive.com"));
        out.add(service("steam", "Steam", "game",
                "store.steampowered.com", "api.steampowered.com"));
        out.add(service("epic", "Epic Games", "game",
                "launcher.epicgames.com", "fortnite.com"));
        out.add(service("riot", "Riot / Valorant", "game",
                "valorant.secure.dyn.riotcdn.net", "auth.riotgames.com"));
        out.add(service("discord", "Discord", "game",
                "discord.com", "gateway.discord.gg"));
        out.add(service("roblox", "Roblox", "game",
                "www.roblox.com", "roblox.com"));
        return out;
    }

    public static TargetService customTarget(String host) {
        String clean = host == null ? "" : host.trim();
        List<String> hosts = clean.isEmpty() ? new ArrayList<>() : Arrays.asList(clean);
        return new TargetService("custom", "Custom target", "custom", hosts, 443);
    }

    private static TargetService service(String key, String name, String category, String... hosts) {
        return new TargetService(key, name, category, Arrays.asList(hosts), 443);
    }
}
