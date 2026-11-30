package com.onlyicing.dnsconsole.engine;

/** Result of one DNS probe. {@link #ok} means a well-formed reply for this exact question arrived. */
public final class ProbeOutcome {

    public final boolean ok;
    public final double ms;
    public final String address;
    public final int rcode;
    public final String error;

    private ProbeOutcome(boolean ok, double ms, String address, int rcode, String error) {
        this.ok = ok;
        this.ms = ms;
        this.address = address;
        this.rcode = rcode;
        this.error = error;
    }

    /** A valid reply: NOERROR (with an address) or NXDOMAIN (a real authoritative answer, no address). */
    public static ProbeOutcome ok(double ms, String address, int rcode) {
        return new ProbeOutcome(true, ms, address, rcode, null);
    }

    public static ProbeOutcome fail(String error) {
        return new ProbeOutcome(false, 0, null, -1, error);
    }

    public static ProbeOutcome fail(int rcode, String error) {
        return new ProbeOutcome(false, 0, null, rcode, error);
    }

    public boolean hasAddress() {
        return ok && address != null;
    }
}
