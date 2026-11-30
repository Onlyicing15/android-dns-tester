package com.onlyicing.dnsconsole.engine;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Socket;

/**
 * Creates the sockets a measurement uses. The default implementation is the plain
 * platform default network; the Android implementation binds them to a chosen
 * {@code android.net.Network} path (VPN, a specific underlying network, or the system
 * default) so a run can be attributed to the path it actually traversed.
 *
 * <p>Kept free of Android types so the benchmark can be unit-tested on the JVM.</p>
 */
public interface SocketProvider {

    Socket newTcpSocket() throws IOException;

    DatagramSocket newUdpSocket() throws IOException;

    /** Human-readable path this provider routes through, used to key and label results. */
    String label();
}
