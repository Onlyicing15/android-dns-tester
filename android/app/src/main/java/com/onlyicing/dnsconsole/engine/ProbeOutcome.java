package com.onlyicing.dnsconsole.engine;

/**
 * Result of one DNS probe. {@link #ok} means a well-formed reply for this exact question
 * arrived. {@link #kind} keeps the failure classes apart so the UI can say "timeout"
 * when nothing came back and "connection failure" when the path refused the socket.
 */
public final class ProbeOutcome {

    public enum Kind {
        /** A valid reply for this question (NOERROR or NXDOMAIN). */
        OK,
        /** Nothing arrived before the deadline. */
        TIMEOUT,
        /** The path or the resolver refused/could not carry the socket (unreachable, refused, blocked). */
        CONNECTION,
        /** Something arrived that is not an answer to our question (malformed, mismatched). */
        INVALID,
        /** A real DNS error response (SERVFAIL/REFUSED/...); the resolver answered, but not usefully. */
        PROTOCOL
    }

    public final boolean ok;
    public final double ms;
    public final String address;
    public final int rcode;
    public final String error;
    public final Kind kind;

    private ProbeOutcome(boolean ok, double ms, String address, int rcode, String error, Kind kind) {
        this.ok = ok;
        this.ms = ms;
        this.address = address;
        this.rcode = rcode;
        this.error = error;
        this.kind = kind;
    }

    /** A valid reply: NOERROR (with an address) or NXDOMAIN (a real authoritative answer, no address). */
    public static ProbeOutcome ok(double ms, String address, int rcode) {
        return new ProbeOutcome(true, ms, address, rcode, null, Kind.OK);
    }

    public static ProbeOutcome fail(String error) {
        return new ProbeOutcome(false, 0, null, -1, error, classify(error));
    }

    public static ProbeOutcome fail(int rcode, String error) {
        return new ProbeOutcome(false, 0, null, rcode, error, Kind.PROTOCOL);
    }

    public static ProbeOutcome timeout() {
        return new ProbeOutcome(false, 0, null, -1, "timeout", Kind.TIMEOUT);
    }

    public static ProbeOutcome connection(String error) {
        return new ProbeOutcome(false, 0, null, -1, error, Kind.CONNECTION);
    }

    public static ProbeOutcome invalid(String error) {
        return new ProbeOutcome(false, 0, null, -1, error, Kind.INVALID);
    }

    /** Best-effort classification for callers that only produced a message. */
    static Kind classify(String error) {
        if (error == null) return Kind.INVALID;
        String lower = error.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("timeout") || lower.contains("timed out")) return Kind.TIMEOUT;
        if (lower.contains("unreachable") || lower.contains("refused") || lower.contains("blocked")
                || lower.contains("permission") || lower.contains("econn")) {
            return Kind.CONNECTION;
        }
        return Kind.INVALID;
    }

    public boolean hasAddress() {
        return ok && address != null;
    }

    /** Short, user-facing name of the outcome class. */
    public String kindLabel() {
        switch (kind) {
            case TIMEOUT: return "timeout";
            case CONNECTION: return "connection failure";
            case INVALID: return "invalid response";
            case PROTOCOL: return "error response";
            default: return "ok";
        }
    }
}
