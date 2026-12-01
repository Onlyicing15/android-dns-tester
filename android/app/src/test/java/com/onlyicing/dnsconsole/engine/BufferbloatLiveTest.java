package com.onlyicing.dnsconsole.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The loaded-latency test against a real loopback HTTP server and a real loopback TCP
 * endpoint for the latency probes. Nothing is mocked: the byte counters here are bytes that
 * actually crossed a socket, which is what makes the measurement meaningful.
 */
public class BufferbloatLiveTest {

    /** Minimal HTTP/1.1 server: streams /down, swallows /up. */
    private static final class TinyHttp implements AutoCloseable {
        private final ServerSocket server;
        private final Thread thread;
        private final AtomicBoolean running = new AtomicBoolean(true);
        final AtomicLong served = new AtomicLong();
        final AtomicLong received = new AtomicLong();

        TinyHttp() throws Exception {
            server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running.get()) {
                        try {
                            final Socket socket = server.accept();
                            Thread worker = new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    handle(socket);
                                }
                            }, "tiny-http-conn");
                            worker.setDaemon(true);
                            worker.start();
                        } catch (Exception e) {
                            return;
                        }
                    }
                }
            }, "tiny-http");
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return server.getLocalPort();
        }

        private void handle(Socket socket) {
            try {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                String head = readHead(in);
                if (head == null) return;
                if (head.startsWith("GET /down")) {
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                            + "Content-Length: 1073741824\r\nConnection: keep-alive\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    byte[] chunk = new byte[64 * 1024];
                    while (running.get()) {
                        out.write(chunk);
                        served.addAndGet(chunk.length);
                    }
                } else {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) received.addAndGet(read);
                    try {
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n"
                                .getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    } catch (Exception ignored) {
                        // the client already went away, which is normal on cancel
                    }
                }
            } catch (Exception ignored) {
                // connection reset by the load generator stopping
            } finally {
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }

        private static String readHead(InputStream in) throws Exception {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            int previous = -1;
            int current;
            while ((current = in.read()) != -1) {
                buffer.write(current);
                if (previous == '\r' && current == '\n') {
                    String so_far = buffer.toString("US-ASCII");
                    if (so_far.endsWith("\r\n\r\n")) return so_far;
                }
                previous = current;
                if (buffer.size() > 16 * 1024) return null;
            }
            return null;
        }

        @Override
        public void close() throws Exception {
            running.set(false);
            server.close();
            thread.join(1000);
        }
    }

    private TinyHttp http;
    private ServerSocket echo;
    private Thread echoThread;
    private final AtomicBoolean stopping = new AtomicBoolean(false);

    @Before
    public void setUp() throws Exception {
        http = new TinyHttp();
        echo = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        echoThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!stopping.get()) {
                    try {
                        Socket socket = echo.accept();
                        socket.close();
                    } catch (Exception e) {
                        return;
                    }
                }
            }
        }, "echo");
        echoThread.setDaemon(true);
        echoThread.start();
    }

    @After
    public void tearDown() throws Exception {
        stopping.set(true);
        if (http != null) http.close();
        if (echo != null) echo.close();
        if (echoThread != null) echoThread.join(1000);
    }

    private BufferbloatConfig config(int phaseMs, long downBytes, long upBytes, String probeHost) {
        int port = http.port();
        return new BufferbloatConfig(phaseMs, phaseMs, 120, 100, 500, downBytes, upBytes, 0,
                true, "http://127.0.0.1:" + port + "/down",
                "http://127.0.0.1:" + port + "/up", probeHost, echo.getLocalPort(), null);
    }

    private static BufferbloatAnalyzer.Result await(BufferbloatTest test, CountDownLatch done,
                                                    AtomicReference<BufferbloatAnalyzer.Result> ref)
            throws Exception {
        assertTrue("the test did not finish", done.await(40, TimeUnit.SECONDS));
        assertFalse(test.running());
        return ref.get();
    }

    @Test
    public void everyPhaseProducesRealMeasurements() throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<BufferbloatAnalyzer.Result> ref = new AtomicReference<>();
        BufferbloatTest test = new BufferbloatTest();
        test.start(config(1000, 6_000_000, 3_000_000, "127.0.0.1"),
                new BufferbloatTest.Listener() {
                    @Override public void onPhase(String phase) { }
                    @Override public void onSample(String phase, double rtt, boolean ok) { }
                    @Override public void onLog(String level, String message) { }
                    @Override public void onFinished(BufferbloatAnalyzer.Result finished) {
                        ref.set(finished);
                        done.countDown();
                    }
                });
        BufferbloatAnalyzer.Result result = await(test, done, ref);
        assertNotNull(result);
        assertFalse(result.cancelled);
        assertTrue("idle must be measured", result.idle.measured());
        assertTrue("download must be measured", result.download.measured());
        assertTrue("upload must be measured", result.upload.measured());
        assertNotNull("combined phase must exist", result.combined);
        assertTrue("combined must be measured", result.combined.measured());
        assertTrue("download traffic must be real", result.download.bytes > 0);
        assertTrue("upload traffic must be real", result.upload.bytes > 0);
        assertTrue("the server must have served bytes", http.served.get() > 0);
        assertTrue("the server must have received bytes", http.received.get() > 0);
        assertTrue("probes must be timed, not invented", result.idle.median > 0);
        assertTrue(result.idle.rtts.length >= 4);
        assertEquals("every idle probe answered on loopback", 0, result.idle.failures);
        assertEquals(1, result.grade(result.download).length());
        assertTrue("added latency should stay modest on loopback: "
                        + result.increase(result.download),
                result.increase(result.download) >= 0 && result.increase(result.download) < 200);
        assertTrue(result.confidenceText().contains("probes per phase"));
        System.out.println("bufferbloat: duration=" + result.durationMs + " ms, down="
                + result.downloadBytes + " B, up=" + result.uploadBytes + " B, idle="
                + result.idle.medianText() + ", probes=" + result.idle.rtts.length
                + "+ " + result.download.rtts.length + "+ " + result.upload.rtts.length
                + "+ " + result.combined.rtts.length + ", grade=" + result.grade());
    }

    @Test
    public void cancelStopsLoadAndKeepsPartialSamples() throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<BufferbloatAnalyzer.Result> ref = new AtomicReference<>();
        BufferbloatTest test = new BufferbloatTest();
        test.start(config(6000, 50_000_000, 20_000_000, "127.0.0.1"),
                new BufferbloatTest.Listener() {
                    @Override public void onPhase(String phase) { }
                    @Override public void onSample(String phase, double rtt, boolean ok) { }
                    @Override public void onLog(String level, String message) { }
                    @Override public void onFinished(BufferbloatAnalyzer.Result finished) {
                        ref.set(finished);
                        done.countDown();
                    }
                });
        Thread.sleep(1400);
        long started = System.currentTimeMillis();
        test.cancel();
        assertFalse("cancel must clear the running flag", test.running());
        assertTrue("cancel must complete promptly", System.currentTimeMillis() - started < 8000);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertNotNull(ref.get());
        assertTrue(ref.get().cancelled);
        long bytesAtCancel = ref.get().downloadBytes + ref.get().uploadBytes;
        long servedAtCancel = http.served.get();
        Thread.sleep(600);
        assertEquals("no more generated bytes after cancel", bytesAtCancel,
                ref.get().downloadBytes + ref.get().uploadBytes);
        assertTrue("the server should stop receiving after cancel",
                http.served.get() - servedAtCancel < 4L * 1024 * 1024);
    }

    @Test
    public void unmeasurablePathReportsUnknownWithoutNumbers() throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<BufferbloatAnalyzer.Result> ref = new AtomicReference<>();
        BufferbloatTest test = new BufferbloatTest();
        test.start(config(1000, 2_000_000, 1_000_000, ""), new BufferbloatTest.Listener() {
            @Override public void onPhase(String phase) { }
            @Override public void onSample(String phase, double rtt, boolean ok) { }
            @Override public void onLog(String level, String message) { }
            @Override public void onFinished(BufferbloatAnalyzer.Result finished) {
                ref.set(finished);
                done.countDown();
            }
        });
        BufferbloatAnalyzer.Result result = await(test, done, ref);
        assertNotNull(result);
        assertFalse("nothing was measurable, so there is no verdict", result.hasMeasurement());
        assertEquals(0, result.idle.rtts.length);
        assertEquals("unknown", result.idle.medianText());
        assertTrue(result.primaryText().contains("not enough measurements"));
        assertTrue(BufferbloatAnalyzer.recommendations(result).isEmpty());
        assertTrue(BufferbloatAnalyzer.report(result, null).contains("samples"));
    }
}
