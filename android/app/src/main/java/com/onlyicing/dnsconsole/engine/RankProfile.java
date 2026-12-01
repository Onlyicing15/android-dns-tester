package com.onlyicing.dnsconsole.engine;

/** The ranking lenses offered by the app. Each one is a documented weighted comparison. */
public enum RankProfile {

    FASTEST("Fastest", "Lowest DNS median; ties fall back to jitter."),
    GAMING("Gaming", "Median, tail latency (p95) and jitter weighted together, plus failures."),
    MOST_STABLE("Most stable", "Jitter and coefficient of variation dominate."),
    MOST_RELIABLE("Most reliable", "Successful-sample rate and confidence dominate."),
    LOWEST_JITTER("Lowest jitter", "Consecutive-sample jitter only."),
    LOWEST_P95("Lowest p95", "Tail latency only."),
    BEST_TCP("Best TCP", "TCP handshake latency to the resolver, then DNS median."),
    COUNTRY("Country ranking", "Countries ordered by their best resolver, then rows within a country."),
    BALANCED("Balanced", "Every measured dimension with no single dominant weight."),
    CUSTOM("Custom", "Weights supplied by the user.");

    public final String label;
    public final String description;

    RankProfile(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public static RankProfile fromId(String id) {
        if (id == null) return BALANCED;
        for (RankProfile profile : values()) {
            if (profile.name().equalsIgnoreCase(id)) return profile;
        }
        return BALANCED;
    }

    public static RankWeights defaultWeights(RankProfile profile) {
        switch (profile) {
            case FASTEST:
                return RankWeights.of(1.0, 0, 0, 0, 0, 0, 0, 0);
            case GAMING:
                return RankWeights.of(0.35, 0, 0.30, 0.20, 0, 0.10, 0, 0.05);
            case MOST_STABLE:
                return RankWeights.of(0, 0, 0.10, 0.55, 0.30, 0.05, 0, 0);
            case MOST_RELIABLE:
                return RankWeights.of(0.10, 0, 0, 0, 0, 0.70, 0, 0.20);
            case LOWEST_JITTER:
                return RankWeights.of(0, 0, 0, 1.0, 0, 0, 0, 0);
            case LOWEST_P95:
                return RankWeights.of(0, 0, 1.0, 0, 0, 0, 0, 0);
            case BEST_TCP:
                return RankWeights.of(0.20, 0, 0, 0, 0, 0, 0.80, 0);
            case COUNTRY:
                return RankWeights.of(0.60, 0, 0, 0.15, 0, 0.25, 0, 0);
            case BALANCED:
                return RankWeights.of(0.30, 0.10, 0.15, 0.20, 0, 0.15, 0, 0.10);
            default:
                return RankWeights.of(0.30, 0.10, 0.15, 0.20, 0, 0.15, 0, 0.10);
        }
    }
}
