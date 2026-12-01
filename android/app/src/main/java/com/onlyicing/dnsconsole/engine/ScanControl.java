package com.onlyicing.dnsconsole.engine;

/**
 * Pause/resume/stop gate shared by every worker of a scan.
 *
 * <p>Workers call {@link #await()} before each probe. Pausing therefore stops new probes
 * at the next sample boundary without interrupting a probe in flight (a cancelled
 * datagram would be reported as a false failure). Stopping wakes every worker, makes
 * {@code await()} return false, and lets the coordinator keep the results collected so
 * far.</p>
 */
public final class ScanControl {

    private boolean paused;
    private boolean cancelled;
    private long pausedAtNanos;
    private long pausedTotalNanos;

    public synchronized void pause() {
        if (paused || cancelled) return;
        paused = true;
        pausedAtNanos = System.nanoTime();
        notifyAll();
    }

    public synchronized void resume() {
        if (!paused) return;
        paused = false;
        pausedTotalNanos += System.nanoTime() - pausedAtNanos;
        notifyAll();
    }

    public synchronized void cancel() {
        cancelled = true;
        paused = false;
        notifyAll();
    }

    /**
     * Blocks while paused. Returns false when the scan was cancelled or this worker was
     * interrupted. An interrupt only stops the calling worker; it must not mark the whole
     * scan cancelled (a thread-pool shutdown interrupts workers on purpose).
     */
    public synchronized boolean await() {
        while (paused && !cancelled) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return !cancelled;
    }

    /** Sleeps for at most {@code ms}, waking early on pause or cancel. */
    public boolean sleep(long ms) {
        long deadline = System.nanoTime() + ms * 1_000_000L;
        while (true) {
            if (!await()) return false;
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return true;
            synchronized (this) {
                if (paused || cancelled) continue;
                try {
                    wait(Math.max(1, Math.min(50, remaining / 1_000_000L)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
    }

    public synchronized boolean isPaused() {
        return paused;
    }

    public synchronized boolean isCancelled() {
        return cancelled;
    }

    /** Time spent paused, subtracted from a run's active duration. */
    public synchronized long pausedMillis() {
        long total = pausedTotalNanos;
        if (paused) total += System.nanoTime() - pausedAtNanos;
        return total / 1_000_000L;
    }
}
