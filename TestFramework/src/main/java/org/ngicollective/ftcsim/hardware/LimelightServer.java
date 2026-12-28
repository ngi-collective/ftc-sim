package org.ngicollective.ftcsim.hardware;

import com.qualcomm.hardware.limelightvision.Limelight3A;

import org.firstinspires.ftc.robotcore.internal.usb.EthernetOverUsbSerialNumber;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The network end of a simulated Limelight: a small HTTP server on this machine's loopback address,
 * answering where a real Limelight's own server would.
 *
 * <p>The SDK's {@link Limelight3A} always calls port {@value #PORT}, so what tells two cameras
 * apart is the address. The first takes 127.0.0.1 and later ones the addresses after it, which also
 * lets two simulators share a machine. macOS only has 127.0.0.1 unless told otherwise, so there the
 * second one is refused with an explanation.</p>
 *
 * <p>One server per device name for the life of the JVM. A dashboard session builds a new robot on
 * every INIT; the new robot's Limelight takes over the server, and the old driver is stopped so its
 * polling thread does not outlive the robot it belonged to.</p>
 */
final class LimelightServer {

    static final int PORT = 5807;

    private static final int ADDRESSES = 32;
    private static final int CLIENT_TIMEOUT_MILLIS = 2000;
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private static final Map<String, LimelightServer> SERVERS = new HashMap<>();

    /** What answers a request. */
    interface Endpoint {
        /** The response body, or null for a request this Limelight does not support. */
        String handle(String method, String path, String body);
    }

    private final ServerSocket socket;
    private volatile Endpoint endpoint;
    private Limelight3A driver;

    private LimelightServer(ServerSocket socket) {
        this.socket = socket;
    }

    /** The SDK's own driver, connected to a server that {@code endpoint} now answers for. */
    static Limelight3A connect(String name, Endpoint endpoint) {
        synchronized (SERVERS) {
            LimelightServer server = SERVERS.get(name);
            if (server == null) {
                server = new LimelightServer(bind(name));
                server.listen(name);
                SERVERS.put(name, server);
            }
            if (server.driver != null) {
                server.driver.stop();
            }
            server.endpoint = endpoint;
            InetAddress address = server.socket.getInetAddress();
            server.driver = new Limelight3A(
                    EthernetOverUsbSerialNumber.fromIpAddress(address.getHostAddress(), "sim"),
                    name, address);
            return server.driver;
        }
    }

    private static ServerSocket bind(String name) {
        IOException last = null;
        for (int host = 1; host <= ADDRESSES; host++) {
            try {
                ServerSocket socket = new ServerSocket();
                try {
                    socket.bind(new InetSocketAddress(
                            InetAddress.getByAddress(new byte[] {127, 0, 0, (byte) host}), PORT));
                    return socket;
                } catch (IOException e) {
                    socket.close();
                    throw e;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IllegalStateException("cannot simulate the Limelight \"" + name + "\": port "
                + PORT + " is in use on this computer, probably by another simulator. Close it"
                + " and press INIT again.", last);
    }

    private void listen(String name) {
        final ExecutorService workers = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "limelight-" + name);
            thread.setDaemon(true);
            return thread;
        });
        workers.execute(() -> {
            while (true) {
                try {
                    final Socket client = socket.accept();
                    workers.execute(() -> serve(client));
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        });
    }

    private void serve(Socket client) {
        try (Socket connection = client) {
            connection.setSoTimeout(CLIENT_TIMEOUT_MILLIS);
            connection.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(connection.getInputStream());
            String[] request = line(in).split(" ");
            if (request.length < 2) {
                return;
            }
            int length = 0;
            for (String header = line(in); !header.isEmpty(); header = line(in)) {
                int colon = header.indexOf(':');
                if (colon > 0 && header.substring(0, colon).toLowerCase(Locale.ROOT)
                        .equals("content-length")) {
                    length = Integer.parseInt(header.substring(colon + 1).trim());
                }
            }
            if (length < 0 || length > MAX_BODY_BYTES) {
                respond(connection, 413, "{}");
                return;
            }
            String answer;
            int status = 200;
            try {
                answer = endpoint.handle(request[0], request[1],
                        new String(body(in, length), UTF_8));
                if (answer == null) {
                    status = 404;
                    answer = "{}";
                }
            } catch (RuntimeException e) {
                // What the caller sent made no sense. The SDK turns this into a false return.
                status = 400;
                answer = "{}";
            }
            respond(connection, status, answer);
        } catch (IOException | NumberFormatException e) {
            // The caller went away or was not speaking HTTP. There is nobody left to tell.
        }
    }

    private static void respond(Socket connection, int status, String answer) throws IOException {
        byte[] body = answer.getBytes(UTF_8);
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        response.write(("HTTP/1.1 " + status + (status == 200 ? " OK" : " Refused") + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n").getBytes(UTF_8));
        response.write(body);
        OutputStream out = connection.getOutputStream();
        out.write(response.toByteArray());
        out.flush();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int next = in.read(); next != '\n'; next = in.read()) {
            if (next < 0 || line.size() > 8192) {
                throw new IOException("the request ended early");
            }
            if (next != '\r') {
                line.write(next);
            }
        }
        return new String(line.toByteArray(), UTF_8);
    }

    private static byte[] body(InputStream in, int length) throws IOException {
        byte[] body = new byte[length];
        int read = 0;
        while (read < length) {
            int count = in.read(body, read, length - read);
            if (count < 0) {
                throw new IOException("the request ended early");
            }
            read += count;
        }
        return body;
    }
}
