package com.onlyicing.dnsconsole.engine;

/**
 * Something that owns sockets and can release them immediately. Stopping a scan must
 * close what is already open instead of waiting for each socket timeout, otherwise a
 * stop feels like a freeze on a lossy path.
 */
public interface Abortable {

    /** Closes every socket and refuses new work until {@link #reset()}. */
    void abort();

    /** Closes every open socket without changing the abort flag. */
    void closeAll();

    /** Prepares the owner for a new run. */
    void reset();
}
