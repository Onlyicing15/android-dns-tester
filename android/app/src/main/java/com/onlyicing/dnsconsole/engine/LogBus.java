package com.onlyicing.dnsconsole.engine;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Thread-safe ring buffer of engine events, mirrored into the Log panel. */
public final class LogBus {

    public interface Sink {
        void onLine(String line);
    }

    private static final int MAX_LINES = 800;
    private static final Deque<String> LINES = new ArrayDeque<>();
    private static final List<Sink> SINKS = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<SimpleDateFormat> FORMAT = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("HH:mm:ss", Locale.US);
        }
    };

    private LogBus() {}

    public static void log(String level, String message) {
        if (message == null) return;
        String line = FORMAT.get().format(new Date()) + " " + level + "  " + message;
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > MAX_LINES) LINES.removeFirst();
        }
        for (Sink sink : SINKS) {
            try {
                sink.onLine(line);
            } catch (RuntimeException ignored) {
                // a broken sink must never break the engine
            }
        }
    }

    public static void addSink(Sink sink) {
        if (sink != null && !SINKS.contains(sink)) SINKS.add(sink);
    }

    public static void removeSink(Sink sink) {
        SINKS.remove(sink);
    }

    public static String dump() {
        synchronized (LINES) {
            StringBuilder sb = new StringBuilder();
            for (String line : LINES) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return sb.toString();
        }
    }

    public static int size() {
        synchronized (LINES) {
            return LINES.size();
        }
    }

    public static List<String> snapshot() {
        synchronized (LINES) {
            return new ArrayList<>(LINES);
        }
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
        for (Sink sink : SINKS) {
            try {
                sink.onLine("");
            } catch (RuntimeException ignored) {
                // ignored
            }
        }
    }
}
